package dev.ikm.tinkar.service.controller.admin;

import com.google.protobuf.ByteString;
import dev.ikm.tinkar.service.HeldTinkarService;
import dev.ikm.tinkar.service.RecordingServerCall;
import dev.ikm.tinkar.service.RecordingStreamObserver;
import dev.ikm.tinkar.service.StarterSetStore;
import dev.ikm.tinkar.terms.KernelPattern;
import dev.ikm.tinkar.service.proto.CancelJobRequest;
import dev.ikm.tinkar.service.proto.CancelJobResponse;
import dev.ikm.tinkar.service.proto.CancelReasonerRequest;
import dev.ikm.tinkar.service.proto.CancelReasonerResponse;
import dev.ikm.tinkar.service.proto.ExportEntitiesRequest;
import dev.ikm.tinkar.service.proto.ExportType;
import dev.ikm.tinkar.service.proto.ImportChangesetChunk;
import dev.ikm.tinkar.service.proto.ImportChangesetStart;
import dev.ikm.tinkar.service.proto.JobEvent;
import dev.ikm.tinkar.service.proto.JobResult;
import dev.ikm.tinkar.service.proto.RunReasonerEvent;
import dev.ikm.tinkar.service.proto.RunReasonerRequest;
import dev.ikm.tinkar.service.proto.RunReasonerResult;
import dev.ikm.tinkar.service.proto.WatchJobRequest;
import dev.ikm.tinkar.service.proto.WatchReasonerRequest;
import dev.ikm.tinkar.service.service.AdminJobQueue;
import dev.ikm.tinkar.service.service.ChangesetJobService;
import dev.ikm.tinkar.service.service.ReasonerRunManager;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the admin gRPC endpoints stream, over the service against the IKE starter set: imports
 * and exports of real change sets, and classifications of the starter set.
 *
 * <p>Imports, exports and classifications run on the job queue's thread, so the events arrive
 * after the call returns. The tests that need one in progress hold it part way through.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminGrpcControllerTest {

    // A ceiling, not a delay: a wait ends as soon as the job does. Generous, since a busy CI agent
    // running a test JVM per core can take well over 10 s to import or classify the starter set.
    private static final long WAIT_SECONDS = 60;

    /** gRPC file chunks are 1 MiB. */
    private static final int CHUNK_BYTES = 1024 * 1024;

    private StarterSetStore store;
    private HeldTinkarService service;

    private AdminJobQueue jobs;
    private ReasonerRunManager reasonerRuns;
    private AdminGrpcController controller;

    @TempDir
    Path exportDir;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(AdminGrpcControllerTest.class);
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
        controller = new AdminGrpcController(service, reasonerRuns, jobs,
                new ChangesetJobService(service, jobs, exportDir.toString(), 3_600_000L));
    }

    // ── importChangeset ──────────────────────────────────────────────────────

    @Test
    void importChangeset_uploadInChunks_importsTheFileAndStreamsTheJobToItsResult() throws Exception {
        byte[] zip = Files.readAllBytes(StarterSetStore.PB_STARTER_DATA.toPath());
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();

        StreamObserver<ImportChangesetChunk> upload = controller.importChangeset(events);
        upload.onNext(ImportChangesetChunk.newBuilder()
                .setStart(ImportChangesetStart.newBuilder().setFileName("starter-set.zip")).build());
        int half = zip.length / 2;
        upload.onNext(ImportChangesetChunk.newBuilder().setData(ByteString.copyFrom(zip, 0, half)).build());
        upload.onNext(ImportChangesetChunk.newBuilder().setData(ByteString.copyFrom(zip, half, zip.length - half)).build());
        upload.onCompleted();

        assertThat(events.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(events.completed()).as("completed: %s", events.error()).isTrue();
        HeldTinkarService.Imported imported = service.imports().getLast();
        assertThat(imported.content()).as("the file imported is the one uploaded").isEqualTo(zip);
        assertThat(imported.multiPass()).isTrue();
        List<JobEvent> sent = events.messages();
        assertThat(sent.getFirst().getJob().getLabel()).isEqualTo("Import starter-set.zip");
        JobResult result = sent.getLast().getResult();
        assertThat(result.getSuccess()).as(result.getErrorMessage()).isTrue();
        assertThat(result.getEntityCounts().getConceptsCount()).isPositive();
        assertThat(result.getEntityCounts().getSemanticsCount()).isPositive();
    }

    @Test
    void importChangeset_dataBeforeStart_isRejected() {
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();

        controller.importChangeset(events)
                .onNext(ImportChangesetChunk.newBuilder().setData(ByteString.copyFromUtf8("x")).build());

        assertThat(Status.fromThrowable(events.error()).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(jobs.list()).isEmpty();
    }

    @Test
    void importChangeset_nothingSent_isRejected() {
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();

        controller.importChangeset(events).onCompleted();

        assertThat(Status.fromThrowable(events.error()).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(jobs.list()).isEmpty();
    }

    // ── exportEntities ───────────────────────────────────────────────────────

    @Test
    void exportEntities_sendsTheFileInChunks_thenTheResult() throws Exception {
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();

        controller.exportEntities(ExportEntitiesRequest.newBuilder().setExportType(ExportType.FULL).build(), events);

        assertThat(events.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(events.completed()).as("completed: %s", events.error()).isTrue();
        List<JobEvent> sent = events.messages();
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        long chunks = 0;
        for (JobEvent event : sent) {
            if (event.hasFileChunk()) {
                event.getFileChunk().writeTo(file);
                chunks++;
            }
        }
        JobResult result = sent.getLast().getResult();
        assertThat(result.getSuccess()).as(result.getErrorMessage()).isTrue();
        assertThat(result.getFileName()).startsWith("tinkar-export-FULL-");
        assertThat(result.getEntityCounts().getConceptsCount()).isPositive();
        assertThat(file.size()).isPositive().isEqualTo(result.getFileSizeBytes());
        assertThat(chunks).isEqualTo((file.size() + CHUNK_BYTES - 1) / CHUNK_BYTES);
        assertThat(file.toByteArray()).as("a ZIP").startsWith((byte) 'P', (byte) 'K');
    }

    @Test
    void exportEntities_temporalWithoutARange_isRejected() {
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();

        controller.exportEntities(ExportEntitiesRequest.newBuilder()
                .setExportType(ExportType.TEMPORAL).setFromEpochMillis(10).setToEpochMillis(5).build(), events);

        assertThat(Status.fromThrowable(events.error()).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(jobs.list()).isEmpty();
    }

    @Test
    void exportEntities_temporal_exportsTheRangeAsked() throws Exception {
        JobResult result = export(ExportEntitiesRequest.newBuilder().setExportType(ExportType.TEMPORAL)
                .setFromEpochMillis(0).setToEpochMillis(System.currentTimeMillis()).build());

        assertThat(result.getSuccess()).as(result.getErrorMessage()).isTrue();
        assertThat(result.getFileName()).startsWith("tinkar-export-TEMPORAL-");
    }

    @Test
    void exportEntities_membership_exportsTheTagsAsked_ignoringEmptyOnes() throws Exception {
        JobResult result = export(ExportEntitiesRequest.newBuilder().setExportType(ExportType.MEMBERSHIP)
                .addMembershipTags(dev.ikm.tinkar.schema.PublicId.newBuilder()
                        .addUuids(StarterSetStore.uuidOf(KernelPattern.DESCRIPTION_PATTERN)))
                .addMembershipTags(dev.ikm.tinkar.schema.PublicId.getDefaultInstance())
                .build());

        assertThat(result.getSuccess()).as(result.getErrorMessage()).isTrue();
        assertThat(result.getFileName()).startsWith("tinkar-export-MEMBERSHIP-");
    }

    @Test
    void exportEntities_overACall_sendsTheFile_andACancelBeforeTheEnd_leavesTheJobRunning() throws Exception {
        RecordingServerCall<JobEvent> call = new RecordingServerCall<>();
        controller.exportEntities(ExportEntitiesRequest.newBuilder().setExportType(ExportType.FULL).build(), call);
        assertThat(call.recorded().awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(call.recorded().messages()).anyMatch(JobEvent::hasFileChunk);
        assertThat(call.recorded().messages().getLast().getResult().getSuccess()).isTrue();

        HeldTinkarService.Hold hold = service.holdNextExport();
        RecordingServerCall<JobEvent> leaving = new RecordingServerCall<>();
        controller.exportEntities(ExportEntitiesRequest.newBuilder().setExportType(ExportType.FULL).build(), leaving);
        assertThat(hold.awaitReached()).isTrue();
        leaving.clientCancels();
        hold.release();

        RecordingStreamObserver<JobEvent> watching = new RecordingStreamObserver<>();
        controller.watchJob(WatchJobRequest.newBuilder().setJobId(jobs.list().getLast().id()).build(), watching);
        assertThat(watching.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(watching.messages().getLast().getResult().getSuccess()).as("the job ran to its end").isTrue();
        assertThat(leaving.recorded().completed()).as("nothing more was sent to the call that left").isFalse();
    }

    // ── cancelJob and watchJob ───────────────────────────────────────────────

    @Test
    void cancelJob_refusesAnImport_andUnknownJobs() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextImport();
        StreamObserver<ImportChangesetChunk> upload = controller.importChangeset(new RecordingStreamObserver<>());
        upload.onNext(ImportChangesetChunk.newBuilder().setStart(ImportChangesetStart.newBuilder()).build());
        upload.onNext(ImportChangesetChunk.newBuilder()
                .setData(ByteString.copyFrom(Files.readAllBytes(StarterSetStore.PB_STARTER_DATA.toPath()))).build());
        upload.onCompleted();
        assertThat(hold.awaitReached()).isTrue();
        try {
            RecordingStreamObserver<CancelJobResponse> refused = new RecordingStreamObserver<>();
            controller.cancelJob(CancelJobRequest.newBuilder().setJobId(jobs.list().getFirst().id()).build(), refused);
            assertThat(Status.fromThrowable(refused.error()).getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        } finally {
            hold.release();
        }

        RecordingStreamObserver<CancelJobResponse> unknown = new RecordingStreamObserver<>();
        controller.cancelJob(CancelJobRequest.newBuilder().setJobId("no-such-job").build(), unknown);
        assertThat(Status.fromThrowable(unknown.error()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void cancelJob_stopsARunningExport_andRefusesAFinishedOne() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextExport();
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();
        controller.exportEntities(ExportEntitiesRequest.newBuilder().setExportType(ExportType.FULL).build(), events);
        assertThat(hold.awaitReached()).isTrue();
        String jobId = jobs.list().getLast().id();

        RecordingStreamObserver<CancelJobResponse> cancelled = new RecordingStreamObserver<>();
        controller.cancelJob(CancelJobRequest.newBuilder().setJobId(jobId).build(), cancelled);
        hold.release();

        assertThat(cancelled.completed()).as("cancelled: %s", cancelled.error()).isTrue();
        assertThat(events.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(events.messages().getLast().getResult().getSuccess()).isFalse();

        RecordingStreamObserver<CancelJobResponse> again = new RecordingStreamObserver<>();
        controller.cancelJob(CancelJobRequest.newBuilder().setJobId(jobId).build(), again);
        assertThat(Status.fromThrowable(again.error()).getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(Status.fromThrowable(again.error()).getDescription()).contains("already finished");
    }

    @Test
    void watchJob_replaysAFinishedImport() throws Exception {
        RecordingStreamObserver<JobEvent> first = new RecordingStreamObserver<>();
        StreamObserver<ImportChangesetChunk> upload = controller.importChangeset(first);
        upload.onNext(ImportChangesetChunk.newBuilder().setStart(ImportChangesetStart.newBuilder()).build());
        upload.onNext(ImportChangesetChunk.newBuilder()
                .setData(ByteString.copyFrom(Files.readAllBytes(StarterSetStore.PB_STARTER_DATA.toPath()))).build());
        upload.onCompleted();
        assertThat(first.awaitEnd(WAIT_SECONDS)).isTrue();

        RecordingStreamObserver<JobEvent> later = new RecordingStreamObserver<>();
        controller.watchJob(WatchJobRequest.newBuilder().setJobId(jobs.list().getFirst().id()).build(), later);

        assertThat(later.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(later.messages().getLast().getResult())
                .isEqualTo(first.messages().getLast().getResult());
    }

    @Test
    void watchJob_anUnknownJob_isNotFound() {
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();

        controller.watchJob(WatchJobRequest.newBuilder().setJobId("no-such-job").build(), events);

        assertThat(Status.fromThrowable(events.error()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
    }

    // ── runReasoner ──────────────────────────────────────────────────────────

    @Test
    void runReasoner_streamsTheRun_eachPhase_thenTheResult() throws Exception {
        RecordingStreamObserver<RunReasonerEvent> events = new RecordingStreamObserver<>();

        controller.runReasoner(RunReasonerRequest.getDefaultInstance(), events);

        assertThat(events.awaitEnd(WAIT_SECONDS)).isTrue();
        List<RunReasonerEvent> sent = events.messages();
        assertThat(sent).hasSize(6);
        assertThat(sent.getFirst().getRun().getStarted()).isTrue();
        List<RunReasonerEvent> phases = sent.subList(1, 5);
        assertThat(phases).allMatch(RunReasonerEvent::hasPhase);
        assertThat(phases).extracting(event -> event.getPhase().getStep()).containsExactly(1, 2, 3, 4);
        assertThat(phases).extracting(event -> event.getPhase().getTotalSteps()).containsOnly(4);
        assertThat(phases.get(2).getPhase().getMessage()).isEqualTo("Building necessary normal form");
        RunReasonerResult result = sent.getLast().getResult();
        assertThat(result.getSuccess()).as(result.getErrorMessage()).isTrue();
        assertThat(result.getCounts().getClassifiedConceptCount()).isPositive();
        assertThat(result.getCommitTime()).isPositive();
    }

    @Test
    void runReasoner_aFailure_isAResultNotAStreamError() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingStreamObserver<RunReasonerEvent> events = new RecordingStreamObserver<>();
        controller.runReasoner(RunReasonerRequest.getDefaultInstance(), events);
        assertThat(hold.awaitReached()).isTrue();

        hold.releaseFailing(new IllegalStateException("reasoner timed out"));

        assertThat(events.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(events.error()).isNull();
        RunReasonerResult result = events.messages().getLast().getResult();
        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getErrorMessage()).isEqualTo("reasoner timed out");
    }

    @Test
    void runReasoner_theClientLeaving_doesNotStopTheRun() throws Exception {
        // Komet closing, or its call being cancelled, only stops it watching. The run is the
        // server's, and carries on to the end.
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingServerCall<RunReasonerEvent> call = new RecordingServerCall<>();
        controller.runReasoner(RunReasonerRequest.getDefaultInstance(), call);
        assertThat(hold.awaitReached()).isTrue();

        call.clientCancels();
        hold.release();

        assertThat(awaitTheRun().state()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
        assertThat(call.recorded().completed()).as("nothing more reaches the departed client").isFalse();
    }

    @Test
    void cancelReasoner_whileRunning_endsTheRunWithACancelledResult() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingStreamObserver<RunReasonerEvent> watching = new RecordingStreamObserver<>();
        controller.runReasoner(RunReasonerRequest.getDefaultInstance(), watching);
        assertThat(hold.awaitReached()).isTrue();

        RecordingStreamObserver<CancelReasonerResponse> cancelling = new RecordingStreamObserver<>();
        controller.cancelReasoner(CancelReasonerRequest.getDefaultInstance(), cancelling);

        assertThat(cancelling.single()).isEqualTo(CancelReasonerResponse.getDefaultInstance());
        assertThat(watching.awaitEnd(WAIT_SECONDS)).isTrue();
        RunReasonerResult result = watching.messages().getLast().getResult();
        assertThat(result.getCancelled()).isTrue();
        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getErrorMessage()).isEmpty();
    }

    @Test
    void cancelReasoner_whenNothingIsRunning_failsWithFailedPrecondition() {
        RecordingStreamObserver<CancelReasonerResponse> cancelling = new RecordingStreamObserver<>();

        controller.cancelReasoner(CancelReasonerRequest.getDefaultInstance(), cancelling);

        assertThat(Status.fromThrowable(cancelling.error()).getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(cancelling.messages()).isEmpty();
    }

    @Test
    void watchReasoner_beforeAnyRun_failsWithNotFound() {
        RecordingStreamObserver<RunReasonerEvent> watching = new RecordingStreamObserver<>();

        controller.watchReasoner(WatchReasonerRequest.getDefaultInstance(), watching);

        assertThat(Status.fromThrowable(watching.error()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void watchReasoner_whileRunning_joinsTheRunAndReplaysWhatItMissed() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        controller.runReasoner(RunReasonerRequest.getDefaultInstance(), new RecordingStreamObserver<>());
        assertThat(hold.awaitReached()).isTrue();

        RecordingStreamObserver<RunReasonerEvent> rejoined = new RecordingStreamObserver<>();
        controller.watchReasoner(WatchReasonerRequest.getDefaultInstance(), rejoined);
        hold.release();

        assertThat(rejoined.awaitEnd(WAIT_SECONDS)).isTrue();
        List<RunReasonerEvent> sent = rejoined.messages();
        assertThat(sent.getFirst().getRun().getStarted()).isFalse();
        assertThat(sent.subList(1, 5)).extracting(event -> event.getPhase().getStep()).containsExactly(1, 2, 3, 4);
        assertThat(sent.getLast().getResult().getSuccess()).isTrue();
    }

    /** Waits for the current run to end, whether or not anything is watching it. */
    /** Exports, and the result the call ends with. */
    private JobResult export(ExportEntitiesRequest request) throws InterruptedException {
        RecordingStreamObserver<JobEvent> events = new RecordingStreamObserver<>();
        controller.exportEntities(request, events);
        assertThat(events.awaitEnd(WAIT_SECONDS)).isTrue();
        assertThat(events.completed()).as("completed: %s", events.error()).isTrue();
        return events.messages().getLast().getResult();
    }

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
