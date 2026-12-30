package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.schema.TinkarMsg;
import dev.ikm.tinkar.service.dto.ConceptSearchResponse;
import dev.ikm.tinkar.service.dto.SearchSortOption;
import dev.ikm.tinkar.service.proto.CommitEntitiesResponse;
import dev.ikm.tinkar.service.StarterSetStore;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A failure inside the server is told to a client in plain words, without the exception's own text. */
class ServerProblemTest {

    private static final String TOLD = "There was a problem on the server.";

    @Test
    void aCommitThatCannotBeRead_andASearchThatFails() throws IOException {
        StarterSetStore store = StarterSetStore.start(ServerProblemTest.class);
        TinkarServiceImpl service = store.service();
        CommitEntitiesResponse commit;
        try {
            commit = service.commitEntities(List.of(TinkarMsg.getDefaultInstance()), "Unreadable");
        } finally {
            store.close();
        }
        assertThat(commit.getSuccess()).isFalse();
        assertThat(commit.getErrorMessage()).isEqualTo(TOLD);

        // The store is closed, so any search fails.
        ConceptSearchResponse search = service.conceptSearchWithSort("module", 10, SearchSortOption.TOP_COMPONENT);
        assertThat(search.success()).isFalse();
        assertThat(search.errorMessage()).isEqualTo(TOLD);
    }
}
