package dev.ikm.tinkar.service.controller.knowledgegraph;

import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.service.RecordingStreamObserver;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.proto.AllowedStates;
import dev.ikm.tinkar.service.proto.CoordinateOverride;
import dev.ikm.tinkar.service.proto.KnowledgeGraphConceptRequest;
import dev.ikm.tinkar.service.proto.LanguageCoordinateSettings;
import dev.ikm.tinkar.service.proto.ListLanguageCoordinatesRequest;
import dev.ikm.tinkar.service.proto.ListLanguageCoordinatesResponse;
import dev.ikm.tinkar.service.proto.ListNavigationCoordinatesRequest;
import dev.ikm.tinkar.service.proto.ListNavigationCoordinatesResponse;
import dev.ikm.tinkar.service.proto.ListPatternMembersRequest;
import dev.ikm.tinkar.service.proto.ListPatternMembersResponse;
import dev.ikm.tinkar.service.proto.ListPatternsRequest;
import dev.ikm.tinkar.service.proto.ListPatternsResponse;
import dev.ikm.tinkar.service.proto.ListStampCoordinatesRequest;
import dev.ikm.tinkar.service.proto.ListStampCoordinatesResponse;
import dev.ikm.tinkar.service.proto.NavigationCoordinateSettings;
import dev.ikm.tinkar.service.proto.ProtoLanguagePreset;
import dev.ikm.tinkar.service.proto.ProtoPremiseType;
import dev.ikm.tinkar.service.proto.SaveLanguageCoordinateRequest;
import dev.ikm.tinkar.service.proto.SaveNavigationCoordinateRequest;
import dev.ikm.tinkar.service.proto.SaveStampCoordinateRequest;
import dev.ikm.tinkar.service.proto.SavedLanguageCoordinateResponse;
import dev.ikm.tinkar.service.proto.SavedNavigationCoordinateResponse;
import dev.ikm.tinkar.service.proto.SavedStampCoordinateResponse;
import dev.ikm.tinkar.service.proto.SemanticsWithCoordinateRequest;
import dev.ikm.tinkar.service.proto.StampCoordinateSettings;
import dev.ikm.tinkar.service.proto.TinkarConceptEntityResponse;
import dev.ikm.tinkar.service.proto.TinkarConceptSemanticsResponse;
import dev.ikm.tinkar.service.proto.TinkarSearchQueryResponse;
import dev.ikm.tinkar.service.proto.TinkarSemanticInfoResponse;
import dev.ikm.tinkar.service.service.CoordinateStoreService;
import dev.ikm.tinkar.service.util.ProtoConversionUtils;
import dev.ikm.tinkar.terms.KernelConcept;
import dev.ikm.tinkar.terms.KernelPattern;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import network.ike.foundation.ike.bindings.IkeConcept;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.util.UUID;
import java.util.function.BiConsumer;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the Knowledge Graph gRPC endpoints send, over the service and the saved-coordinate store
 * against the IKE starter set.
 *
 * <p>SOLOR module is named "SOLOR module" by its regular name and "SOLOR module (SOLOR)" by its
 * fully qualified name, so naming it shows which language coordinate a request was answered under.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KnowledgeGraphGrpcControllerTest {

    private static final String MODEL_CONCEPT = uuidOf(IkeConcept.MODEL_CONCEPT);
    private static final String SOLOR_MODULE = uuidOf(KernelConcept.SOLOR_MODULE);
    private static final String ROOT = uuidOf(KernelConcept.ROOT_VERTEX);

    private StarterSetStore store;
    private KnowledgeGraphGrpcController controller;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(KnowledgeGraphGrpcControllerTest.class);
        controller = new KnowledgeGraphGrpcController(store.service(), new CoordinateStoreService());
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── concepts, under the default view or one the request overrides ────────

    @Test
    void inspectConcept_noOverride_namesTheConceptByItsRegularName() {
        TinkarConceptSemanticsResponse response = call(controller::inspectConcept, concept(SOLOR_MODULE));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getConceptDescription()).isEqualTo("SOLOR module");
        assertThat(response.getSemanticsList()).isNotEmpty();
    }

    @Test
    void inspectConcept_aLanguageOverride_namesTheConceptAsItAsks() {
        KnowledgeGraphConceptRequest request = concept(SOLOR_MODULE).toBuilder()
                .setCoordinateOverride(CoordinateOverride.newBuilder()
                        .setLanguagePreset(ProtoLanguagePreset.US_ENGLISH_FULLY_QUALIFIED_NAME))
                .build();

        TinkarConceptSemanticsResponse response = call(controller::inspectConcept, request);

        assertThat(response.getConceptDescription()).isEqualTo("SOLOR module (SOLOR)");
    }

    @Test
    void getChildConcepts_sendsTheConceptsDirectlyUnderIt() {
        TinkarSearchQueryResponse response = call(controller::getChildConcepts, concept(ROOT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getResultsList())
                .extracting(result -> result.getDescriptions().getFullyQualifiedName())
                .contains("Model concept");
    }

    @Test
    void getDescendantConcepts_sendsMoreThanTheChildren() {
        TinkarSearchQueryResponse children = call(controller::getChildConcepts, concept(MODEL_CONCEPT));
        TinkarSearchQueryResponse descendants = call(controller::getDescendantConcepts, concept(MODEL_CONCEPT));

        assertThat(descendants.getSuccess()).as(descendants.getErrorMessage()).isTrue();
        assertThat(descendants.getResultsCount()).isGreaterThan(children.getResultsCount());
    }

    @Test
    void getEntityByPublicId_sendsTheConceptAsEntities() {
        TinkarConceptEntityResponse response = call(controller::getEntityByPublicId, concept(MODEL_CONCEPT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getEntities(0).hasConceptChronology()).isTrue();
    }

    @Test
    void loadConceptEntityGraph_sendsTheConceptAndWhatIsAboutIt() {
        TinkarConceptEntityResponse response = call(controller::loadConceptEntityGraph, concept(MODEL_CONCEPT));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getEntitiesCount()).isGreaterThan(1);
    }

    @Test
    void getSemanticInfo_sendsTheSemanticAConceptsInspectionNamed() {
        PublicId semantic = call(controller::inspectConcept, concept(MODEL_CONCEPT))
                .getSemantics(0).getSemanticPublicId();

        TinkarSemanticInfoResponse response = call(controller::getSemanticInfo,
                KnowledgeGraphConceptRequest.newBuilder().setPublicId(semantic).build());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getSemantic().getSemanticPublicId()).isEqualTo(semantic);
    }

    @Test
    void listPatterns_sendsTheStarterSetsPatterns() {
        ListPatternsResponse response = call(controller::listPatterns, ListPatternsRequest.getDefaultInstance());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getPatternCount()).isPositive();
    }

    @Test
    void listPatternMembers_sendsAPageOfTheMembers_andSaysThereAreMore() {
        ListPatternMembersResponse response = call(controller::listPatternMembers, ListPatternMembersRequest.newBuilder()
                .setPatternId(wire(uuidOf(KernelPattern.DESCRIPTION_PATTERN)))
                .setLimit(3)
                .build());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getMemberIdsList()).hasSize(3);
        assertThat(response.getHasMore()).isTrue();
        assertThat(response.getTotalCount()).isGreaterThan(3);
    }

    @Test
    void listPatternMembers_aReferencedComponent_sendsOnlyTheMembersAboutIt() {
        ListPatternMembersResponse response = call(controller::listPatternMembers, ListPatternMembersRequest.newBuilder()
                .setPatternId(wire(uuidOf(KernelPattern.DESCRIPTION_PATTERN)))
                .setReferencedComponentId(wire(SOLOR_MODULE))
                .build());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getMemberIdsList()).isNotEmpty();
        assertThat(response.getEntitiesList())
                .filteredOn(entity -> entity.hasSemanticChronology()
                        && entity.getSemanticChronology().getPatternForSemanticPublicId()
                                .equals(wire(uuidOf(KernelPattern.DESCRIPTION_PATTERN))))
                .allSatisfy(entity -> assertThat(entity.getSemanticChronology().getReferencedComponentPublicId())
                        .isEqualTo(wire(SOLOR_MODULE)));
    }

    // ── saved coordinates ────────────────────────────────────────────────────

    @Test
    void saveStampCoordinate_isListed_andSavingItAgainAnswersTheSameCoordinate() {
        SaveStampCoordinateRequest request = SaveStampCoordinateRequest.newBuilder()
                .setSettings(StampCoordinateSettings.newBuilder()
                        .setAllowedStates(AllowedStates.ACTIVE)
                        .setPositionPathId(wire(uuidOf(KernelConcept.MASTER_PATH))))
                .build();

        SavedStampCoordinateResponse saved = call(controller::saveStampCoordinate, request);
        SavedStampCoordinateResponse again = call(controller::saveStampCoordinate, request);
        ListStampCoordinatesResponse listed = call(controller::listStampCoordinates,
                ListStampCoordinatesRequest.getDefaultInstance());

        assertThat(saved.getSettings().getAllowedStates()).isEqualTo(AllowedStates.ACTIVE);
        assertThat(ProtoConversionUtils.leastUuid(saved.getSettings().getPositionPathId()))
                .isEqualTo(uuidOf(KernelConcept.MASTER_PATH));
        assertThat(again.getId()).isEqualTo(saved.getId());
        assertThat(listed.getCoordinatesList()).extracting(SavedStampCoordinateResponse::getId)
                .containsOnlyOnce(saved.getId());
    }

    @Test
    void saveNavigationCoordinate_isListed() {
        SavedNavigationCoordinateResponse saved = call(controller::saveNavigationCoordinate,
                SaveNavigationCoordinateRequest.newBuilder()
                        .setSettings(NavigationCoordinateSettings.newBuilder().setPremiseType(ProtoPremiseType.STATED))
                        .build());
        ListNavigationCoordinatesResponse listed = call(controller::listNavigationCoordinates,
                ListNavigationCoordinatesRequest.getDefaultInstance());

        assertThat(saved.getSettings().getPremiseType()).isEqualTo(ProtoPremiseType.STATED);
        assertThat(listed.getCoordinatesList()).extracting(SavedNavigationCoordinateResponse::getId)
                .contains(saved.getId());
    }

    @Test
    void saveLanguageCoordinate_isListed() {
        SavedLanguageCoordinateResponse saved = saveLanguage(ProtoLanguagePreset.GB_ENGLISH_PREFERRED_NAME);
        ListLanguageCoordinatesResponse listed = call(controller::listLanguageCoordinates,
                ListLanguageCoordinatesRequest.getDefaultInstance());

        assertThat(saved.getSettings().getLanguagePreset()).isEqualTo(ProtoLanguagePreset.GB_ENGLISH_PREFERRED_NAME);
        assertThat(listed.getCoordinatesList()).extracting(SavedLanguageCoordinateResponse::getId)
                .contains(saved.getId());
    }

    @Test
    void getSemanticsWithCoordinate_answersUnderTheSavedCoordinatesNamed() {
        SavedLanguageCoordinateResponse fullyQualified = saveLanguage(ProtoLanguagePreset.US_ENGLISH_FULLY_QUALIFIED_NAME);

        TinkarConceptSemanticsResponse response = call(controller::getSemanticsWithCoordinate,
                SemanticsWithCoordinateRequest.newBuilder()
                        .setConceptPublicId(wire(SOLOR_MODULE))
                        .setLanguageCoordinateId(fullyQualified.getId())
                        .build());

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getConceptDescription()).isEqualTo("SOLOR module (SOLOR)");
    }

    @Test
    void getSemanticsWithCoordinate_noCoordinatesNamed_answersUnderTheDefaults() {
        TinkarConceptSemanticsResponse response = call(controller::getSemanticsWithCoordinate,
                SemanticsWithCoordinateRequest.newBuilder().setConceptPublicId(wire(SOLOR_MODULE)).build());

        assertThat(response.getConceptDescription()).isEqualTo("SOLOR module");
    }

    @Test
    void getSemanticsWithCoordinate_aCoordinateNeverSaved_isNotFound() {
        String unsaved = UUID.randomUUID().toString();
        SemanticsWithCoordinateRequest request = SemanticsWithCoordinateRequest.newBuilder()
                .setConceptPublicId(wire(SOLOR_MODULE))
                .setStampCoordinateId(wire(unsaved))
                .build();

        assertThatThrownBy(() -> controller.getSemanticsWithCoordinate(request, new RecordingStreamObserver<>()))
                .isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
                    assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND);
                    assertThat(e.getStatus().getDescription()).contains(unsaved);
                });
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private SavedLanguageCoordinateResponse saveLanguage(ProtoLanguagePreset preset) {
        return call(controller::saveLanguageCoordinate, SaveLanguageCoordinateRequest.newBuilder()
                .setSettings(LanguageCoordinateSettings.newBuilder().setLanguagePreset(preset))
                .build());
    }

    /** Calls a unary endpoint, and answers the one message it sent before completing. */
    private static <Q, R> R call(BiConsumer<Q, RecordingStreamObserver<R>> endpoint, Q request) {
        RecordingStreamObserver<R> observer = new RecordingStreamObserver<>();
        endpoint.accept(request, observer);
        return observer.single();
    }

    private static KnowledgeGraphConceptRequest concept(String uuid) {
        return KnowledgeGraphConceptRequest.newBuilder().setPublicId(wire(uuid)).build();
    }

    private static PublicId wire(String uuid) {
        return PublicId.newBuilder().addUuids(uuid).build();
    }
}
