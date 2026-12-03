package dev.ikm.tinkar.service.provisioning;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import static dev.ikm.tinkar.service.provisioning.FakeRepository.snapshotVersions;
import static dev.ikm.tinkar.service.provisioning.FakeRepository.versions;
import static dev.ikm.tinkar.service.provisioning.FakeRepository.zip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Provisioning the dataset {@code dataset.name} names before the application starts: the
 * properties that follow from it, and the download, against a repository on the loopback address.
 */
class DatasetProvisioningEnvironmentPostProcessorTest {

    /** Spring Boot's factory, as it is outside startup: the log is the one supplied. */
    private static final DeferredLogFactory LOGS = Supplier::get;

    private FakeRepository repository;

    @TempDir
    Path dataParent;

    @BeforeEach
    void startRepository() throws IOException {
        repository = new FakeRepository();
    }

    @AfterEach
    void stopRepository() {
        repository.close();
    }

    @Test
    void noDatasetName_changesNothing() {
        StandardEnvironment environment = environment(Map.of());

        process(environment);

        assertThat(environment.getPropertySources().contains("datasetProvisioning")).isFalse();
        assertThat(repository.requests()).isEmpty();
    }

    @Test
    void aDatasetAlreadyPresent_isNotDownloaded_butItsNameAndControllerAreSet() throws IOException {
        Files.createDirectories(dataParent.resolve("gudid"));
        Files.writeString(dataParent.resolve("gudid/marker"), "present");
        StandardEnvironment environment = environment(Map.of(
                "dataset.name", "gudid",
                "data.path.parent", dataParent.toString(),
                "data.path.child", "something-else",
                "dataset.registry.gudid.controllerName", "Open SpinedArrayStore"));

        process(environment);

        assertThat(environment.getProperty("data.path.child")).isEqualTo("gudid");
        assertThat(environment.getProperty("data.controller.name")).isEqualTo("Open SpinedArrayStore");
        assertThat(repository.requests()).isEmpty();
    }

    @Test
    void aDatasetNotPresent_isDownloadedFromItsOwnRepository_intoTheDataDirectory() throws IOException {
        repository.put("network/ike/data/gudid-kb/maven-metadata.xml", versions("2026-11-30-SNAPSHOT"))
                .put("network/ike/data/gudid-kb/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"", "zip", "2026-11-30-20261130.120000-1"}))
                .put("network/ike/data/gudid-kb/2026-11-30-SNAPSHOT/gudid-kb-2026-11-30-20261130.120000-1.zip",
                        zip("gudid/data.txt", "gudid data"));
        StandardEnvironment environment = environment(Map.of(
                "dataset.name", "gudid",
                "data.path.parent", dataParent.toString(),
                "dataset.nexus.baseUrl", "http://127.0.0.1:1/not-this-one/",
                "dataset.registry.gudid.baseUrl", repository.baseUrl(),
                "dataset.registry.gudid.groupId", "network.ike.data",
                "dataset.registry.gudid.artifactId", "gudid-kb"));

        process(environment);

        assertThat(dataParent.resolve("gudid/data.txt")).hasContent("gudid data");
        assertThat(environment.getProperty("data.path.child")).isEqualTo("gudid");
        assertThat(environment.getProperty("data.controller.name")).isNull();
    }

    @Test
    void aDatasetWithNoRegistryEntry_isAnError_namingTheProperties() {
        StandardEnvironment environment = environment(Map.of(
                "dataset.name", "unknown",
                "data.path.parent", dataParent.toString()));

        assertThatThrownBy(() -> process(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dataset.registry.unknown.groupId");
    }

    @Test
    void aDatasetWithNoRepository_isAnError_namingTheProperties() {
        StandardEnvironment environment = environment(Map.of(
                "dataset.name", "gudid",
                "data.path.parent", dataParent.toString(),
                "dataset.registry.gudid.groupId", "network.ike.data",
                "dataset.registry.gudid.artifactId", "gudid-kb"));

        assertThatThrownBy(() -> process(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dataset.registry.gudid.baseUrl")
                .hasMessageContaining("dataset.nexus.baseUrl");
    }

    @Test
    void aDownloadThatFails_isAnError_namingTheDatasetAndRepository() {
        StandardEnvironment environment = environment(Map.of(
                "dataset.name", "gudid",
                "data.path.parent", dataParent.toString(),
                "dataset.nexus.baseUrl", repository.baseUrl(),
                "dataset.registry.gudid.groupId", "network.ike.data",
                "dataset.registry.gudid.artifactId", "gudid-kb"));

        assertThatThrownBy(() -> process(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'gudid'")
                .hasMessageContaining(repository.baseUrl())
                .hasRootCauseMessage("GET " + repository.baseUrl()
                        + "network/ike/data/gudid-kb/maven-metadata.xml returned HTTP 404");
    }

    private static StandardEnvironment environment(Map<String, Object> properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", new HashMap<>(properties)));
        return environment;
    }

    private static void process(StandardEnvironment environment) {
        new DatasetProvisioningEnvironmentPostProcessor(LOGS).postProcessEnvironment(environment, new SpringApplication());
    }
}
