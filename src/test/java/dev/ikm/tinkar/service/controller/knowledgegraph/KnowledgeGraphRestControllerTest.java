package dev.ikm.tinkar.service.controller.knowledgegraph;

import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.dto.ChangeHistoryResponse;
import dev.ikm.tinkar.service.dto.ConceptChangeHistoryResponse;
import dev.ikm.tinkar.service.dto.ConceptSemanticsResponse;
import dev.ikm.tinkar.service.dto.DescendantOperationResponse;
import dev.ikm.tinkar.service.dto.LanguageCoordinateDto;
import dev.ikm.tinkar.service.dto.LanguagePreset;
import dev.ikm.tinkar.service.dto.NavigationCoordinateDto;
import dev.ikm.tinkar.service.dto.PremiseType;
import dev.ikm.tinkar.service.dto.SavedLanguageCoordinateResponse;
import dev.ikm.tinkar.service.dto.SavedNavigationCoordinateResponse;
import dev.ikm.tinkar.service.dto.SavedStampCoordinateResponse;
import dev.ikm.tinkar.service.dto.StampCoordinateDto;
import dev.ikm.tinkar.service.dto.TinkarSearchQueryResponse;
import dev.ikm.tinkar.service.proto.TinkarConceptEntityResponse;
import dev.ikm.tinkar.service.service.CoordinateStoreService;
import dev.ikm.tinkar.terms.KernelConcept;
import network.ike.foundation.ike.bindings.IkeConcept;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the Knowledge Graph REST endpoints answer, over the service and the saved-coordinate store
 * against the IKE starter set.
 *
 * <p>SOLOR module is named "SOLOR module" by its regular name and "SOLOR module (SOLOR)" by its
 * fully qualified name, so naming it shows which language coordinate a request was answered under.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KnowledgeGraphRestControllerTest {

    private static final String MODEL_CONCEPT = uuidOf(IkeConcept.MODEL_CONCEPT);
    private static final String SOLOR_MODULE = uuidOf(KernelConcept.SOLOR_MODULE);
    private static final String ROOT = uuidOf(KernelConcept.ROOT_VERTEX);

    private StarterSetStore store;
    private KnowledgeGraphRestController controller;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(KnowledgeGraphRestControllerTest.class);
        controller = new KnowledgeGraphRestController(store.service(), new CoordinateStoreService());
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── reading, under the default view or one the request overrides ─────────

    @Test
    void inspectConcept_noCoordinates_answersTheConceptsSemantics() {
        ConceptSemanticsResponse body = ok(controller.inspectConcept(SOLOR_MODULE,
                null, null, null, null, null, null, null, null));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.conceptDescription()).isEqualTo("SOLOR module");
        assertThat(body.semantics()).isNotEmpty();
    }

    @Test
    void inspectConcept_onlyActiveVersions_stillAnswersAnActiveConcept() {
        ConceptSemanticsResponse body = ok(controller.inspectConcept(SOLOR_MODULE,
                "ACTIVE", null, null, null, null, null, null, null));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.conceptDescription()).isEqualTo("SOLOR module");
    }

    @Test
    void getChangeHistory_answersTheConceptsVersions() {
        ChangeHistoryResponse body = ok(controller.getChangeHistory(MODEL_CONCEPT,
                null, null, null, null, null, null, null));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.entityDescription()).isEqualTo("Model concept");
        assertThat(body.versionChanges()).isNotEmpty();
    }

    @Test
    void getConceptChangeHistory_answersTheConceptsVersions() {
        ConceptChangeHistoryResponse body = ok(controller.getConceptChangeHistory(MODEL_CONCEPT,
                null, null, null, null, null, null, null));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.conceptChanges()).isNotEmpty();
    }

    @Test
    void getChildConcepts_answersTheConceptsDirectlyUnderIt_statedOrInferred() {
        TinkarSearchQueryResponse inferred = ok(controller.getChildConcepts(ROOT,
                null, null, null, null, null, null, null));
        TinkarSearchQueryResponse stated = ok(controller.getChildConcepts(ROOT,
                null, null, null, null, null, null, PremiseType.STATED));

        assertThat(fullyQualifiedNames(inferred)).contains("Model concept");
        assertThat(fullyQualifiedNames(stated)).contains("Model concept");
    }

    @Test
    void getDescendantConcepts_answersMoreThanTheChildren() {
        TinkarSearchQueryResponse children = ok(controller.getChildConcepts(MODEL_CONCEPT,
                null, null, null, null, null, null, null));
        TinkarSearchQueryResponse descendants = ok(controller.getDescendantConcepts(MODEL_CONCEPT,
                null, null, null, null, null, null, null));

        assertThat(descendants.success()).as(descendants.errorMessage()).isTrue();
        assertThat(descendants.results()).hasSizeGreaterThan(children.results().size());
    }

    @Test
    void loadConceptEntityGraph_answersTheGraphAsProtobufBytes() throws Exception {
        ResponseEntity<byte[]> response = controller.loadConceptEntityGraph(MODEL_CONCEPT);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("application/x-protobuf");
        TinkarConceptEntityResponse graph = TinkarConceptEntityResponse.parseFrom(response.getBody());
        assertThat(graph.getSuccess()).as(graph.getErrorMessage()).isTrue();
        assertThat(graph.getEntitiesCount()).isGreaterThan(1);
    }

    @Test
    void getEntityByPublicId_answersTheEntityAsProtobufBytes() throws Exception {
        ResponseEntity<byte[]> response = controller.getEntityByPublicId(MODEL_CONCEPT);

        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("application/x-protobuf");
        TinkarConceptEntityResponse entity = TinkarConceptEntityResponse.parseFrom(response.getBody());
        assertThat(entity.getSuccess()).as(entity.getErrorMessage()).isTrue();
        assertThat(entity.getEntities(0).hasConceptChronology()).isTrue();
    }

    // ── writing ──────────────────────────────────────────────────────────────

    @Test
    void createSampleChange_writesACommentTheConceptsCommentsThenHold() {
        ChangeHistoryResponse written = ok(controller.createSampleChange(ROOT, "A comment from KnowledgeGraphRestControllerTest"));
        ConceptSemanticsResponse comments = ok(controller.getConceptComments(ROOT,
                null, null, null, null, null, null, null));

        assertThat(written.success()).as(written.errorMessage()).isTrue();
        assertThat(comments.semantics())
                .flatExtracting(semantic -> semantic.fields())
                .extracting(field -> String.valueOf(field.value()))
                .contains("A comment from KnowledgeGraphRestControllerTest");
    }

    @Test
    void aNewConcept_canBeAddedUnderASecondParent_andRemovedFromIt() {
        DescendantOperationResponse created = ok(controller.createAndAddDescendant(MODEL_CONCEPT,
                "A child from KnowledgeGraphRestControllerTest"));
        assertThat(created.success()).as(created.errorMessage()).isTrue();
        String child = created.descendantConceptId();

        DescendantOperationResponse added = ok(controller.addDescendant(ROOT, child));
        assertThat(added.success()).as(added.errorMessage()).isTrue();
        assertThat(childrenOf(ROOT)).contains("A child from KnowledgeGraphRestControllerTest");

        DescendantOperationResponse removed = ok(controller.removeDescendant(ROOT, child));
        assertThat(removed.success()).as(removed.errorMessage()).isTrue();
        assertThat(childrenOf(ROOT)).doesNotContain("A child from KnowledgeGraphRestControllerTest");
        assertThat(childrenOf(MODEL_CONCEPT)).contains("A child from KnowledgeGraphRestControllerTest");
    }

    // ── navigating: which children are leaves, and the line down to a concept ──

    @Test
    void getChildConcepts_marksEachChildWithWhetherItHasChildren() {
        DescendantOperationResponse leaf = ok(controller.createAndAddDescendant(MODEL_CONCEPT,
                "A leaf from KnowledgeGraphRestControllerTest"));
        assertThat(leaf.success()).as(leaf.errorMessage()).isTrue();

        List<TinkarSearchQueryResponse.SearchResult> underRoot = ok(controller.getChildConcepts(ROOT,
                null, null, null, null, null, null, null)).results();
        List<TinkarSearchQueryResponse.SearchResult> underModelConcept = ok(controller.getChildConcepts(MODEL_CONCEPT,
                null, null, null, null, null, null, null)).results();

        assertThat(underRoot).isNotEmpty().allSatisfy(child -> assertThat(child.hasChildren()).isNotNull());
        assertThat(underRoot)
                .filteredOn(child -> child.publicId().contains(MODEL_CONCEPT))
                .singleElement()
                .satisfies(modelConcept -> assertThat(modelConcept.hasChildren()).isTrue());
        assertThat(underModelConcept)
                .filteredOn(child -> child.publicId().contains(leaf.descendantConceptId()))
                .singleElement()
                .satisfies(newLeaf -> assertThat(newLeaf.hasChildren()).isFalse());
    }

    @Test
    void getLineage_runsFromTheRootDownToTheConcept_eachAChildOfTheOneBefore() {
        TinkarSearchQueryResponse line = ok(controller.getLineage(SOLOR_MODULE,
                null, null, null, null, null, null, null));

        assertThat(line.success()).as(line.errorMessage()).isTrue();
        List<String> ids = line.results().stream().map(result -> result.publicId().getFirst()).toList();
        assertThat(ids).hasSizeGreaterThan(2).startsWith(ROOT).endsWith(SOLOR_MODULE).doesNotHaveDuplicates();
        for (int i = 1; i < ids.size(); i++) {
            String parent = ids.get(i - 1);
            assertThat(ok(controller.getChildConcepts(parent, null, null, null, null, null, null, null)).results())
                    .as("children of %s", parent)
                    .extracting(child -> child.publicId().getFirst())
                    .contains(ids.get(i));
        }
        assertThat(line.results()).allSatisfy(result -> assertThat(result.hasChildren()).isNull());
    }

    @Test
    void getLineage_ofTheRoot_isTheRootAlone() {
        TinkarSearchQueryResponse line = ok(controller.getLineage(ROOT, null, null, null, null, null, null, null));

        assertThat(line.results()).extracting(result -> result.publicId().getFirst()).containsExactly(ROOT);
    }

    @Test
    void removeDescendant_aConceptThatIsNotAChildOfIt_isRefused() {
        DescendantOperationResponse removed = ok(controller.removeDescendant(MODEL_CONCEPT, ROOT));

        assertThat(removed.success()).isFalse();
        assertThat(removed.errorMessage()).contains("No navigation relationship");
    }

    @Test
    void removeDescendant_fromAConceptWithNoChildren_isRefused() {
        DescendantOperationResponse created = ok(controller.createAndAddDescendant(MODEL_CONCEPT,
                "A childless concept from KnowledgeGraphRestControllerTest"));
        assertThat(created.success()).as(created.errorMessage()).isTrue();

        DescendantOperationResponse removed = ok(controller.removeDescendant(created.descendantConceptId(), MODEL_CONCEPT));

        assertThat(removed.success()).isFalse();
        assertThat(removed.errorMessage()).contains("No navigation relationship");
    }

    @Test
    void saveChanges_savesTheStore() {
        assertThat(ok(controller.saveChanges())).containsIgnoringCase("saved successfully");
    }

    @Test
    void discardChanges_saysTheChangesAreMarkedForDiscard() {
        assertThat(ok(controller.discardChanges())).containsIgnoringCase("discard");
    }

    // ── saved coordinates ────────────────────────────────────────────────────

    @Test
    void saveStampCoordinate_isCreatedAndListed() {
        ResponseEntity<SavedStampCoordinateResponse> response = controller.saveStampCoordinate(
                new StampCoordinateDto("ACTIVE", null, uuidOf(KernelConcept.MASTER_PATH), null, null, null));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(ok(controller.listStampCoordinates())).extracting(SavedStampCoordinateResponse::id)
                .contains(response.getBody().id());
    }

    @Test
    void saveNavigationCoordinate_isCreatedAndListed() {
        ResponseEntity<SavedNavigationCoordinateResponse> response = controller.saveNavigationCoordinate(
                new NavigationCoordinateDto(PremiseType.STATED));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(ok(controller.listNavigationCoordinates())).extracting(SavedNavigationCoordinateResponse::id)
                .contains(response.getBody().id());
    }

    @Test
    void getSemanticsWithCoordinate_answersUnderTheSavedLanguageCoordinate() {
        ResponseEntity<SavedLanguageCoordinateResponse> saved = controller.saveLanguageCoordinate(
                new LanguageCoordinateDto(LanguagePreset.US_ENGLISH_FULLY_QUALIFIED_NAME));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(ok(controller.listLanguageCoordinates())).extracting(SavedLanguageCoordinateResponse::id)
                .contains(saved.getBody().id());

        ConceptSemanticsResponse body = ok(controller.getSemanticsWithCoordinate(SOLOR_MODULE,
                null, null, saved.getBody().id()));

        assertThat(body.conceptDescription()).isEqualTo("SOLOR module (SOLOR)");
    }

    @Test
    void getSemanticsWithCoordinate_noCoordinatesNamed_answersUnderTheDefaults() {
        ConceptSemanticsResponse body = ok(controller.getSemanticsWithCoordinate(SOLOR_MODULE, null, null, null));

        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.conceptDescription()).isEqualTo("SOLOR module");
    }

    @Test
    void getSemanticsWithCoordinate_aCoordinateNeverSaved_isNotFound() {
        String unsaved = UUID.randomUUID().toString();

        assertThatThrownBy(() -> controller.getSemanticsWithCoordinate(SOLOR_MODULE, null, unsaved, null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getReason()).contains(unsaved);
                });
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private List<String> childrenOf(String conceptId) {
        return fullyQualifiedNames(ok(controller.getChildConcepts(conceptId, null, null, null, null, null, null, null)));
    }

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
