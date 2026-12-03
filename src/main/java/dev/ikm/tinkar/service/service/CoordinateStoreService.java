package dev.ikm.tinkar.service.service;

import dev.ikm.tinkar.service.dto.LanguageCoordinateDto;
import dev.ikm.tinkar.service.dto.NavigationCoordinateDto;
import dev.ikm.tinkar.service.dto.SavedLanguageCoordinateResponse;
import dev.ikm.tinkar.service.dto.SavedNavigationCoordinateResponse;
import dev.ikm.tinkar.service.dto.SavedStampCoordinateResponse;
import dev.ikm.tinkar.service.dto.StampCoordinateDto;
import dev.ikm.tinkar.terms.KernelConcept;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.ikm.tinkar.common.id.PublicId;
import dev.ikm.tinkar.common.id.PublicIds;
import dev.ikm.tinkar.coordinate.language.LanguageCoordinateRecord;
import dev.ikm.tinkar.coordinate.navigation.NavigationCoordinateRecord;
import dev.ikm.tinkar.coordinate.stamp.StampCoordinateRecord;
import dev.ikm.tinkar.entity.ConceptRecord;
import dev.ikm.tinkar.entity.EntityService;
import dev.ikm.tinkar.entity.FieldDefinitionRecord;
import dev.ikm.tinkar.entity.PatternRecord;
import dev.ikm.tinkar.entity.PatternRecordBuilder;
import dev.ikm.tinkar.entity.PatternVersionRecord;
import dev.ikm.tinkar.entity.PublicIdentifierRecord;
import dev.ikm.tinkar.entity.RecordListBuilder;
import dev.ikm.tinkar.entity.SemanticEntity;
import dev.ikm.tinkar.entity.SemanticEntityVersion;
import dev.ikm.tinkar.entity.SemanticRecord;
import dev.ikm.tinkar.entity.StampEntity;
import dev.ikm.tinkar.entity.transaction.Transaction;
import dev.ikm.tinkar.terms.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.collections.api.factory.Lists;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Manages saved coordinate configurations as first-class Tinkar entities in the loaded dataset.
 *
 * <p>Each saved coordinate is one {@code SemanticRecord}, written in its own transaction, in a
 * <em>type-specific</em> pattern ({@link #STAMP_COORDINATE_PATTERN_UUID},
 * {@link #NAVIGATION_COORDINATE_PATTERN_UUID} or {@link #LANGUAGE_COORDINATE_PATTERN_UUID}), about
 * its type's registry concept, with two string fields: the coordinate's id, derived from its
 * content so identical settings give the same id (saving again answers the one saved), and its
 * settings as JSON. Each registry concept and pattern is written the first time it is needed.
 *
 * <p>Coordinates are stored in RocksDB and survive server restarts.
 * Listing uses {@code EntityService.get().forEachSemanticForComponent(registryNid, ...)}
 * (and lookup by id {@code semanticsForComponent(registryNid)}), keyed by the registry
 * concept's full 64-bit {@code rocksKeyForNid} — immune to the nid element-sequence
 * collision that breaks {@code semanticsOfPattern}.
 */
@Component
public class CoordinateStoreService {
    private static final Logger log = LoggerFactory.getLogger(CoordinateStoreService.class);

    /**
     * Registry concept UUIDs — one per coordinate type.
     *
     * <p>All saved coordinate semantics use the registry concept as their
     * {@code referencedComponentNid}.  Listing uses
     * {@code EntityService.get().semanticsForComponent(registryNid)}, which is indexed
     * by the full 64-bit {@code rocksKeyForNid(componentNid)} and therefore immune to
     * the nid element-sequence collision that breaks {@code semanticsOfPattern}.
     */
    static final UUID STAMP_COORDINATE_REGISTRY_UUID =
            UUID.fromString("1409ec9e-3240-41ec-86e4-55a2d3f69968");

    static final UUID NAVIGATION_COORDINATE_REGISTRY_UUID =
            UUID.fromString("f770d677-d5c3-46db-bb5e-df489cb0887b");

    static final UUID LANGUAGE_COORDINATE_REGISTRY_UUID =
            UUID.fromString("f2821ad0-e3eb-45b8-9ad5-7d81c87714bc");

    /**
     * Pattern UUIDs — one per coordinate type. A semantic's pattern must be a pattern: the store
     * refuses a semantic whose pattern is a concept ("Expected PatternEntity but was ConceptRecord").
     */
    static final UUID STAMP_COORDINATE_PATTERN_UUID =
            UUID.fromString("097f57c6-a978-4e37-9506-de69f7ddcd04");

    static final UUID NAVIGATION_COORDINATE_PATTERN_UUID =
            UUID.fromString("5f0a4856-7151-4fd0-b853-28c6ba5b1510");

    static final UUID LANGUAGE_COORDINATE_PATTERN_UUID =
            UUID.fromString("2d2d4a54-34d7-483e-bd48-720b10332ecd");

    private final ObjectMapper objectMapper = new ObjectMapper();

    private volatile long stampRegistryNid = -1;
    private volatile long navigationRegistryNid = -1;
    private volatile long languageRegistryNid = -1;

    private volatile long stampPatternNid = -1;
    private volatile long navigationPatternNid = -1;
    private volatile long languagePatternNid = -1;

    // ────────────────────────────────────────────────────────────────────────
    // Stamp coordinate

    /**
     * Save a StampCoordinate to the dataset. If an identical coordinate was previously saved
     * the existing record is returned unchanged (idempotent).
     */
    public SavedStampCoordinateResponse saveStamp(StampCoordinateDto dto) {
        StampCoordinateRecord record = CoordinateFactory.buildStampCoordinate(dto);
        UUID coordinateUuid = record.getStampFilterUuid();
        long registryNid = stampRegistryNid();
        long patternNid = stampPatternNid();

        Optional<SavedStampCoordinateResponse> existing = findStampById(coordinateUuid.toString());
        if (existing.isPresent()) {
            log.debug("Stamp coordinate {} already saved, returning existing", coordinateUuid);
            return existing.get();
        }

        long now = System.currentTimeMillis();
        String settingsJson;
        try {
            settingsJson = objectMapper.writeValueAsString(dto);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize stamp coordinate settings", e);
        }

        Transaction tx = Transaction.make("Save stamp coordinate: " + coordinateUuid);
        try {
            StampEntity<?> stamp = tx.getStamp(
                    State.ACTIVE, now,
                    KernelConcept.USER.nid(),
                    KernelConcept.SOLOR_OVERLAY_MODULE.nid(),
                    KernelConcept.DEVELOPMENT_PATH.nid());

            SemanticRecord semantic = SemanticRecord.build(
                    UUID.randomUUID(),
                    patternNid,
                    registryNid,
                    stamp.versions().get(0),
                    Lists.immutable.of(coordinateUuid.toString(), settingsJson));
            EntityService.get().putEntity(semantic);
            tx.addComponent(semantic);

            tx.commit();

            log.info("Saved stamp coordinate with id {}", coordinateUuid);
            return new SavedStampCoordinateResponse(
                    coordinateUuid.toString(), dto, Instant.ofEpochMilli(now).toString());

        } catch (Exception e) {
            tx.cancel();
            throw new RuntimeException("Failed to save stamp coordinate", e);
        }
    }

    /** List all saved StampCoordinates in the dataset. */
    public List<SavedStampCoordinateResponse> findAllStamp() {
        List<SavedStampCoordinateResponse> results = new ArrayList<>();
        EntityService.get().forEachSemanticForComponent(stampRegistryNid(),
                semantic -> deserializeStampSemantic(semantic).ifPresent(results::add));
        return results;
    }

    /** Look up a saved StampCoordinate by its content-derived UUID string. */
    public Optional<SavedStampCoordinateResponse> findStampById(String coordinateId) {
        return EntityService.get().semanticsForComponent(stampRegistryNid())
                .map(this::deserializeStampSemantic)
                .flatMap(Optional::stream)
                .filter(result -> result.id().equals(coordinateId))
                .findFirst();
    }

    // ────────────────────────────────────────────────────────────────────────
    // Navigation coordinate

    /**
     * Save a NavigationCoordinate to the dataset. Idempotent — identical settings return
     * the same UUID.
     */
    public SavedNavigationCoordinateResponse saveNavigation(NavigationCoordinateDto dto) {
        NavigationCoordinateRecord record = CoordinateFactory.buildNavigationCoordinate(dto);
        UUID coordinateUuid = record.getNavigationCoordinateUuid();
        long registryNid = navigationRegistryNid();
        long patternNid = navigationPatternNid();

        Optional<SavedNavigationCoordinateResponse> existing = findNavigationById(coordinateUuid.toString());
        if (existing.isPresent()) {
            log.debug("Navigation coordinate {} already saved, returning existing", coordinateUuid);
            return existing.get();
        }

        long now = System.currentTimeMillis();
        String settingsJson;
        try {
            settingsJson = objectMapper.writeValueAsString(dto);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize navigation coordinate settings", e);
        }

        Transaction tx = Transaction.make("Save navigation coordinate: " + coordinateUuid);
        try {
            StampEntity<?> stamp = tx.getStamp(
                    State.ACTIVE, now,
                    KernelConcept.USER.nid(),
                    KernelConcept.SOLOR_OVERLAY_MODULE.nid(),
                    KernelConcept.DEVELOPMENT_PATH.nid());

            SemanticRecord semantic = SemanticRecord.build(
                    UUID.randomUUID(),
                    patternNid,
                    registryNid,
                    stamp.versions().get(0),
                    Lists.immutable.of(coordinateUuid.toString(), settingsJson));
            EntityService.get().putEntity(semantic);
            tx.addComponent(semantic);

            tx.commit();

            log.info("Saved navigation coordinate with id {}", coordinateUuid);
            return new SavedNavigationCoordinateResponse(
                    coordinateUuid.toString(), dto, Instant.ofEpochMilli(now).toString());

        } catch (Exception e) {
            tx.cancel();
            throw new RuntimeException("Failed to save navigation coordinate", e);
        }
    }

    /** List all saved NavigationCoordinates in the dataset. */
    public List<SavedNavigationCoordinateResponse> findAllNavigation() {
        List<SavedNavigationCoordinateResponse> results = new ArrayList<>();
        EntityService.get().forEachSemanticForComponent(navigationRegistryNid(),
                semantic -> deserializeNavigationSemantic(semantic).ifPresent(results::add));
        return results;
    }

    /** Look up a saved NavigationCoordinate by its content-derived UUID string. */
    public Optional<SavedNavigationCoordinateResponse> findNavigationById(String coordinateId) {
        return EntityService.get().semanticsForComponent(navigationRegistryNid())
                .map(this::deserializeNavigationSemantic)
                .flatMap(Optional::stream)
                .filter(result -> result.id().equals(coordinateId))
                .findFirst();
    }

    // ────────────────────────────────────────────────────────────────────────
    // Language coordinate

    /**
     * Save a LanguageCoordinate to the dataset. Idempotent — identical settings return
     * the same UUID.
     */
    public SavedLanguageCoordinateResponse saveLanguage(LanguageCoordinateDto dto) {
        LanguageCoordinateRecord record = CoordinateFactory.buildLanguageCoordinate(dto);
        UUID coordinateUuid = record.getLanguageCoordinateUuid();
        long registryNid = languageRegistryNid();
        long patternNid = languagePatternNid();

        Optional<SavedLanguageCoordinateResponse> existing = findLanguageById(coordinateUuid.toString());
        if (existing.isPresent()) {
            log.debug("Language coordinate {} already saved, returning existing", coordinateUuid);
            return existing.get();
        }

        long now = System.currentTimeMillis();
        String settingsJson;
        try {
            settingsJson = objectMapper.writeValueAsString(dto);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize language coordinate settings", e);
        }

        Transaction tx = Transaction.make("Save language coordinate: " + coordinateUuid);
        try {
            StampEntity<?> stamp = tx.getStamp(
                    State.ACTIVE, now,
                    KernelConcept.USER.nid(),
                    KernelConcept.SOLOR_OVERLAY_MODULE.nid(),
                    KernelConcept.DEVELOPMENT_PATH.nid());

            SemanticRecord semantic = SemanticRecord.build(
                    UUID.randomUUID(),
                    patternNid,
                    registryNid,
                    stamp.versions().get(0),
                    Lists.immutable.of(coordinateUuid.toString(), settingsJson));
            EntityService.get().putEntity(semantic);
            tx.addComponent(semantic);

            tx.commit();

            log.info("Saved language coordinate with id {}", coordinateUuid);
            return new SavedLanguageCoordinateResponse(
                    coordinateUuid.toString(), dto, Instant.ofEpochMilli(now).toString());

        } catch (Exception e) {
            tx.cancel();
            throw new RuntimeException("Failed to save language coordinate", e);
        }
    }

    /** List all saved LanguageCoordinates in the dataset. */
    public List<SavedLanguageCoordinateResponse> findAllLanguage() {
        List<SavedLanguageCoordinateResponse> results = new ArrayList<>();
        EntityService.get().forEachSemanticForComponent(languageRegistryNid(),
                semantic -> deserializeLanguageSemantic(semantic).ifPresent(results::add));
        return results;
    }

    /** Look up a saved LanguageCoordinate by its content-derived UUID string. */
    public Optional<SavedLanguageCoordinateResponse> findLanguageById(String coordinateId) {
        return EntityService.get().semanticsForComponent(languageRegistryNid())
                .map(this::deserializeLanguageSemantic)
                .flatMap(Optional::stream)
                .filter(result -> result.id().equals(coordinateId))
                .findFirst();
    }

    // ────────────────────────────────────────────────────────────────────────
    // Registry NID helpers (lazy, double-checked locking)

    private long stampRegistryNid() {
        if (stampRegistryNid != -1) return stampRegistryNid;
        synchronized (this) {
            if (stampRegistryNid != -1) return stampRegistryNid;
            stampRegistryNid = resolveOrCreateRegistryConcept(STAMP_COORDINATE_REGISTRY_UUID, "STAMP_COORDINATE_REGISTRY");
        }
        return stampRegistryNid;
    }

    private long navigationRegistryNid() {
        if (navigationRegistryNid != -1) return navigationRegistryNid;
        synchronized (this) {
            if (navigationRegistryNid != -1) return navigationRegistryNid;
            navigationRegistryNid = resolveOrCreateRegistryConcept(NAVIGATION_COORDINATE_REGISTRY_UUID, "NAVIGATION_COORDINATE_REGISTRY");
        }
        return navigationRegistryNid;
    }

    private long languageRegistryNid() {
        if (languageRegistryNid != -1) return languageRegistryNid;
        synchronized (this) {
            if (languageRegistryNid != -1) return languageRegistryNid;
            languageRegistryNid = resolveOrCreateRegistryConcept(LANGUAGE_COORDINATE_REGISTRY_UUID, "LANGUAGE_COORDINATE_REGISTRY");
        }
        return languageRegistryNid;
    }

    private long stampPatternNid() {
        if (stampPatternNid != -1) return stampPatternNid;
        synchronized (this) {
            if (stampPatternNid != -1) return stampPatternNid;
            stampPatternNid = resolveOrCreatePattern(STAMP_COORDINATE_PATTERN_UUID, stampRegistryNid(),
                    "STAMP_COORDINATE_PATTERN");
        }
        return stampPatternNid;
    }

    private long navigationPatternNid() {
        if (navigationPatternNid != -1) return navigationPatternNid;
        synchronized (this) {
            if (navigationPatternNid != -1) return navigationPatternNid;
            navigationPatternNid = resolveOrCreatePattern(NAVIGATION_COORDINATE_PATTERN_UUID, navigationRegistryNid(),
                    "NAVIGATION_COORDINATE_PATTERN");
        }
        return navigationPatternNid;
    }

    private long languagePatternNid() {
        if (languagePatternNid != -1) return languagePatternNid;
        synchronized (this) {
            if (languagePatternNid != -1) return languagePatternNid;
            languagePatternNid = resolveOrCreatePattern(LANGUAGE_COORDINATE_PATTERN_UUID, languageRegistryNid(),
                    "LANGUAGE_COORDINATE_PATTERN");
        }
        return languagePatternNid;
    }

    /**
     * Returns the NID for {@code patternUuid}, creating the pattern if absent: meaning and purpose
     * its type's registry concept, and two string fields, the coordinate's id (an identifier value)
     * and its settings as JSON (meaning and purpose the registry concept).
     */
    private long resolveOrCreatePattern(UUID patternUuid, long registryNid, String label) {
        PublicId patternId = PublicIds.of(patternUuid);
        try {
            return EntityService.get().nidForPublicId(patternId);
        } catch (IllegalStateException e) {
            // UUID not yet in DB — first use; create the pattern.
        }
        Transaction tx = Transaction.make("Init " + label);
        try {
            StampEntity<?> stamp = tx.getStamp(
                    State.ACTIVE, System.currentTimeMillis(),
                    KernelConcept.USER.nid(),
                    KernelConcept.SOLOR_OVERLAY_MODULE.nid(),
                    KernelConcept.DEVELOPMENT_PATH.nid());
            long patternNid = EntityService.get().nidForPattern(patternId);
            PublicIdentifierRecord identifier = PublicIdentifierRecord.make(patternId);
            RecordListBuilder<PatternVersionRecord> versions = RecordListBuilder.make();
            PatternRecord pattern = PatternRecordBuilder.builder()
                    .leastSignificantBits(identifier.leastSignificantBits())
                    .mostSignificantBits(identifier.mostSignificantBits())
                    .additionalUuidLongs(identifier.additionalUuidLongs())
                    .nid(patternNid)
                    .versions(versions)
                    .build();
            long string = KernelConcept.STRING.nid();
            long identifierValue = KernelConcept.IDENTIFIER_VALUE.nid();
            versions.addAndBuild(new PatternVersionRecord(pattern, stamp.nid(), registryNid, registryNid,
                    Lists.immutable.of(
                            new FieldDefinitionRecord(string, identifierValue, identifierValue, stamp.nid(), patternNid, 0),
                            new FieldDefinitionRecord(string, registryNid, registryNid, stamp.nid(), patternNid, 1))));
            EntityService.get().putEntity(pattern);
            tx.addComponent(pattern);
            tx.commit();
            log.debug("Created {} (nid={})", label, patternNid);
            return patternNid;
        } catch (Exception e) {
            tx.cancel();
            throw new RuntimeException("Failed to initialize " + label, e);
        }
    }

    /**
     * Returns the NID for {@code registryUuid}, creating a {@code ConceptRecord} stub if absent.
     * The registry concept is used solely as the {@code referencedComponentNid} anchor for
     * coordinate semantics; lookup is via {@code semanticsForComponent} (exact 64-bit key),
     * not {@code semanticsOfPattern} (which suffers from nid element-sequence collisions).
     */
    private long resolveOrCreateRegistryConcept(UUID registryUuid, String label) {
        PublicId pid = PublicIds.of(registryUuid);
        try {
            return EntityService.get().nidForPublicId(pid);
        } catch (IllegalStateException e) {
            // UUID not yet in DB — first use; create the registry concept stub.
        }
        Transaction tx = Transaction.make("Init " + label);
        try {
            StampEntity<?> stamp = tx.getStamp(
                    State.ACTIVE, System.currentTimeMillis(),
                    KernelConcept.USER.nid(),
                    KernelConcept.SOLOR_OVERLAY_MODULE.nid(),
                    KernelConcept.DEVELOPMENT_PATH.nid());
            ConceptRecord stub = ConceptRecord.build(registryUuid, stamp.versions().get(0));
            EntityService.get().putEntity(stub);
            tx.addComponent(stub);
            tx.commit();
        } catch (Exception e) {
            tx.cancel();
            throw new RuntimeException("Failed to initialize " + label, e);
        }
        long nid = EntityService.get().nidForPublicId(PublicIds.of(registryUuid));
        log.debug("Created {} registry concept (nid={})", label, nid);
        return nid;
    }

    // ────────────────────────────────────────────────────────────────────────
    // Deserialization helpers
    // field[0] = coordinate UUID string, field[1] = settings JSON

    private Optional<SavedStampCoordinateResponse> deserializeStampSemantic(SemanticEntity<SemanticEntityVersion> sem) {
        try {
            if (sem.canceled() || sem.versions().isEmpty()) {
                return Optional.empty();
            }
            SemanticEntityVersion ver = sem.versions().get(0);
            String id = (String) ver.fieldValues().get(0);
            String json = (String) ver.fieldValues().get(1);
            StampCoordinateDto settings = objectMapper.readValue(json, StampCoordinateDto.class);
            long time = EntityService.get().getStampFast(ver.stampNid()).time();
            return Optional.of(new SavedStampCoordinateResponse(id, settings, Instant.ofEpochMilli(time).toString()));
        } catch (Exception e) {
            log.warn("Failed to deserialize stamp coordinate semantic nid={}: {}", sem.nid(), e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SavedNavigationCoordinateResponse> deserializeNavigationSemantic(SemanticEntity<SemanticEntityVersion> sem) {
        try {
            if (sem.canceled() || sem.versions().isEmpty()) {
                return Optional.empty();
            }
            SemanticEntityVersion ver = sem.versions().get(0);
            String id = (String) ver.fieldValues().get(0);
            String json = (String) ver.fieldValues().get(1);
            NavigationCoordinateDto settings = objectMapper.readValue(json, NavigationCoordinateDto.class);
            long time = EntityService.get().getStampFast(ver.stampNid()).time();
            return Optional.of(new SavedNavigationCoordinateResponse(id, settings, Instant.ofEpochMilli(time).toString()));
        } catch (Exception e) {
            log.warn("Failed to deserialize navigation coordinate semantic nid={}: {}", sem.nid(), e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SavedLanguageCoordinateResponse> deserializeLanguageSemantic(SemanticEntity<SemanticEntityVersion> sem) {
        try {
            if (sem.canceled() || sem.versions().isEmpty()) {
                return Optional.empty();
            }
            SemanticEntityVersion ver = sem.versions().get(0);
            String id = (String) ver.fieldValues().get(0);
            String json = (String) ver.fieldValues().get(1);
            LanguageCoordinateDto settings = objectMapper.readValue(json, LanguageCoordinateDto.class);
            long time = EntityService.get().getStampFast(ver.stampNid()).time();
            return Optional.of(new SavedLanguageCoordinateResponse(id, settings, Instant.ofEpochMilli(time).toString()));
        } catch (Exception e) {
            log.warn("Failed to deserialize language coordinate semantic nid={}: {}", sem.nid(), e.getMessage());
            return Optional.empty();
        }
    }
}
