package dev.ikm.tinkar.service;

import dev.ikm.tinkar.common.service.EntityCountSummary;
import dev.ikm.tinkar.common.service.TrackingCallable;
import dev.ikm.tinkar.common.service.TrackingListener;
import dev.ikm.tinkar.reasoner.service.ClassifierResults;
import dev.ikm.tinkar.service.dto.ExportRequest;
import dev.ikm.tinkar.service.service.ReasonerPhaseListener;
import dev.ikm.tinkar.service.service.TinkarPrimitive;
import dev.ikm.tinkar.service.service.impl.TinkarServiceImpl;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * The service, unchanged, except that a test can hold its next import, export or classification
 * part way through, or make it fail, to see what the job queue and the endpoints do meanwhile.
 *
 * <p>Nothing is held unless a test asks: until then every call is the real one. A hold applies to
 * the next call only.
 */
public class HeldTinkarService extends TinkarServiceImpl {

    // A ceiling, not a delay: a wait ends as soon as the job does. Generous, since a busy CI agent
    // running a test JVM per core can take well over 10 s to import or classify the starter set.
    private static final long WAIT_SECONDS = 60;

    /**
     * Where a held call stops until the test lets it go. It also stops if the call is cancelled,
     * and then carries on into the real call, which notices the cancel as it would have anyway.
     */
    public static final class Hold {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private volatile RuntimeException failure;

        /** Waits for the call to reach the hold; true if it did in time. */
        public boolean awaitReached() throws InterruptedException {
            return reached.await(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        /** Lets the call carry on into the real one. */
        public void release() {
            released.countDown();
        }

        /** Lets the call go, failing with {@code failure} instead of carrying on. */
        public void releaseFailing(RuntimeException failure) {
            this.failure = failure;
            released.countDown();
        }

        private void pass(BooleanSupplier cancelled) throws InterruptedException {
            reached.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS * 2);
            while (!released.await(10, TimeUnit.MILLISECONDS)) {
                if (cancelled.getAsBoolean() || System.nanoTime() > deadline) {
                    return;
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    private final AtomicReference<Hold> importHold = new AtomicReference<>();
    private final AtomicReference<Hold> exportHold = new AtomicReference<>();
    private final AtomicReference<Hold> classificationHold = new AtomicReference<>();

    /** Each import's file, as it was when the import started, and whether it was multi-pass. */
    public record Imported(byte[] content, boolean multiPass, File file) {
    }

    private final List<Imported> imports = new CopyOnWriteArrayList<>();
    private final AtomicInteger classifications = new AtomicInteger();

    public HeldTinkarService(TinkarPrimitive primitive) {
        super(primitive);
    }

    /** Holds the next import before it reads its file. */
    public Hold holdNextImport() {
        return hold(importHold);
    }

    /** Holds the next export once it has begun writing its file. */
    public Hold holdNextExport() {
        return hold(exportHold);
    }

    /** Holds the next classification once it has reported its first phase. */
    public Hold holdNextClassification() {
        return hold(classificationHold);
    }

    /** Every import started, in order. */
    public List<Imported> imports() {
        return List.copyOf(imports);
    }

    /** How many classifications have started. */
    public int classifications() {
        return classifications.get();
    }

    private static Hold hold(AtomicReference<Hold> slot) {
        Hold hold = new Hold();
        slot.set(hold);
        return hold;
    }

    @Override
    public EntityCountSummary importChangeset(File importFile, boolean useMultiPass,
                                              TrackingListener<EntityCountSummary> progress) throws Exception {
        imports.add(new Imported(Files.readAllBytes(importFile.toPath()), useMultiPass, importFile));
        Hold hold = importHold.getAndSet(null);
        if (hold != null) {
            hold.pass(() -> false);
        }
        return super.importChangeset(importFile, useMultiPass, progress);
    }

    @Override
    public EntityCountSummary exportEntities(File targetFile, ExportRequest request,
                                             TrackingListener<EntityCountSummary> progress,
                                             BooleanSupplier cancelled) throws Exception {
        Hold hold = exportHold.getAndSet(null);
        if (hold != null) {
            Files.writeString(targetFile.toPath(), "the part of the export written so far");
            hold.pass(cancelled);
        }
        return super.exportEntities(targetFile, request, progress, cancelled);
    }

    @Override
    public ClassifierResults runReasoner(ReasonerPhaseListener listener, TrackingCallable<?> tracker)
            throws Exception {
        classifications.incrementAndGet();
        Hold hold = classificationHold.getAndSet(null);
        if (hold == null) {
            return super.runReasoner(listener, tracker);
        }
        return super.runReasoner((step, totalSteps, message) -> {
            listener.onPhaseComplete(step, totalSteps, message);
            if (step == 1) {
                try {
                    hold.pass(tracker::isCancelled);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
        }, tracker);
    }
}
