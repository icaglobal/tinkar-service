package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.common.id.PublicId;
import dev.ikm.tinkar.common.id.PublicIds;
import dev.ikm.tinkar.common.service.PrimitiveData;
import dev.ikm.tinkar.coordinate.Calculators;
import dev.ikm.tinkar.entity.EntityService;
import dev.ikm.tinkar.entity.SemanticEntityVersion;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.service.UnknownComponentException;
import dev.ikm.tinkar.terms.KernelConcept;
import dev.ikm.tinkar.terms.KernelPattern;
import network.ike.foundation.ike.bindings.IkeConcept;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link TinkarPrimitiveImpl} answers, run with no part of it replaced against the IKE
 * starter set. {@link TinkarPrimitiveImpl#ancestorOf} is tested in
 * {@code TinkarPrimitiveNavigationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TinkarPrimitiveImplTest {

    private static final PublicId MODEL_CONCEPT = IkeConcept.MODEL_CONCEPT.publicId();
    private static final PublicId ROOT = KernelConcept.ROOT_VERTEX.publicId();

    private StarterSetStore store;
    private TinkarPrimitiveImpl primitive;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(TinkarPrimitiveImplTest.class);
        primitive = store.primitive();
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── getPublicId ──────────────────────────────────────────────────────────

    @Test
    void getPublicId_aConceptTheKnowledgeBaseHolds_isItsPublicId() {
        PublicId publicId = primitive.getPublicId(uuidOf(MODEL_CONCEPT));

        assertThat(publicId.asUuidList()).containsExactlyElementsOf(MODEL_CONCEPT.asUuidList());
    }

    @Test
    void getPublicId_textThatIsNotAUuid_isRefused() {
        assertThatThrownBy(() -> primitive.getPublicId("not-valid-uuid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getPublicId_aUuidTheKnowledgeBaseDoesNotHold_isRefused() {
        String unknown = UUID.randomUUID().toString();

        assertThatThrownBy(() -> primitive.getPublicId(unknown))
                .isInstanceOf(UnknownComponentException.class)
                .hasMessageContaining(unknown);
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    void search_findsTheConceptsWhoseDescriptionsHoldTheWord() throws Exception {
        List<PublicId> found = primitive.search("English", 10);

        assertThat(found).isNotEmpty().hasSizeLessThanOrEqualTo(10);
        assertThat(primitive.descriptionsOf(found))
                .anySatisfy(description -> assertThat(description).containsIgnoringCase("English"));
    }

    @Test
    void search_aWordNoDescriptionHolds_findsNothing() throws Exception {
        assertThat(primitive.search("zzqxj", 10)).isEmpty();
    }

    // ── navigation ───────────────────────────────────────────────────────────

    @Test
    void childrenOf_answersTheConceptsDirectlyUnderIt() {
        assertThat(uuids(primitive.childrenOf(ROOT))).contains(uuidOf(MODEL_CONCEPT));
    }

    @Test
    void parentsOf_answersTheConceptsDirectlyAboveIt() {
        assertThat(uuids(primitive.parentsOf(MODEL_CONCEPT))).containsExactly(uuidOf(ROOT));
    }

    @Test
    void descendantsOf_answersTheChildrenAndEveryConceptBelowThem() {
        List<String> children = uuids(primitive.childrenOf(MODEL_CONCEPT));
        List<String> descendants = uuids(primitive.descendantsOf(MODEL_CONCEPT));

        assertThat(descendants).containsAll(children).hasSizeGreaterThan(children.size());
        assertThat(descendants).doesNotContain(uuidOf(MODEL_CONCEPT), uuidOf(ROOT));
    }

    // ── descriptionsOf ───────────────────────────────────────────────────────

    @Test
    void descriptionsOf_answersEachConceptsName() {
        assertThat(primitive.descriptionsOf(List.of(MODEL_CONCEPT))).contains("Model concept");
    }

    // ── LIDR ─────────────────────────────────────────────────────────────────

    // The starter set holds no LIDR records, so a concept has none.

    @Test
    void getLidrRecordSemanticsFromTestKit_aConceptThatIsNoTestKit_hasNone() {
        assertThat(primitive.getLidrRecordSemanticsFromTestKit(MODEL_CONCEPT)).isEmpty();
    }

    @Test
    void getAllowedResultsFromResultConformance_aConceptThatIsNoResultConformance_hasNone() {
        assertThat(primitive.getAllowedResultsFromResultConformance(MODEL_CONCEPT)).isEmpty();
    }

    // ── memberOf ─────────────────────────────────────────────────────────────

    @Test
    void memberOf_aPattern_answersTheComponentsItsSemanticsAreAbout() {
        List<PublicId> members = primitive.memberOf(KernelPattern.DESCRIPTION_PATTERN.publicId());

        assertThat(uuids(members)).contains(uuidOf(MODEL_CONCEPT), uuidOf(KernelConcept.SOLOR_MODULE));
    }

    @Test
    void memberOf_aConcept_hasNone() {
        assertThat(primitive.memberOf(MODEL_CONCEPT)).isEmpty();
    }

    @Test
    void memberOf_aComponentTheKnowledgeBaseDoesNotHold_hasNone() {
        assertThat(primitive.memberOf(PublicIds.of(UUID.randomUUID()))).isEmpty();
    }

    // ── getPublicIdForDevice ─────────────────────────────────────────────────

    @Test
    void getPublicIdForDevice_anIdentifierValue_answersTheComponentItIdentifies() {
        SemanticEntityVersion identifier = anIdentifier();
        String value = Calculators.View.Default().latestPatternEntityVersion(KernelPattern.IDENTIFIER_PATTERN).get()
                .getFieldWithMeaning(KernelConcept.IDENTIFIER_VALUE, identifier);

        PublicId found = primitive.getPublicIdForDevice(value);

        assertThat(found).isNotNull();
        assertThat(uuidOf(found)).isEqualTo(uuidOf(identifier.referencedComponent().publicId()));
    }

    @Test
    void getPublicIdForDevice_aValueNothingIsIdentifiedBy_isNull() {
        assertThat(primitive.getPublicIdForDevice("no device is identified by this " + UUID.randomUUID())).isNull();
    }

    // ── close ────────────────────────────────────────────────────────────────

    /** Last: it stops the store the other tests read. */
    @Test
    @Order(Integer.MAX_VALUE)
    void close_stopsTheStore_andClosingAgainDoesNothing() {
        assertThat(PrimitiveData.running()).isTrue();

        primitive.close();
        assertThat(PrimitiveData.running()).isFalse();

        primitive.close();
        assertThat(PrimitiveData.running()).isFalse();
    }

    /** The latest version of an identifier semantic in the starter set: the first the store lists. */
    private static SemanticEntityVersion anIdentifier() {
        AtomicReference<SemanticEntityVersion> first = new AtomicReference<>();
        EntityService.get().forEachSemanticOfPattern(KernelPattern.IDENTIFIER_PATTERN.nid(), semantic -> {
            if (first.get() == null) {
                Calculators.View.Default().latest(semantic).ifPresent(first::set);
            }
        });
        assertThat(first.get()).as("an identifier semantic in the starter set").isNotNull();
        return first.get();
    }

    private static List<String> uuids(List<PublicId> publicIds) {
        return publicIds.stream().map(StarterSetStore::uuidOf).toList();
    }
}
