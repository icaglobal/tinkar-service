package dev.ikm.tinkar.service.service;

import dev.ikm.tinkar.service.HeldTinkarService;
import dev.ikm.tinkar.service.StarterSetStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How {@link ReasonerRunManager} queues, shares, cancels and replays a classification of the IKE
 * starter set.
 *
 * <p>A classification of the starter set ends before a test could act while it runs, so the tests
 * that need a run in progress hold it once it has reported its first phase.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReasonerRunManagerTest {

    // A ceiling, not a delay: a wait ends as soon as the job does. Generous, since a busy CI agent
    // running a test JVM per core can take well over 10 s to import or classify the starter set.
    private static final long WAIT_SECONDS = 60;

    /** The phases a classification reports, in order. */
    private static final List<String> EVERY_PHASE = List.of("phase 1", "phase 2", "phase 3", "phase 4");

    private StarterSetStore store;
    private HeldTinkarService service;
    private ReasonerRunManager manager;
    private int classificationsBefore;

    @BeforeAll
    void startStore() throws IOException {
        store = StarterSetStore.start(ReasonerRunManagerTest.class);
        service = store.service();
    }

    @AfterAll
    void stopStore() throws IOException {
        store.close();
    }

    @BeforeEach
    void newManager() {
        manager = new ReasonerRunManager(service, new AdminJobQueue(3_600_000L));
        classificationsBefore = service.classifications();
    }

    @AfterEach
    void shutDown() {
        manager.shutdown();
    }

    @Test
    void runOrAttach_startsARunAndReportsItToTheEnd() throws Exception {
        RecordingWatcher watcher = new RecordingWatcher();

        ReasonerRunManager.Attachment attachment = manager.runOrAttach(watcher);
        ReasonerRunManager.Outcome outcome = watcher.awaitOutcome();

        assertThat(attachment.started()).isTrue();
        assertThat(outcome.state()).as(outcome.errorMessage()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
        assertThat(watcher.events).containsExactlyElementsOf(withAttached(true, EVERY_PHASE));
        assertThat(outcome.results().getClassificationConceptSet().size()).isPositive();
    }

    @Test
    void runOrAttach_whileRunning_joinsTheRunAndReplaysWhatItMissed() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingWatcher first = new RecordingWatcher();
        manager.runOrAttach(first);
        assertThat(hold.awaitReached()).isTrue();

        RecordingWatcher second = new RecordingWatcher();
        ReasonerRunManager.Attachment attachment = manager.runOrAttach(second);
        hold.release();

        assertThat(attachment.started()).isFalse();
        assertThat(second.awaitOutcome().state()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
        assertThat(second.events).containsExactlyElementsOf(withAttached(false, EVERY_PHASE));
        assertThat(first.awaitOutcome().state()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
        assertThat(service.classifications() - classificationsBefore).as("classifications run").isEqualTo(1);
    }

    @Test
    void aWatcherThatGoesAway_isDetached_andTheRunCarriesOn() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        AtomicInteger phasesSeen = new AtomicInteger();
        ReasonerRunManager.Watcher gone = new ReasonerRunManager.Watcher() {
            @Override
            public void onPhase(ReasonerRunManager.Phase phase) throws Exception {
                phasesSeen.incrementAndGet();
                throw new java.io.IOException("Broken pipe");
            }

            @Override
            public void onFinished(ReasonerRunManager.Outcome outcome) {
                throw new AssertionError("A detached watcher should not hear the outcome");
            }
        };
        manager.runOrAttach(gone);
        assertThat(hold.awaitReached()).isTrue();
        hold.release();

        RecordingWatcher later = new RecordingWatcher();
        awaitIdle();
        manager.watch(later);

        assertThat(later.awaitOutcome().state()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
        assertThat(phasesSeen).hasValue(1);
    }

    @Test
    void detach_stopsEventsWithoutStoppingTheRun() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingWatcher watcher = new RecordingWatcher();
        ReasonerRunManager.Run run = manager.runOrAttach(watcher).run();
        assertThat(hold.awaitReached()).isTrue();

        manager.detach(run, watcher);
        hold.release();
        awaitIdle();

        assertThat(run.outcome()).map(ReasonerRunManager.Outcome::state)
                .contains(ReasonerRunManager.State.SUCCEEDED);
        assertThat(watcher.events).containsExactly("attached started=true", "phase 1");
        assertThat(watcher.outcome).isNotDone();
    }

    @Test
    void cancel_whenIdle_isRefused() {
        assertThat(manager.cancel()).isFalse();
    }

    @Test
    void cancel_whileRunning_stopsTheRunAndTellsEveryWatcher() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingWatcher watcher = new RecordingWatcher();
        manager.runOrAttach(watcher);
        assertThat(hold.awaitReached()).isTrue();

        assertThat(manager.cancel()).isTrue();

        assertThat(watcher.awaitOutcome().state()).isEqualTo(ReasonerRunManager.State.CANCELLED);
        assertThat(manager.cancel()).isFalse();
    }

    @Test
    void watch_beforeAnyRun_findsNothing() throws Exception {
        assertThat(manager.watch(new RecordingWatcher())).isEmpty();
        assertThat(service.classifications()).isEqualTo(classificationsBefore);
    }

    @Test
    void watch_afterTheRunEnded_replaysItsPhasesAndOutcome() throws Exception {
        manager.runOrAttach(new RecordingWatcher());
        awaitIdle();

        RecordingWatcher later = new RecordingWatcher();
        assertThat(manager.watch(later)).isPresent();

        assertThat(later.awaitOutcome().state()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
        assertThat(later.events).containsExactlyElementsOf(withAttached(false, EVERY_PHASE));
        assertThat(service.classifications() - classificationsBefore).as("classifications run").isEqualTo(1);
    }

    @Test
    void aFailedRun_reportsWhy_andTheNextRequestStartsAFreshRun() throws Exception {
        HeldTinkarService.Hold hold = service.holdNextClassification();
        RecordingWatcher watcher = new RecordingWatcher();
        manager.runOrAttach(watcher);
        assertThat(hold.awaitReached()).isTrue();
        hold.releaseFailing(new IllegalStateException("ELK ran out of memory"));

        ReasonerRunManager.Outcome outcome = watcher.awaitOutcome();
        assertThat(outcome.state()).isEqualTo(ReasonerRunManager.State.FAILED);
        assertThat(outcome.errorMessage()).isEqualTo("ELK ran out of memory");

        RecordingWatcher next = new RecordingWatcher();
        assertThat(manager.runOrAttach(next).started()).isTrue();
        assertThat(next.awaitOutcome().state()).isEqualTo(ReasonerRunManager.State.SUCCEEDED);
    }

    /** Waits for the current run to end, whether or not anything is watching it. */
    private void awaitIdle() throws Exception {
        RecordingWatcher probe = new RecordingWatcher();
        manager.watch(probe);
        probe.awaitOutcome();
    }

    private static List<String> withAttached(boolean started, List<String> phases) {
        List<String> events = new java.util.ArrayList<>();
        events.add("attached started=" + started);
        events.addAll(phases);
        return events;
    }

    private static final class RecordingWatcher implements ReasonerRunManager.Watcher {
        final List<String> events = new CopyOnWriteArrayList<>();
        final CompletableFuture<ReasonerRunManager.Outcome> outcome = new CompletableFuture<>();

        @Override
        public void onAttached(long startedAt, boolean started) {
            events.add("attached started=" + started);
        }

        @Override
        public void onPhase(ReasonerRunManager.Phase phase) {
            events.add("phase " + phase.step());
        }

        @Override
        public void onFinished(ReasonerRunManager.Outcome finished) {
            outcome.complete(finished);
        }

        ReasonerRunManager.Outcome awaitOutcome() throws Exception {
            return outcome.get(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }
}
