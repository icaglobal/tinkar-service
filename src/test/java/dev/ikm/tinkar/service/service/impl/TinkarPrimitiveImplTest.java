package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.common.id.PublicId;
import dev.ikm.tinkar.common.service.PrimitiveData;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.service.UnknownComponentException;
import dev.ikm.tinkar.terms.KernelConcept;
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

    private static List<String> uuids(List<PublicId> publicIds) {
        return publicIds.stream().map(StarterSetStore::uuidOf).toList();
    }
}
