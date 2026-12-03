package dev.ikm.tinkar.service.controller.admin;

import dev.ikm.tinkar.service.HeldTinkarService;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.service.dto.ChangesetJobResult;
import dev.ikm.tinkar.service.dto.EntityCountSummaryResponse;
import dev.ikm.tinkar.service.dto.ExportRequest;
import dev.ikm.tinkar.service.dto.ReasonerResultsResponse;
import dev.ikm.tinkar.service.service.AdminJobQueue;
import dev.ikm.tinkar.service.service.ChangesetJobService;
import dev.ikm.tinkar.service.service.ReasonerRunManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the admin REST endpoints answer, over the service against the IKE starter set: imports
 * and exports of real change sets, and classifications of the starter set.
 *
 * <p>The tests that need an import, export or classification in progress hold it part way
 * through.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminRestControllerTest {

    // A ceiling, not a delay: a wait ends as soon as the job does. Generous, since a busy CI agent
    // running a test JVM per core can take well over 10 s to import or classify the starter set.
    private static final long WAIT_SECONDS = 60;

    private StarterSetStore store;
    private HeldTinkarService service;

    private AdminJobQueue jobs;
    private ReasonerRunManager reasonerRuns;
    private AdminRestController controller;

    @TempDir
    Path exportDir;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(AdminRestControllerTest.class);
        service = store.service();
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    @BeforeEach
    void createController() throws IOException {
        jobs = new AdminJobQueue(3_600_000L);
        reasonerRuns = new ReasonerRunManager(service, jobs);
        ChangesetJobService changesets = new ChangesetJobService(service, jobs, exportDir.toString(), 3_600_000L);
        controller = new AdminRestController(service, reasonerRuns, jobs, changesets, 14_400_000L);
    }

    // ── importChangeset ──────────────────────────────────────────────────────

    @Test
    void importChangeset_importsTheUpload_andReportsEachCount() throws Exception {
        byte[] zip = Files.readAllBytes(StarterSetStore.PB_STARTER_DATA.toPath());

        ResponseEntity<EntityCountSummaryResponse> response = controller.importChangeset(starterSet("starter-set.zip"), true);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        EntityCountSummaryResponse body = response.getBody();
        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.conceptsCount()).isPositive();
        assertThat(body.semanticsCount()).isPositive();
        assertThat(body.patternsCount()).isPositive();
        assertThat(body.stampsCount()).isPositive();
        assertThat(service.imports().getLast().content()).isEqualTo(zip);
    }

    @Test
    void importChangeset_singlePass_importsInOnePass() throws Exception {
        controller.importChangeset(starterSet("starter-set.zip"), false);

        assertThat(service.imports().getLast().multiPass()).isFalse();
    }

    @Test
    void importChangeset_aFileThatIsNoChangeset_failsAndSaysWhy() {
        ResponseEntity<EntityCountSummaryResponse> response = controller.importChangeset(
                new MockMultipartFile("file", "bad.zip", "application/zip", "not a zip".getBytes()), true);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().success()).isFalse();
        assertThat(response.getBody().errorMessage()).isNotBlank();
    }

    @Test
    void importChangeset_deletesTheUploadOnceTheImportEnds() throws Exception {
        controller.importChangeset(starterSet("starter-set.zip"), true);

        assertThat(service.imports().getLast().file()).doesNotExist();
    }

    // ── export ───────────────────────────────────────────────────────────────

    @Test
    void exportEntities_answersTheZipTheExportWrote() throws Exception {
        ResponseEntity<?> response = controller.exportEntities(
                new ExportRequest(ExportRequest.ExportType.FULL, null, null, null));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("Content-Disposition"))
                .startsWith("attachment; filename=\"tinkar-export-FULL-");
        Resource zip = (Resource) response.getBody();
        assertThat(zip.contentLength()).isPositive();
        try (var in = zip.getInputStream()) {
            assertThat(in.readNBytes(2)).as("a ZIP").containsExactly('P', 'K');
        }
    }

    @Test
    void exportEntities_temporalWithoutARange_isRejectedBeforeItQueues() {
        ResponseEntity<?> response = controller.exportEntities(
                new ExportRequest(ExportRequest.ExportType.TEMPORAL, null, null, null));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jobs.list()).isEmpty();
    }

    @Test
    void exportEntities_whenTheExportFails_answers500AndLeavesNoFile() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextExport();
        CompletableFuture<ResponseEntity<?>> response = CompletableFuture.supplyAsync(() ->
                controller.exportEntities(new ExportRequest(ExportRequest.ExportType.FULL, null, null, null)));
        assertThat(hold.awaitReached()).isTrue();

        hold.releaseFailing(new IllegalStateException("store closed"));

        ResponseEntity<?> failed = response.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(((ChangesetJobResult) failed.getBody()).errorMessage()).isEqualTo("store closed");
        assertThat(filesIn(exportDir)).isZero();
    }

    @Test
    void cancelJob_stopsARunningExport_andLeavesNoFile() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextExport();
        controller.exportEntitiesStreaming(new ExportRequest(ExportRequest.ExportType.FULL, null, null, null));
        assertThat(hold.awaitReached()).isTrue();
        String jobId = jobs.list().getFirst().id();

        assertThat(controller.cancelJob(jobId).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        AdminJobQueue.Job<?> job = jobs.find(jobId).orElseThrow();
        for (int i = 0; i < 500 && !job.finished(); i++) {
            Thread.sleep(10);
        }
        assertThat(job.summary().state()).isEqualTo(AdminJobQueue.State.CANCELLED);
        assertThat(filesIn(exportDir)).isZero();
    }

    @Test
    void cancelJob_refusesAnImport() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextImport();
        controller.importChangesetStreaming(starterSet("a.zip"), true);
        assertThat(hold.awaitReached()).isTrue();
        try {
            ResponseEntity<Map<String, String>> response = controller.cancelJob(jobs.list().getFirst().id());

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getBody().get("error")).contains("cannot be cancelled");
        } finally {
            hold.release();
        }
    }

    @Test
    void cancelJob_anUnknownJob_isNotFound() {
        assertThat(controller.cancelJob("no-such-job").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void downloadExport_anUnknownJob_isNotFound() {
        assertThat(controller.downloadExport("no-such-job").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void listJobs_includesFinishedImports() throws Exception {
        controller.importChangeset(starterSet("named.zip"), true);

        assertThat(controller.listJobs())
                .singleElement()
                .satisfies(job -> {
                    assertThat(job.kind()).isEqualTo(AdminJobQueue.Kind.IMPORT);
                    assertThat(job.label()).isEqualTo("Import named.zip");
                    assertThat(job.state()).isEqualTo(AdminJobQueue.State.SUCCEEDED);
                });
    }

    // ── runReasoner ──────────────────────────────────────────────────────────

    @Test
    void runReasoner_waitsForTheRunAndAnswersItsCounts() {
        ResponseEntity<ReasonerResultsResponse> response = controller.runReasoner();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        ReasonerResultsResponse body = response.getBody();
        assertThat(body.success()).as(body.errorMessage()).isTrue();
        assertThat(body.classifiedConceptCount()).isPositive();
        assertThat(body.cyclesCount()).isZero();
    }

    @Test
    void runReasoner_aFailedRun_isAnsweredAsAnError() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        CompletableFuture<ResponseEntity<ReasonerResultsResponse>> response =
                CompletableFuture.supplyAsync(controller::runReasoner);
        assertThat(hold.awaitReached()).isTrue();

        hold.releaseFailing(new IllegalStateException("Exceptions: 4"));

        ReasonerResultsResponse body = response.get(WAIT_SECONDS, TimeUnit.SECONDS).getBody();
        assertThat(body.success()).isFalse();
        assertThat(body.errorMessage()).isEqualTo("Exceptions: 4");
    }

    @Test
    void watchReasoner_beforeAnyRun_hasNoContent() {
        assertThat(controller.watchReasoner().getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void cancelReasoner_whenNothingIsRunning_conflicts() {
        ResponseEntity<Map<String, String>> response = controller.cancelReasoner();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).containsKey("error");
    }

    @Test
    void cancelReasoner_whileRunning_isAccepted_andStopsTheRun() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        // Started over the stream endpoint, which, unlike the blocking one, answers at once.
        controller.runReasonerStreaming();
        assertThat(hold.awaitReached()).isTrue();

        ResponseEntity<Map<String, String>> response = controller.cancelReasoner();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        ReasonerRunManager.Outcome outcome = awaitTheRun();
        assertThat(outcome.state()).isEqualTo(ReasonerRunManager.State.CANCELLED);
        assertThat(ReasonerResultsResponse.from(outcome).cancelled()).isTrue();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** The starter set's change set, uploaded as {@code name}. */
    private static MockMultipartFile starterSet(String name) throws IOException {
        return new MockMultipartFile("file", name, "application/zip",
                Files.readAllBytes(StarterSetStore.PB_STARTER_DATA.toPath()));
    }

    private static long filesIn(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.count();
        }
    }

    /** Waits for the current run to end, whether or not anything is watching it. */
    private ReasonerRunManager.Outcome awaitTheRun() throws Exception {
        CompletableFuture<ReasonerRunManager.Outcome> outcome = new CompletableFuture<>();
        reasonerRuns.watch(new ReasonerRunManager.Watcher() {
            @Override
            public void onPhase(ReasonerRunManager.Phase phase) {
            }

            @Override
            public void onFinished(ReasonerRunManager.Outcome finished) {
                outcome.complete(finished);
            }
        });
        return outcome.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }
}
