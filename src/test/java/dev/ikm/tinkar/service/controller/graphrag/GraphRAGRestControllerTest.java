package dev.ikm.tinkar.service.controller.graphrag;

import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.dto.ConceptSearchResponse;
import dev.ikm.tinkar.service.dto.SearchSortOption;
import dev.ikm.tinkar.service.dto.TinkarSearchQueryResponse;
import dev.ikm.tinkar.terms.KernelConcept;
import network.ike.foundation.ike.bindings.IkeConcept;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the Graph RAG REST endpoints answer, over the service against the IKE starter set. Each
 * answers 200, with whether the request succeeded in the body.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GraphRAGRestControllerTest {

    private static final String MODEL_CONCEPT = uuidOf(IkeConcept.MODEL_CONCEPT);
    private static final String ROOT = uuidOf(KernelConcept.ROOT_VERTEX);

    private StarterSetStore store;
    private GraphRAGRestController controller;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(GraphRAGRestControllerTest.class);
        controller = new GraphRAGRestController(store.service());
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    void search_answersTheMatches() {
        TinkarSearchQueryResponse body = ok(controller.search("English"));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.query()).isEqualTo("English");
        assertThat(body.results()).isNotEmpty();
    }

    @Test
    void conceptSearch_answersAtMostTheConceptsAskedFor_orAllWithoutALimit() {
        TinkarSearchQueryResponse limited = ok(controller.conceptSearch("English", 2));
        TinkarSearchQueryResponse unlimited = ok(controller.conceptSearch("English", null));

        assertThat(limited.success()).as(limited.errorMessage()).isTrue();
        assertThat(limited.results()).isNotEmpty().hasSizeLessThanOrEqualTo(2);
        assertThat(unlimited.results()).hasSizeGreaterThan(limited.results().size());
    }

    @Test
    void conceptSearchWithSort_answersInTheOrderAskedFor() {
        ConceptSearchResponse grouped = ok(controller.conceptSearchWithSort("English", 5, SearchSortOption.TOP_COMPONENT));
        ConceptSearchResponse flat = ok(controller.conceptSearchWithSort("English", 5, SearchSortOption.SEMANTIC));

        assertThat(grouped.success()).as(grouped.errorMessage()).isTrue();
        assertThat(grouped.sortBy()).isEqualTo(SearchSortOption.TOP_COMPONENT);
        assertThat(grouped.groupedResults()).isNotEmpty();
        assertThat(flat.sortBy()).isEqualTo(SearchSortOption.SEMANTIC);
        assertThat(flat.results()).isNotEmpty();
    }

    // ── concepts by id ───────────────────────────────────────────────────────

    @Test
    void getEntity_answersTheConcept() {
        TinkarSearchQueryResponse body = ok(controller.getEntity(MODEL_CONCEPT));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(fullyQualifiedNames(body)).containsExactly("Model concept");
    }

    @Test
    void getChildConcepts_answersTheConceptsDirectlyUnderIt() {
        TinkarSearchQueryResponse body = ok(controller.getChildConcepts(ROOT));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(fullyQualifiedNames(body)).contains("Model concept");
    }

    @Test
    void getDescendantConcepts_answersMoreThanTheChildren() {
        TinkarSearchQueryResponse children = ok(controller.getChildConcepts(MODEL_CONCEPT));
        TinkarSearchQueryResponse descendants = ok(controller.getDescendantConcepts(MODEL_CONCEPT));

        assertThat(descendants.success()).as(descendants.errorMessage()).isTrue();
        assertThat(descendants.results()).hasSizeGreaterThan(children.results().size());
    }

    @Test
    void aConceptTheKnowledgeBaseDoesNotHold_isAnsweredWithAnErrorInTheBody() {
        String unknown = UUID.randomUUID().toString();

        TinkarSearchQueryResponse body = ok(controller.getEntity(unknown));

        assertThat(body.success()).isFalse();
        assertThat(body.errorMessage()).contains(unknown);
    }

    // ── LIDR ─────────────────────────────────────────────────────────────────

    // The starter set holds no LIDR records, so a concept has none.

    @Test
    void getLIDRRecordConceptsFromTestKit_answersNoneForAConceptThatIsNoTestKit() {
        TinkarSearchQueryResponse body = ok(controller.getLIDRRecordConceptsFromTestKit(MODEL_CONCEPT));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.totalCount()).isZero();
    }

    @Test
    void getAllowedResultConceptsFromResultConformance_answersNoneForAConceptThatIsNoResultConformance() {
        TinkarSearchQueryResponse body = ok(controller.getAllowedResultConceptsFromResultConformance(MODEL_CONCEPT));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.totalCount()).isZero();
    }

    @Test
    void getResultConformanceConceptsFromLIDRRecord_aConceptTheKnowledgeBaseDoesNotHold_isAnsweredWithAnError() {
        String unknown = UUID.randomUUID().toString();

        TinkarSearchQueryResponse body = ok(controller.getResultConformanceConceptsFromLIDRRecord(unknown));

        assertThat(body.success()).isFalse();
        assertThat(body.errorMessage()).contains(unknown);
    }

    // ── rebuildSearchIndex ───────────────────────────────────────────────────

    /** Last: the rebuild runs on after the call returns, and a search while it runs could miss. */
    @Test
    @Order(Integer.MAX_VALUE)
    void rebuildSearchIndex_answersThatTheRebuildStarted() {
        assertThat(ok(controller.rebuildSearchIndex())).containsIgnoringCase("started");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static <T> T ok(ResponseEntity<T> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        return response.getBody();
    }

    private static List<String> fullyQualifiedNames(TinkarSearchQueryResponse body) {
        return body.results().stream()
                .map(result -> result.descriptions().fullyQualifiedName())
                .toList();
    }
}
