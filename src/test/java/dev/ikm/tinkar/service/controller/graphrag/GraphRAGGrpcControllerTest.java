package dev.ikm.tinkar.service.controller.graphrag;

import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.service.RecordingStreamObserver;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.proto.SearchSortOption;
import dev.ikm.tinkar.service.proto.TinkarConceptIdRequest;
import dev.ikm.tinkar.service.proto.TinkarConceptSearchRequest;
import dev.ikm.tinkar.service.proto.TinkarConceptSearchWithSortRequest;
import dev.ikm.tinkar.service.proto.TinkarConceptSearchWithSortResponse;
import dev.ikm.tinkar.service.proto.TinkarRebuildIndexRequest;
import dev.ikm.tinkar.service.proto.TinkarRebuildIndexResponse;
import dev.ikm.tinkar.service.proto.TinkarSearchQueryRequest;
import dev.ikm.tinkar.service.proto.TinkarSearchQueryResponse;
import dev.ikm.tinkar.service.proto.TinkarSearchResult;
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
import java.util.function.BiConsumer;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the Graph RAG gRPC endpoints send, over the service against the IKE starter set.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GraphRAGGrpcControllerTest {

    private static final String MODEL_CONCEPT = uuidOf(IkeConcept.MODEL_CONCEPT);
    private static final String ROOT = uuidOf(KernelConcept.ROOT_VERTEX);

    private StarterSetStore store;
    private GraphRAGGrpcController controller;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(GraphRAGGrpcControllerTest.class);
        controller = new GraphRAGGrpcController(store.service());
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    void search_sendsTheMatchesAndCompletes() {
        TinkarSearchQueryResponse response = call(controller::search,
                TinkarSearchQueryRequest.newBuilder().setQuery("English").build());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getQuery()).isEqualTo("English");
        assertThat(response.getResultsList()).isNotEmpty();
    }

    // ── conceptSearch ────────────────────────────────────────────────────────

    @Test
    void conceptSearch_sendsAtMostTheConceptsAskedFor() {
        TinkarSearchQueryResponse response = call(controller::conceptSearch,
                TinkarConceptSearchRequest.newBuilder().setQuery("English").setMaxResults(2).build());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getResultsList()).isNotEmpty().hasSizeLessThanOrEqualTo(2);
    }

    @Test
    void conceptSearch_noMaxResults_isUnlimited() {
        TinkarSearchQueryResponse limited = call(controller::conceptSearch,
                TinkarConceptSearchRequest.newBuilder().setQuery("English").setMaxResults(2).build());
        TinkarSearchQueryResponse unlimited = call(controller::conceptSearch,
                TinkarConceptSearchRequest.newBuilder().setQuery("English").setMaxResults(0).build());

        assertThat(unlimited.getSuccess()).as(unlimited.getErrorMessage()).isTrue();
        assertThat(unlimited.getResultsCount()).isGreaterThan(limited.getResultsCount());
    }

    // ── conceptSearchWithSort ────────────────────────────────────────────────

    @Test
    void conceptSearchWithSort_topComponent_sendsGroupedResults() {
        TinkarConceptSearchWithSortResponse response = call(controller::conceptSearchWithSort,
                sortedSearch(SearchSortOption.TOP_COMPONENT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getSortBy()).isEqualTo(SearchSortOption.TOP_COMPONENT);
        assertThat(response.getGroupedResultsList()).isNotEmpty();
        assertThat(response.getResultsList()).isEmpty();
    }

    @Test
    void conceptSearchWithSort_semantic_sendsEachMatch() {
        TinkarConceptSearchWithSortResponse response = call(controller::conceptSearchWithSort,
                sortedSearch(SearchSortOption.SEMANTIC));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getSortBy()).isEqualTo(SearchSortOption.SEMANTIC);
        assertThat(response.getResultsList()).isNotEmpty();
        assertThat(response.getGroupedResultsList()).isEmpty();
    }

    // ── concepts by id ───────────────────────────────────────────────────────

    @Test
    void getEntity_sendsTheConcept() {
        TinkarSearchQueryResponse response = call(controller::getEntity, conceptId(MODEL_CONCEPT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(fullyQualifiedNames(response)).containsExactly("Model concept");
    }

    @Test
    void getChildConcepts_sendsTheConceptsDirectlyUnderIt() {
        TinkarSearchQueryResponse response = call(controller::getChildConcepts, conceptId(ROOT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(fullyQualifiedNames(response)).contains("Model concept");
    }

    @Test
    void getDescendantConcepts_sendsMoreThanTheChildren() {
        TinkarSearchQueryResponse children = call(controller::getChildConcepts, conceptId(MODEL_CONCEPT));
        TinkarSearchQueryResponse descendants = call(controller::getDescendantConcepts, conceptId(MODEL_CONCEPT));

        assertThat(descendants.getSuccess()).as(descendants.getErrorMessage()).isTrue();
        assertThat(descendants.getResultsCount()).isGreaterThan(children.getResultsCount());
    }

    @Test
    void aConceptTheKnowledgeBaseDoesNotHold_isAnsweredWithAnError_andTheCallCompletes() {
        String unknown = UUID.randomUUID().toString();

        TinkarSearchQueryResponse response = call(controller::getChildConcepts, conceptId(unknown));

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getErrorMessage()).contains(unknown);
    }

    @Test
    void noPublicId_isAnsweredWithAnError() {
        TinkarSearchQueryResponse response = call(controller::getEntity, TinkarConceptIdRequest.getDefaultInstance());

        assertThat(response.getSuccess()).isFalse();
    }

    // ── LIDR ─────────────────────────────────────────────────────────────────

    // The starter set holds no LIDR records, so a concept has none.

    @Test
    void getLIDRRecordConceptsFromTestKit_sendsNoneForAConceptThatIsNoTestKit() {
        TinkarSearchQueryResponse response = call(controller::getLIDRRecordConceptsFromTestKit, conceptId(MODEL_CONCEPT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getResultsList()).isEmpty();
    }

    @Test
    void getAllowedResultConceptsFromResultConformance_sendsNoneForAConceptThatIsNoResultConformance() {
        TinkarSearchQueryResponse response = call(controller::getAllowedResultConceptsFromResultConformance,
                conceptId(MODEL_CONCEPT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getResultsList()).isEmpty();
    }

    @Test
    void getResultConformanceConceptsFromLIDRRecord_aConceptTheKnowledgeBaseDoesNotHold_isAnsweredWithAnError() {
        String unknown = UUID.randomUUID().toString();

        TinkarSearchQueryResponse response = call(controller::getResultConformanceConceptsFromLIDRRecord,
                conceptId(unknown));

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getErrorMessage()).contains(unknown);
    }

    // ── rebuildSearchIndex ───────────────────────────────────────────────────

    /** Last: the rebuild runs on after the call returns, and a search while it runs could miss. */
    @Test
    @Order(Integer.MAX_VALUE)
    void rebuildSearchIndex_sendsThatTheRebuildStarted() {
        TinkarRebuildIndexResponse response = call(controller::rebuildSearchIndex,
                TinkarRebuildIndexRequest.getDefaultInstance());

        assertThat(response.getSuccess()).isTrue();
        assertThat(response.getMessage()).containsIgnoringCase("started");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** Calls a unary endpoint, and answers the one message it sent before completing. */
    private static <Q, R> R call(BiConsumer<Q, RecordingStreamObserver<R>> endpoint, Q request) {
        RecordingStreamObserver<R> observer = new RecordingStreamObserver<>();
        endpoint.accept(request, observer);
        return observer.single();
    }

    private static TinkarConceptIdRequest conceptId(String uuid) {
        return TinkarConceptIdRequest.newBuilder().setPublicId(PublicId.newBuilder().addUuids(uuid)).build();
    }

    private static TinkarConceptSearchWithSortRequest sortedSearch(SearchSortOption sortBy) {
        return TinkarConceptSearchWithSortRequest.newBuilder()
                .setQuery("English").setMaxResults(5).setSortBy(sortBy).build();
    }

    private static List<String> fullyQualifiedNames(TinkarSearchQueryResponse response) {
        return response.getResultsList().stream()
                .map(TinkarSearchResult::getDescriptions)
                .map(descriptions -> descriptions.getFullyQualifiedName())
                .toList();
    }
}
