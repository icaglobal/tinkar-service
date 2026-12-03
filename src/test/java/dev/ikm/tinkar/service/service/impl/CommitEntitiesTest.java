package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.common.id.PublicIds;
import dev.ikm.tinkar.coordinate.Calculators;
import dev.ikm.tinkar.entity.Entity;
import dev.ikm.tinkar.entity.EntityHandle;
import dev.ikm.tinkar.entity.EntityService;
import dev.ikm.tinkar.entity.SemanticEntity;
import dev.ikm.tinkar.entity.changeset.SchemaIds;
import dev.ikm.tinkar.schema.ConceptChronology;
import dev.ikm.tinkar.schema.ConceptVersion;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.FieldDefinition;
import dev.ikm.tinkar.schema.PatternChronology;
import dev.ikm.tinkar.schema.PatternVersion;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.SemanticVersion;
import dev.ikm.tinkar.schema.StampChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.auth.AuthProperties;
import dev.ikm.tinkar.service.auth.Authors;
import dev.ikm.tinkar.service.auth.TokenService;
import dev.ikm.tinkar.service.proto.CommitEntitiesResponse;
import dev.ikm.tinkar.terms.EntityFacade;
import dev.ikm.tinkar.terms.KernelConcept;
import dev.ikm.tinkar.terms.KernelPattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Committing entities sent over gRPC, as Komet does in gRPC mode, against the IKE starter set: the
 * wire messages are decoded and stored, a pattern and its semantics may arrive together, a commit
 * may be sent again, and a commit by another author than the one signed in is refused when the
 * check rejects.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommitEntitiesTest {

    private StarterSetStore store;
    private TinkarServiceImpl service;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(CommitEntitiesTest.class);
        service = store.service();
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    @AfterEach
    void signOutAndLogOnly() {
        SecurityContextHolder.clearContext();
        service.setCommitAuthorCheck(AuthProperties.CommitAuthorCheck.LOG);
    }

    @Test
    void nothingToCommit_isRefused() {
        CommitEntitiesResponse response = service.commitEntities(List.of(), "empty");

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getErrorMessage()).isEqualTo("No entities to commit");
    }

    @Test
    void aNewConceptAndItsName_areStored_andTheNameAnswers() {
        UUID stamp = UUID.randomUUID();
        UUID concept = UUID.randomUUID();

        CommitEntitiesResponse response = service.commitEntities(List.of(
                stamp(stamp, KernelConcept.USER),
                concept(concept, stamp),
                fullyQualifiedName(UUID.randomUUID(), concept, stamp, "A concept committed over gRPC")),
                "New concept");

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getEntitiesCommitted()).as("every entity written, the stamp included").isEqualTo(3);
        long nid = EntityService.get().nidForPublicId(PublicIds.of(concept));
        assertThat(Calculators.View.Default().languageCalculator().getFullyQualifiedNameText(nid))
                .contains("A concept committed over gRPC");
    }

    @Test
    void aPatternAndASemanticOfIt_mayArriveInOneCommit() {
        UUID stamp = UUID.randomUUID();
        UUID pattern = UUID.randomUUID();
        UUID semantic = UUID.randomUUID();

        // The semantic comes first: its NID can only be allocated once its pattern's is.
        CommitEntitiesResponse response = service.commitEntities(List.of(
                semantic(semantic, KernelConcept.SOLOR_MODULE, pattern, stamp, "a note"),
                stamp(stamp, KernelConcept.USER),
                pattern(pattern, stamp)),
                "Pattern with a semantic");

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        Entity<?> stored = EntityHandle.get(EntityService.get().nidForPublicId(PublicIds.of(semantic))).expectEntity();
        assertThat(stored).isInstanceOf(SemanticEntity.class);
        assertThat(((SemanticEntity<?>) stored).patternNid())
                .isEqualTo(EntityService.get().nidForPublicId(PublicIds.of(pattern)));
    }

    @Test
    void theSameCommitSentAgain_succeeds_andStoresNothingTwice() {
        UUID stamp = UUID.randomUUID();
        UUID concept = UUID.randomUUID();
        List<TinkarMsg> commit = List.of(
                stamp(stamp, KernelConcept.USER),
                concept(concept, stamp),
                fullyQualifiedName(UUID.randomUUID(), concept, stamp, "A concept committed twice"));

        CommitEntitiesResponse first = service.commitEntities(commit, "First");
        CommitEntitiesResponse again = service.commitEntities(commit, "Again");

        assertThat(first.getSuccess()).as(first.getErrorMessage()).isTrue();
        assertThat(again.getSuccess()).as(again.getErrorMessage()).isTrue();
        long nid = EntityService.get().nidForPublicId(PublicIds.of(concept));
        assertThat(EntityHandle.get(nid).expectEntity().versions()).hasSize(1);
        assertThat(EntityService.get().semanticsForComponent(nid).count()).isEqualTo(1);
    }

    @Test
    void anotherAuthorsCommit_isRefused_whenTheCheckRejects() {
        signInAsAnAuthorOtherThan(KernelConcept.USER);
        service.setCommitAuthorCheck(AuthProperties.CommitAuthorCheck.REJECT);
        UUID stamp = UUID.randomUUID();
        UUID concept = UUID.randomUUID();

        CommitEntitiesResponse response = service.commitEntities(List.of(
                stamp(stamp, KernelConcept.USER), concept(concept, stamp)), "By another author");

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getErrorMessage()).contains("another author");
        assertThat(storedConcept(concept)).isFalse();
    }

    @Test
    void anotherAuthorsCommit_isStored_whenTheCheckOnlyLogs() {
        signInAsAnAuthorOtherThan(KernelConcept.USER);
        UUID stamp = UUID.randomUUID();
        UUID concept = UUID.randomUUID();

        CommitEntitiesResponse response = service.commitEntities(List.of(
                stamp(stamp, KernelConcept.USER), concept(concept, stamp)), "By another author, logged");

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(storedConcept(concept)).isTrue();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static void signInAsAnAuthorOtherThan(EntityFacade author) {
        Authors.Author other = Authors.list().stream()
                .filter(candidate -> candidate.nid() != author.nid())
                .findFirst()
                .orElseThrow();
        TokenService tokens = new TokenService("a-secret-of-at-least-thirty-two-bytes-for-tests", Duration.ofHours(1),
                Clock.systemUTC());
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(tokens.check(tokens.issue(other).token())));
    }

    private static boolean storedConcept(UUID concept) {
        try {
            return EntityHandle.get(EntityService.get().nidForPublicId(PublicIds.of(concept))).isPresent();
        } catch (IllegalStateException neverSeen) {
            return false;
        }
    }

    private static PublicId id(UUID uuid) {
        return SchemaIds.toSchema(uuid);
    }

    private static PublicId id(EntityFacade component) {
        return id(component.publicId().asUuidArray()[0]);
    }

    private static TinkarMsg stamp(UUID stamp, EntityFacade author) {
        return TinkarMsg.newBuilder().setStampChronology(StampChronology.newBuilder()
                .setPublicId(id(stamp))
                .setFirstStampVersion(StampVersion.newBuilder()
                        .setStatusPublicId(id(KernelConcept.ACTIVE_STATE))
                        .setAuthorPublicId(id(author))
                        .setModulePublicId(id(KernelConcept.SOLOR_OVERLAY_MODULE))
                        .setPathPublicId(id(KernelConcept.DEVELOPMENT_PATH))
                        .setTime(System.currentTimeMillis()))).build();
    }

    private static TinkarMsg concept(UUID concept, UUID stamp) {
        return TinkarMsg.newBuilder().setConceptChronology(ConceptChronology.newBuilder()
                .setPublicId(id(concept))
                .addConceptVersions(ConceptVersion.newBuilder().setStampChronologyPublicId(id(stamp)))).build();
    }

    private static TinkarMsg fullyQualifiedName(UUID description, UUID concept, UUID stamp, String text) {
        return TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                .setPublicId(id(description))
                .setReferencedComponentPublicId(id(concept))
                .setPatternForSemanticPublicId(id(KernelPattern.DESCRIPTION_PATTERN))
                .addSemanticVersions(SemanticVersion.newBuilder()
                        .setStampChronologyPublicId(id(stamp))
                        .addFields(Field.newBuilder().setPublicId(id(KernelConcept.ENGLISH_LANGUAGE)))
                        .addFields(Field.newBuilder().setStringValue(text))
                        .addFields(Field.newBuilder().setPublicId(id(KernelConcept.DESCRIPTION_NOT_CASE_SENSITIVE)))
                        .addFields(Field.newBuilder().setPublicId(id(KernelConcept.FULLY_QUALIFIED_NAME_DESCRIPTION_TYPE)))))
                .build();
    }

    /** A pattern with one string field, about any component. */
    private static TinkarMsg pattern(UUID pattern, UUID stamp) {
        return TinkarMsg.newBuilder().setPatternChronology(PatternChronology.newBuilder()
                .setPublicId(id(pattern))
                .addPatternVersions(PatternVersion.newBuilder()
                        .setStampChronologyPublicId(id(stamp))
                        .setReferencedComponentPurposePublicId(id(KernelConcept.COMPONENT_FIELD))
                        .setReferencedComponentMeaningPublicId(id(KernelConcept.COMPONENT_FIELD))
                        .addFieldDefinitions(FieldDefinition.newBuilder()
                                .setMeaningPublicId(id(KernelConcept.TEXT_FOR_DESCRIPTION))
                                .setPurposePublicId(id(KernelConcept.TEXT_FOR_DESCRIPTION))
                                .setDataTypePublicId(id(KernelConcept.STRING))
                                .setIndex(0)))).build();
    }

    private static TinkarMsg semantic(UUID semantic, EntityFacade referenced, UUID pattern, UUID stamp, String text) {
        return TinkarMsg.newBuilder().setSemanticChronology(SemanticChronology.newBuilder()
                .setPublicId(id(semantic))
                .setReferencedComponentPublicId(id(referenced))
                .setPatternForSemanticPublicId(id(pattern))
                .addSemanticVersions(SemanticVersion.newBuilder()
                        .setStampChronologyPublicId(id(stamp))
                        .addFields(Field.newBuilder().setStringValue(text)))).build();
    }
}
