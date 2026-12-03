package dev.ikm.tinkar.service.provisioning;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static dev.ikm.tinkar.service.provisioning.FakeRepository.snapshotVersions;
import static dev.ikm.tinkar.service.provisioning.FakeRepository.versions;
import static dev.ikm.tinkar.service.provisioning.FakeRepository.zip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Resolving a dataset's latest snapshot build from a Maven repository and extracting it, against
 * a repository on the loopback address.
 */
class MavenSnapshotArtifactResolverTest {

    private static final String ARTIFACT = "network/ike/data/test-kb";
    private static final DatasetCoordinate LATEST =
            new DatasetCoordinate("network.ike.data", "test-kb", "", "pb", "zip");

    private FakeRepository repository;

    @TempDir
    Path dir;

    @BeforeEach
    void startRepository() throws IOException {
        repository = new FakeRepository();
    }

    @AfterEach
    void stopRepository() {
        repository.close();
    }

    @Test
    void theLatestBaseVersion_isResolvedToItsTimestampedBuild_downloaded_andExtracted() throws Exception {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions("2026-07-08-SNAPSHOT", "2026-11-30-SNAPSHOT", "2026-09-01-SNAPSHOT"))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"", "pom", "2026-11-30-20261130.120000-3"},
                        new String[]{"pb", "zip", "2026-11-30-20261130.120000-3"}))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/test-kb-2026-11-30-20261130.120000-3-pb.zip",
                        zip("test-kb/data.txt", "the data", "test-kb/sub/more.txt", "more"));

        resolver().resolveLatestAndExtract(LATEST, dir.resolve("test-kb"));

        // The archive's one top-level directory is stripped: its contents land in the target.
        assertThat(dir.resolve("test-kb/data.txt")).hasContent("the data");
        assertThat(dir.resolve("test-kb/sub/more.txt")).hasContent("more");
        assertThat(repository.requests()).extracting(FakeRepository.Request::authorization).containsOnlyNulls();
    }

    @Test
    void anExplicitVersion_isUsedWithoutReadingTheVersionList() throws Exception {
        repository.put(ARTIFACT + "/2026-07-08-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"pb", "zip", "2026-07-08-20260708.090000-1"}))
                .put(ARTIFACT + "/2026-07-08-SNAPSHOT/test-kb-2026-07-08-20260708.090000-1-pb.zip",
                        zip("data.txt", "pinned"));

        resolver().resolveLatestAndExtract(
                new DatasetCoordinate("network.ike.data", "test-kb", "2026-07-08-SNAPSHOT", "pb", "zip"),
                dir.resolve("pinned"));

        assertThat(dir.resolve("pinned/data.txt")).hasContent("pinned");
        assertThat(repository.requests()).extracting(FakeRepository.Request::path)
                .noneMatch(path -> path.endsWith("/test-kb/maven-metadata.xml"));
    }

    @Test
    void anArchiveWithSeveralTopLevelEntries_isExtractedAsItIs() throws Exception {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions("2026-11-30-SNAPSHOT"))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"pb", "zip", "2026-11-30-20261130.120000-3"}))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/test-kb-2026-11-30-20261130.120000-3-pb.zip",
                        zip("a/one.txt", "1", "b/two.txt", "2"));

        resolver().resolveLatestAndExtract(LATEST, dir);

        assertThat(dir.resolve("a/one.txt")).hasContent("1");
        assertThat(dir.resolve("b/two.txt")).hasContent("2");
    }

    @Test
    void aBuildWithoutTheClassifier_isAnError_namingWhatWasWanted() {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions("2026-11-30-SNAPSHOT"))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"", "zip", "2026-11-30-20261130.120000-3"}));

        assertThatThrownBy(() -> resolver().resolveLatestAndExtract(LATEST, dir))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("classifier='pb'")
                .hasMessageContaining("type='zip'");
    }

    @Test
    void anArtifactTheRepositoryDoesNotHave_isAnError_namingTheStatus() {
        assertThatThrownBy(() -> resolver().resolveLatestAndExtract(LATEST, dir))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("returned HTTP 404");
    }

    @Test
    void aVersionListWithNoVersions_isAnError() {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions());

        assertThatThrownBy(() -> resolver().resolveLatestAndExtract(LATEST, dir))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("No versions found");
    }

    @Test
    void metadataThatIsNotXml_isAnError() {
        repository.put(ARTIFACT + "/maven-metadata.xml", "this is not xml");

        assertThatThrownBy(() -> resolver().resolveLatestAndExtract(LATEST, dir))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Failed to parse metadata XML");
    }

    @Test
    void anEntryThatWouldLandOutsideTheTarget_isRefused() throws Exception {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions("2026-11-30-SNAPSHOT"))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"pb", "zip", "2026-11-30-20261130.120000-3"}))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/test-kb-2026-11-30-20261130.120000-3-pb.zip",
                        zip("../escaped.txt", "out", "inside.txt", "in"));

        assertThatThrownBy(() -> resolver().resolveLatestAndExtract(LATEST, dir.resolve("target")))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("escapes target directory");
        assertThat(dir.resolve("escaped.txt")).doesNotExist();
    }

    @Test
    void aUsername_isSentAsBasicAuthentication_onEveryRequest() throws Exception {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions("2026-11-30-SNAPSHOT"))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"pb", "zip", "2026-11-30-20261130.120000-3"}))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/test-kb-2026-11-30-20261130.120000-3-pb.zip",
                        zip("data.txt", "x"));

        new MavenSnapshotArtifactResolver(repository.baseUrl(), "reader", "secret")
                .resolveLatestAndExtract(LATEST, dir);

        String expected = "Basic " + Base64.getEncoder().encodeToString("reader:secret".getBytes(StandardCharsets.UTF_8));
        assertThat(repository.requests()).hasSize(3)
                .extracting(FakeRepository.Request::authorization).containsOnly(expected);
    }

    @Test
    void aBaseUrlWithoutATrailingSlash_isAccepted() throws Exception {
        repository.put(ARTIFACT + "/maven-metadata.xml", versions("2026-11-30-SNAPSHOT"))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/maven-metadata.xml", snapshotVersions(
                        new String[]{"pb", "zip", "2026-11-30-20261130.120000-3"}))
                .put(ARTIFACT + "/2026-11-30-SNAPSHOT/test-kb-2026-11-30-20261130.120000-3-pb.zip",
                        zip("data.txt", "x"));
        String withoutSlash = repository.baseUrl().substring(0, repository.baseUrl().length() - 1);

        new MavenSnapshotArtifactResolver(withoutSlash, null, null).resolveLatestAndExtract(LATEST, dir);

        assertThat(Files.exists(dir.resolve("data.txt"))).isTrue();
    }

    private MavenSnapshotArtifactResolver resolver() {
        return new MavenSnapshotArtifactResolver(repository.baseUrl(), "", "");
    }
}
