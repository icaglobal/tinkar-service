package dev.ikm.tinkar.service.service.impl;

import dev.ikm.tinkar.common.service.PrimitiveData;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link TinkarPrimitiveImpl} opening the store itself, as it does when the application starts:
 * the store is not running yet. The store cannot start again in a JVM where it has stopped, so the
 * refusal, which never starts it, runs first.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TinkarPrimitiveStartupTest {

    @TempDir
    Path dataParent;

    @AfterAll
    void stopStore() {
        if (PrimitiveData.running()) {
            PrimitiveData.stop();
        }
    }

    @Test
    @Order(1)
    void aControllerThatDoesNotExist_isRefused_andTheStoreIsNotStarted() {
        assertThat(PrimitiveData.running()).isFalse();

        assertThatThrownBy(() -> new TinkarPrimitiveImpl(dataParent.toString(), "missing", "No such store"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Failed to initialize Tinkar data store");
        assertThat(PrimitiveData.running()).isFalse();
    }

    @Test
    @Order(2)
    void theNamedController_isSelected_andTheStoreStarted() {
        assertThat(PrimitiveData.running()).isFalse();

        new TinkarPrimitiveImpl(dataParent.toString(), "empty", "Load Memory-Only 64-bit Store");

        assertThat(PrimitiveData.running()).isTrue();
    }
}
