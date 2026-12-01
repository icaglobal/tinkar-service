package dev.ikm.tinkar.service.service;

import dev.ikm.tinkar.common.service.PrimitiveData;
import dev.ikm.tinkar.coordinate.Coordinates;
import dev.ikm.tinkar.coordinate.navigation.NavigationCoordinateRecord;
import dev.ikm.tinkar.coordinate.stamp.StampCoordinateRecord;
import dev.ikm.tinkar.coordinate.stamp.StateSet;
import dev.ikm.tinkar.coordinate.view.calculator.ViewCalculatorWithCache;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.dto.CoordinateOverride;
import dev.ikm.tinkar.service.dto.LanguageCoordinateDto;
import dev.ikm.tinkar.service.dto.LanguagePreset;
import dev.ikm.tinkar.service.dto.NavigationCoordinateDto;
import dev.ikm.tinkar.service.dto.PremiseType;
import dev.ikm.tinkar.service.dto.StampCoordinateDto;
import dev.ikm.tinkar.terms.KernelConcept;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static dev.ikm.tinkar.service.StarterSetStore.uuidOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The coordinates {@link CoordinateFactory} builds from a request, against the IKE starter set,
 * so that the paths and modules a request names are looked up in a real store.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CoordinateFactoryTest {

    private static final String DEVELOPMENT_PATH = uuidOf(KernelConcept.DEVELOPMENT_PATH);
    private static final String MASTER_PATH = uuidOf(KernelConcept.MASTER_PATH);

    private StarterSetStore store;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(CoordinateFactoryTest.class);
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    // ── buildStampCoordinate ─────────────────────────────────────────────────

    @Test
    void buildStampCoordinate_noRequest_isTheLatestActiveOnDevelopment() {
        assertThat(CoordinateFactory.buildStampCoordinate(null))
                .isEqualTo(Coordinates.Stamp.DevelopmentLatestActiveOnly());
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource(nullValues = "null", value = {
            "ACTIVE, ACTIVE",
            "active, ACTIVE",
            "INACTIVE, INACTIVE",
            "ACTIVE_AND_INACTIVE, ACTIVE_AND_INACTIVE",
            "BOGUS_STATE, ACTIVE_AND_INACTIVE",
            "'', ACTIVE_AND_INACTIVE",
            "null, ACTIVE_AND_INACTIVE"})
    void buildStampCoordinate_allowedStates(String requested, String expected) {
        StampCoordinateRecord stamp = CoordinateFactory.buildStampCoordinate(
                new StampCoordinateDto(requested, null, null, null, null, null));

        assertThat(stamp.allowedStates()).isEqualTo(switch (expected) {
            case "ACTIVE" -> StateSet.ACTIVE;
            case "INACTIVE" -> StateSet.INACTIVE;
            default -> StateSet.ACTIVE_AND_INACTIVE;
        });
    }

    @Test
    void buildStampCoordinate_positionTime_isTheTimeAsked_orTheLatest() {
        assertThat(stampAt(99_999L, null).stampPosition().time()).isEqualTo(99_999L);
        assertThat(stampAt(null, null).stampPosition().time()).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void buildStampCoordinate_aPathTheKnowledgeBaseHolds_isThatPath() {
        assertThat(stampAt(null, MASTER_PATH).stampPosition().getPathForPositionNid())
                .isEqualTo(KernelConcept.MASTER_PATH.nid());
    }

    @Test
    void buildStampCoordinate_noPath_isTheDevelopmentPath() {
        assertThat(stampAt(null, null).stampPosition().getPathForPositionNid())
                .isEqualTo(KernelConcept.DEVELOPMENT_PATH.nid());
        assertThat(stampAt(null, " ").stampPosition().getPathForPositionNid())
                .isEqualTo(KernelConcept.DEVELOPMENT_PATH.nid());
    }

    @Test
    void buildStampCoordinate_aPathTheKnowledgeBaseDoesNotHold_isTheDevelopmentPath_andIsAssignedNoNid() {
        UUID unknown = UUID.randomUUID();

        StampCoordinateRecord stamp = stampAt(null, unknown.toString());

        assertThat(stamp.stampPosition().getPathForPositionNid()).isEqualTo(KernelConcept.DEVELOPMENT_PATH.nid());
        assertThat(PrimitiveData.get().hasUuid(unknown)).isFalse();
    }

    @Test
    void buildStampCoordinate_textThatIsNotAUuidForAPath_isTheDevelopmentPath() {
        assertThat(stampAt(null, "not-a-uuid").stampPosition().getPathForPositionNid())
                .isEqualTo(KernelConcept.DEVELOPMENT_PATH.nid());
    }

    @Test
    void buildStampCoordinate_modules_keepThoseTheKnowledgeBaseHolds_inOrder() {
        UUID unknown = UUID.randomUUID();
        List<String> modules = List.of(uuidOf(KernelConcept.SOLOR_MODULE), unknown.toString(), "not-a-uuid",
                uuidOf(KernelConcept.PRIMORDIAL_MODULE));

        StampCoordinateRecord stamp = CoordinateFactory.buildStampCoordinate(
                new StampCoordinateDto(null, null, DEVELOPMENT_PATH, modules, modules, modules));

        long[] known = {KernelConcept.SOLOR_MODULE.nid(), KernelConcept.PRIMORDIAL_MODULE.nid()};
        assertThat(stamp.moduleNids().toArray()).containsExactlyInAnyOrder(known);
        assertThat(stamp.excludedModuleNids().toArray()).containsExactlyInAnyOrder(known);
        assertThat(stamp.modulePriorityNidList().toArray()).containsExactly(known);
        assertThat(PrimitiveData.get().hasUuid(unknown)).as("the unknown module is assigned no nid").isFalse();
    }

    @Test
    void buildStampCoordinate_noModules_filtersNone() {
        StampCoordinateRecord stamp = CoordinateFactory.buildStampCoordinate(
                new StampCoordinateDto(null, null, DEVELOPMENT_PATH, List.of(), null, List.of()));

        assertThat(stamp.moduleNids().size()).isZero();
        assertThat(stamp.excludedModuleNids().size()).isZero();
        assertThat(stamp.modulePriorityNidList().size()).isZero();
    }

    // ── buildNavigationCoordinate ────────────────────────────────────────────

    @Test
    void buildNavigationCoordinate_isTheStatedOrInferredTaxonomy_inferredUnlessAsked() {
        assertThat(CoordinateFactory.buildNavigationCoordinate(new NavigationCoordinateDto(PremiseType.STATED)))
                .isEqualTo(NavigationCoordinateRecord.makeStated());
        assertThat(CoordinateFactory.buildNavigationCoordinate(new NavigationCoordinateDto(PremiseType.INFERRED)))
                .isEqualTo(NavigationCoordinateRecord.makeInferred());
        assertThat(CoordinateFactory.buildNavigationCoordinate(new NavigationCoordinateDto(null)))
                .isEqualTo(NavigationCoordinateRecord.makeInferred());
        assertThat(CoordinateFactory.buildNavigationCoordinate(null))
                .isEqualTo(NavigationCoordinateRecord.makeInferred());
    }

    // ── buildLanguageCoordinate ──────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(LanguagePreset.class)
    void buildLanguageCoordinate_everyPresetBuilds(LanguagePreset preset) {
        assertThat(CoordinateFactory.buildLanguageCoordinate(new LanguageCoordinateDto(preset))).isNotNull();
    }

    @Test
    void buildLanguageCoordinate_noRequest_isUsEnglishRegularName() {
        assertThat(CoordinateFactory.buildLanguageCoordinate(null))
                .isEqualTo(Coordinates.Language.UsEnglishRegularName());
        assertThat(CoordinateFactory.buildLanguageCoordinate(new LanguageCoordinateDto(null)))
                .isEqualTo(Coordinates.Language.UsEnglishRegularName());
    }

    // ── buildCalculator ──────────────────────────────────────────────────────

    @Test
    void buildCalculator_noOverride_isTheDefaultCalculator() {
        assertThat(CoordinateFactory.buildCalculator((CoordinateOverride) null))
                .isSameAs(CoordinateFactory.defaultCalculator());
    }

    @Test
    void buildCalculator_aLanguagePreset_namesConceptsAsItAsks() {
        ViewCalculatorWithCache regular = CoordinateFactory.buildCalculator(
                override(LanguagePreset.US_ENGLISH_REGULAR_NAME));
        ViewCalculatorWithCache fullyQualified = CoordinateFactory.buildCalculator(
                override(LanguagePreset.US_ENGLISH_FULLY_QUALIFIED_NAME));

        assertThat(regular.getDescriptionTextOrNid(KernelConcept.SOLOR_MODULE)).isEqualTo("SOLOR module");
        assertThat(fullyQualified.getDescriptionTextOrNid(KernelConcept.SOLOR_MODULE)).isEqualTo("SOLOR module (SOLOR)");
    }

    private static StampCoordinateRecord stampAt(Long positionTime, String pathId) {
        return CoordinateFactory.buildStampCoordinate(new StampCoordinateDto(null, positionTime, pathId, null, null, null));
    }

    private static CoordinateOverride override(LanguagePreset preset) {
        return new CoordinateOverride(null, null, null, null, null, null, null, preset);
    }
}
