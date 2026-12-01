package dev.ikm.tinkar.service;

import io.grpc.stub.StreamObserver;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * What a gRPC endpoint sent its caller: each message, then whether it completed or failed.
 *
 * @param <T> the message type
 */
public class RecordingStreamObserver<T> implements StreamObserver<T> {

    private final List<T> messages = new CopyOnWriteArrayList<>();
    private final CountDownLatch ended = new CountDownLatch(1);
    private volatile boolean completed;
    private volatile Throwable error;

    @Override
    public void onNext(T message) {
        messages.add(message);
    }

    @Override
    public void onError(Throwable throwable) {
        error = throwable;
        ended.countDown();
    }

    @Override
    public void onCompleted() {
        completed = true;
        ended.countDown();
    }

    /** Every message sent, in order. */
    public List<T> messages() {
        return List.copyOf(messages);
    }

    /** The one message a unary call sends, once it has completed. */
    public T single() {
        if (!completed) {
            throw new AssertionError("The call did not complete" + (error == null ? "" : ": " + error));
        }
        if (messages.size() != 1) {
            throw new AssertionError("Expected one message, but the call sent " + messages.size());
        }
        return messages.getFirst();
    }

    public boolean completed() {
        return completed;
    }

    /** The error the call ended with, or null. */
    public Throwable error() {
        return error;
    }

    /** Waits for the call to complete or fail; true if it ended in time. */
    public boolean awaitEnd(long seconds) throws InterruptedException {
        return ended.await(seconds, TimeUnit.SECONDS);
    }
}
