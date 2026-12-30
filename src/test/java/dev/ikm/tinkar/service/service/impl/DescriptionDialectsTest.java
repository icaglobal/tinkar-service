package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.common.id.PublicId;
import dev.ikm.tinkar.common.id.PublicIds;
import dev.ikm.tinkar.common.service.PrimitiveData;
import dev.ikm.tinkar.entity.EntityHandle;
import dev.ikm.tinkar.entity.EntityService;
import dev.ikm.tinkar.entity.EntityVersion;
import dev.ikm.tinkar.entity.changeset.SchemaIds;
import dev.ikm.tinkar.schema.TinkarMsg;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.proto.TinkarConceptEntityResponse;
import dev.ikm.tinkar.terms.KernelConcept;
import dev.ikm.tinkar.terms.KernelPattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wherever the service sends a component's descriptions it sends their dialects too, so that a client
 * names the component by the description its user's dialect prefers.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DescriptionDialectsTest {

    private StarterSetStore store;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(DescriptionDialectsTest.class);
    }

    @AfterAll
    void closeStore() throws IOException {
        store.close();
    }

    @Test
    void anEntityComesWithTheDialectsOfItsNames() {
        TinkarConceptEntityResponse response = store.service()
                .getEntityByPublicId(StarterSetStore.uuidOf(KernelConcept.ENGLISH_LANGUAGE));

        assertDialectsSent(response.getEntitiesList());
    }

    @Test
    void aDescriptionComesWithItsDialects() {
        PublicId description = EntityService.get().semanticsForComponentOfPattern(
                KernelConcept.ENGLISH_LANGUAGE.nid(), KernelPattern.DESCRIPTION_PATTERN.nid()).toList().getFirst().publicId();

        TinkarConceptEntityResponse response = store.service().getEntityByPublicId(StarterSetStore.uuidOf(description));

        assertDialectsSent(response.getEntitiesList());
    }

    @Test
    void aConceptsGraphComesWithTheDialectsOfEveryNameInIt() {
        TinkarConceptEntityResponse response = store.service()
                .loadConceptEntityGraph(StarterSetStore.uuidOf(KernelConcept.ENGLISH_LANGUAGE));

        assertDialectsSent(response.getEntitiesList());
    }

    @Test
    void aPatternsGraphIsSentToo_soThatAPatternFoundByASearchOpens() {
        TinkarConceptEntityResponse response = store.service()
                .loadConceptEntityGraph(StarterSetStore.uuidOf(KernelPattern.DESCRIPTION_PATTERN));

        assertThat(response.getSuccess()).as(response.getErrorMessage()).isTrue();
        assertThat(response.getEntitiesList()).anySatisfy(sent -> {
            assertThat(sent.hasPatternChronology()).isTrue();
            assertThat(nid(sent.getPatternChronology().getPublicId())).isEqualTo(KernelPattern.DESCRIPTION_PATTERN.nid());
        });
        assertDialectsSent(response.getEntitiesList());
    }

    @Test
    void patternsAndTheirMembersComeWithTheDialectsOfTheirNames() {
        assertDialectsSent(store.service().listPatterns().getEntitiesList());
        assertDialectsSent(store.service().listPatternMembers(
                StarterSetStore.uuidOf(KernelPattern.EL_PLUS_PLUS_STATED_AXIOMS_PATTERN), 0, 20, null, null).getEntitiesList());
    }

    /** Checks that every dialect the store holds of the descriptions sent was sent, once, with its stamps. */
    private static void assertDialectsSent(List<TinkarMsg> sent) {
        List<Long> semantics = sent.stream().filter(TinkarMsg::hasSemanticChronology)
                .map(message -> nid(message.getSemanticChronology().getPublicId())).toList();
        List<Long> stamps = sent.stream().filter(TinkarMsg::hasStampChronology)
                .map(message -> nid(message.getStampChronology().getPublicId())).toList();
        List<Long> dialects = sent.stream().filter(TinkarMsg::hasSemanticChronology)
                .filter(message -> nid(message.getSemanticChronology().getPatternForSemanticPublicId())
                        == KernelPattern.DESCRIPTION_PATTERN.nid())
                .map(message -> nid(message.getSemanticChronology().getPublicId()))
                .flatMap(DescriptionDialectsTest::dialectsOf)
                .toList();

        assertThat(dialects).as("precondition: the descriptions sent have dialects").isNotEmpty();
        assertThat(semantics).doesNotHaveDuplicates().containsAll(dialects);
        for (long dialect : dialects) {
            for (EntityVersion version : EntityHandle.get(dialect).expectEntity().versions()) {
                assertThat(stamps).contains(version.stampNid());
            }
        }
    }

    private static Stream<Long> dialectsOf(long description) {
        return Stream.of(KernelPattern.US_DIALECT_PATTERN, KernelPattern.GB_DIALECT_PATTERN)
                .flatMap(dialect -> EntityService.get().semanticsForComponentOfPattern(description, dialect.nid()))
                .map(semantic -> semantic.nid());
    }

    private static long nid(dev.ikm.tinkar.schema.PublicId id) {
        return PrimitiveData.nid(PublicIds.of(SchemaIds.uuids(id)));
    }
}
