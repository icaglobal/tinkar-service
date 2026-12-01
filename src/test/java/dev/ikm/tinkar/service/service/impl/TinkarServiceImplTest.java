package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.coordinate.Calculators;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.dto.ChangeHistoryResponse;
import dev.ikm.tinkar.service.dto.ConceptChangeHistoryResponse;
import dev.ikm.tinkar.service.dto.ConceptSearchResponse;
import dev.ikm.tinkar.service.dto.ConceptSemanticsResponse;
import dev.ikm.tinkar.service.dto.DescendantOperationResponse;
import dev.ikm.tinkar.service.dto.EntityCountSummaryResponse;
import dev.ikm.tinkar.service.dto.ReasonerResultsResponse;
import dev.ikm.tinkar.service.dto.SearchSortOption;
import dev.ikm.tinkar.service.proto.TinkarConceptEntityResponse;
import dev.ikm.tinkar.service.proto.TinkarConceptSemanticsResponse;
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

import java.io.File;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link TinkarServiceImpl} answers, run with no part of it replaced against the IKE starter
 * set.
 *
 * <p>A request naming a component the knowledge base does not hold, or text that is not a UUID,
 * is tested for every endpoint in {@code UnknownComponentRequestTest}; these tests cover the
 * answers about components it does hold.
 *
 * <p>The tests share one store, and some write to it, so each asserts only what a write elsewhere
 * cannot change: concepts the starter set holds, and what the test wrote itself.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TinkarServiceImplTest {

    /** "Model concept": a child of the root, with children and descendants of its own. */
    private static final String MODEL_CONCEPT = uuidOf(IkeConcept.MODEL_CONCEPT);
    private static final String ROOT = uuidOf(KernelConcept.ROOT_VERTEX);

    private StarterSetStore store;
    private TinkarServiceImpl service;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(TinkarServiceImplTest.class);
        service = store.service();
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── search ───────────────────────────────────────────────────────────────

    @Test
    void search_findsTheDescriptionsThatHoldTheWord() {
        TinkarSearchQueryResponse response = service.search("English");

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getQuery()).isEqualTo("English");
        assertThat(response.getTotalCount()).isPositive().isEqualTo(response.getResultsCount());
        assertThat(response.getResultsList())
                .extracting(result -> result.getDescriptions().getRegularName())
                .anySatisfy(name -> assertThat(name).containsIgnoringCase("English"));
    }

    @Test
    void search_aWordNoDescriptionHolds_findsNothingAndSucceeds() {
        TinkarSearchQueryResponse response = service.search("zzqxj");

        assertThat(response.getSuccess()).isTrue();
        assertThat(response.getTotalCount()).isZero();
        assertThat(response.getResultsList()).isEmpty();
        assertThat(response.getErrorMessage()).isEmpty();
    }

    @Test
    void search_noQuery_findsNothingAndSucceeds() {
        TinkarSearchQueryResponse response = service.search(null);

        assertThat(response.getSuccess()).isTrue();
        assertThat(response.getQuery()).isEmpty();
        assertThat(response.getResultsList()).isEmpty();
    }

    // ── conceptSearch ────────────────────────────────────────────────────────

    @Test
    void conceptSearch_answersAtMostTheConceptsAskedFor() {
        TinkarSearchQueryResponse limited = service.conceptSearch("English", 2);
        TinkarSearchQueryResponse unlimited = service.conceptSearch("English", null);

        assertThat(limited.getSuccess()).as(limited.getErrorMessage()).isTrue();
        assertThat(unlimited.getSuccess()).as(unlimited.getErrorMessage()).isTrue();
        assertThat(limited.getResultsList()).isNotEmpty().hasSizeLessThanOrEqualTo(2);
        assertThat(unlimited.getResultsCount()).isGreaterThan(limited.getResultsCount());
    }

    // ── conceptSearchWithSort ────────────────────────────────────────────────

    @Test
    void conceptSearchWithSort_topComponent_groupsByConceptBestFirst() {
        ConceptSearchResponse response = service.conceptSearchWithSort("English", 5, SearchSortOption.TOP_COMPONENT);

        assertThat(response.success()).as(response.errorMessage()).isTrue();
        assertThat(response.sortBy()).isEqualTo(SearchSortOption.TOP_COMPONENT);
        assertThat(response.groupedResults()).isNotEmpty()
                .isSortedAccordingTo(Comparator.comparing(ConceptSearchResponse.GroupedSearchResult::topScore).reversed());
        assertThat(response.results()).isNull();
    }

    @Test
    void conceptSearchWithSort_noSortOption_groupsByConcept() {
        ConceptSearchResponse response = service.conceptSearchWithSort("English", 5, null);

        assertThat(response.success()).as(response.errorMessage()).isTrue();
        assertThat(response.sortBy()).isEqualTo(SearchSortOption.TOP_COMPONENT);
        assertThat(response.groupedResults()).isNotEmpty();
    }

    @Test
    void conceptSearchWithSort_semantic_listsEachMatchBestFirst() {
        ConceptSearchResponse response = service.conceptSearchWithSort("English", 5, SearchSortOption.SEMANTIC);

        assertThat(response.success()).as(response.errorMessage()).isTrue();
        assertThat(response.sortBy()).isEqualTo(SearchSortOption.SEMANTIC);
        assertThat(response.results()).isNotEmpty()
                .isSortedAccordingTo(Comparator.comparing(ConceptSearchResponse.SemanticSearchResult::score).reversed());
        assertThat(response.groupedResults()).isNull();
    }

    // ── getEntity ────────────────────────────────────────────────────────────

    @Test
    void getEntity_answersTheConceptByItsNames() {
        TinkarSearchQueryResponse response = service.getEntity(MODEL_CONCEPT);

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getResultsList()).singleElement()
                .extracting(result -> result.getDescriptions().getFullyQualifiedName())
                .isEqualTo("Model concept");
    }

    // ── getChildConcepts and getDescendantConcepts ───────────────────────────

    @Test
    void getChildConcepts_answersTheConceptsDirectlyUnderIt() {
        TinkarSearchQueryResponse response = service.getChildConcepts(ROOT);

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(fullyQualifiedNames(response)).contains("Model concept");
    }

    @Test
    void getChildConcepts_underTheDefaultView_answersAsWithoutOne() {
        TinkarSearchQueryResponse withView = service.getChildConcepts(MODEL_CONCEPT, Calculators.View.Default());

        assertThat(withView.getSuccess()).as(withView.getErrorMessage()).isTrue();
        assertThat(fullyQualifiedNames(withView))
                .containsExactlyInAnyOrderElementsOf(fullyQualifiedNames(service.getChildConcepts(MODEL_CONCEPT)));
    }

    @Test
    void getDescendantConcepts_answersTheChildrenAndTheirsBelowThem() {
        TinkarSearchQueryResponse children = service.getChildConcepts(MODEL_CONCEPT);
        TinkarSearchQueryResponse descendants = service.getDescendantConcepts(MODEL_CONCEPT);

        assertThat(descendants.getSuccess()).as(descendants.getErrorMessage()).isTrue();
        assertThat(descendants.getResultsCount()).isGreaterThan(children.getResultsCount());
        assertThat(publicIds(descendants)).containsAll(publicIds(children));
    }

    @Test
    void getDescendantConcepts_underTheDefaultView_answersAsWithoutOne() {
        TinkarSearchQueryResponse withView = service.getDescendantConcepts(MODEL_CONCEPT, Calculators.View.Default());

        assertThat(withView.getSuccess()).as(withView.getErrorMessage()).isTrue();
        assertThat(withView.getResultsCount()).isEqualTo(service.getDescendantConcepts(MODEL_CONCEPT).getResultsCount());
    }

    // ── LIDR ─────────────────────────────────────────────────────────────────

    // The starter set holds no LIDR records, so these answer that a concept has none.

    @Test
    void getLIDRRecordConceptsFromTestKit_aConceptThatIsNoTestKit_hasNone() {
        TinkarSearchQueryResponse response = service.getLIDRRecordConceptsFromTestKit(MODEL_CONCEPT);

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getTotalCount()).isZero();
        assertThat(response.getResultsList()).isEmpty();
        assertThat(response.getCreatedAt()).isPositive();
    }

    @Test
    void getAllowedResultConceptsFromResultConformance_aConceptThatIsNoResultConformance_hasNone() {
        TinkarSearchQueryResponse response = service.getAllowedResultConceptsFromResultConformance(MODEL_CONCEPT);

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getTotalCount()).isZero();
        assertThat(response.getResultsList()).isEmpty();
    }

    // ── change history, comments and inspection ──────────────────────────────

    @Test
    void getChangeHistory_answersEveryVersionOfTheConcept() {
        ChangeHistoryResponse response = service.getChangeHistory(MODEL_CONCEPT);

        assertThat(response.success()).as(response.errorMessage()).isTrue();
        assertThat(response.entityDescription()).isEqualTo("Model concept");
        assertThat(response.totalVersions()).isPositive();
        assertThat(response.versionChanges()).hasSize(response.totalVersions());
    }

    @Test
    void getConceptChangeHistory_answersTheConceptsVersions() {
        ConceptChangeHistoryResponse response = service.getConceptChangeHistory(MODEL_CONCEPT);

        assertThat(response.success()).as(response.errorMessage()).isTrue();
        assertThat(response.conceptDescription()).isEqualTo("Model concept");
        assertThat(response.conceptChanges()).isNotEmpty();
    }

    @Test
    void createSampleChange_writesACommentTheConceptsCommentsThenHold() {
        ConceptSemanticsResponse before = service.getConceptComments(ROOT);

        ChangeHistoryResponse written = service.createSampleChange(ROOT, "A comment from TinkarServiceImplTest");
        ConceptSemanticsResponse after = service.getConceptComments(ROOT);

        assertThat(written.success()).as(written.errorMessage()).isTrue();
        assertThat(after.success()).as(after.errorMessage()).isTrue();
        assertThat(after.totalCount()).isEqualTo(before.totalCount() + 1);
        assertThat(after.semantics())
                .flatExtracting(semantic -> semantic.fields())
                .extracting(field -> String.valueOf(field.value()))
                .contains("A comment from TinkarServiceImplTest");
    }

    @Test
    void inspectConcept_answersTheSemanticsAboutTheConcept() {
        ConceptSemanticsResponse response = service.inspectConcept(MODEL_CONCEPT);

        assertThat(response.success()).as(response.errorMessage()).isTrue();
        assertThat(response.conceptDescription()).isEqualTo("Model concept");
        assertThat(response.semantics()).isNotEmpty().hasSize(response.totalCount());
    }

    @Test
    void inspectConceptProto_answersAsInspectConcept() {
        TinkarConceptSemanticsResponse proto = service.inspectConceptProto(MODEL_CONCEPT);
        ConceptSemanticsResponse dto = service.inspectConcept(MODEL_CONCEPT);

        assertThat(proto.getSuccess()).as(proto.getErrorMessage()).isTrue();
        assertThat(proto.getConceptDescription()).isEqualTo("Model concept");
        assertThat(proto.getSemanticsCount()).isEqualTo(dto.semantics().size());
    }

    // ── entity graphs ────────────────────────────────────────────────────────

    @Test
    void loadConceptEntityGraph_startsWithTheConceptItself() {
        TinkarConceptEntityResponse response = service.loadConceptEntityGraph(MODEL_CONCEPT);

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getEntitiesCount()).isGreaterThan(1);
        assertThat(response.getEntities(0).hasConceptChronology()).isTrue();
    }

    @Test
    void getEntityByPublicId_answersTheConceptAndWhatIsAboutIt() {
        TinkarConceptEntityResponse response = service.getEntityByPublicId(MODEL_CONCEPT);

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getEntities(0).hasConceptChronology()).isTrue();
        assertThat(response.getEntitiesList()).anySatisfy(entity -> assertThat(entity.hasSemanticChronology()).isTrue());
    }

    // ── writing, saving and reasoning ────────────────────────────────────────

    @Test
    void createAndAddDescendant_putsTheNewConceptUnderItsParent() {
        DescendantOperationResponse created = service.createAndAddDescendant(MODEL_CONCEPT, "A child from TinkarServiceImplTest");

        assertThat(created.success()).as(created.errorMessage()).isTrue();
        assertThat(created.descendantDescription()).isEqualTo("A child from TinkarServiceImplTest");
        assertThat(fullyQualifiedNames(service.getChildConcepts(MODEL_CONCEPT)))
                .contains("A child from TinkarServiceImplTest");
    }

    @Test
    void runReasoner_classifiesTheStarterSet() {
        ReasonerResultsResponse reasoned = service.runReasoner();

        assertThat(reasoned.success()).as(reasoned.errorMessage()).isTrue();
        assertThat(reasoned.classifiedConceptCount()).isPositive();
        assertThat(reasoned.cyclesCount()).isZero();
    }

    @Test
    void saveChanges_savesTheStore() {
        assertThat(service.saveChanges()).containsIgnoringCase("saved successfully");
    }

    @Test
    void discardChanges_saysTheChangesAreMarkedForDiscard() {
        assertThat(service.discardChanges()).containsIgnoringCase("discard");
    }

    /** Last: the rebuild runs on after the call returns, and a search while it runs could miss. */
    @Test
    @Order(Integer.MAX_VALUE)
    void rebuildSearchIndex_startsTheRebuild() {
        String result = service.rebuildSearchIndex();

        assertThat(result).containsIgnoringCase("rebuild").containsIgnoringCase("started");
    }

    @Test
    void importChangeset_aFileThatIsNotThere_failsAndSaysWhy() {
        EntityCountSummaryResponse response = service.importChangeset(new File("/nonexistent/test.pb"), false);

        assertThat(response.success()).isFalse();
        assertThat(response.errorMessage()).contains("/nonexistent/test.pb");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static List<String> fullyQualifiedNames(TinkarSearchQueryResponse response) {
        return response.getResultsList().stream()
                .map(result -> result.getDescriptions().getFullyQualifiedName())
                .toList();
    }

    private static List<String> publicIds(TinkarSearchQueryResponse response) {
        return response.getResultsList().stream()
                .map(TinkarSearchResult::getPublicId)
                .map(Object::toString)
                .toList();
    }
}
