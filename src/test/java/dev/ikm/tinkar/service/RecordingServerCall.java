package dev.ikm.tinkar.service;

import io.grpc.stub.ServerCallStreamObserver;

/**
 * A gRPC server call that records what the endpoint sent, as {@link RecordingStreamObserver}
 * does, and lets a test play the client going away: {@link #clientCancels()} runs the cancel
 * handler the endpoint registered, as gRPC does when the client cancels or disconnects.
 *
 * @param <T> the message type
 */
public class RecordingServerCall<T> extends ServerCallStreamObserver<T> {

    private final RecordingStreamObserver<T> recorded = new RecordingStreamObserver<>();
    private volatile Runnable onCancel;
    private volatile boolean cancelled;

    /** What the endpoint sent. */
    public RecordingStreamObserver<T> recorded() {
        return recorded;
    }

    /** The client cancels the call, or its connection drops. */
    public void clientCancels() {
        cancelled = true;
        if (onCancel == null) {
            throw new AssertionError("The endpoint registered no cancel handler");
        }
        onCancel.run();
    }

    @Override
    public void onNext(T value) {
        recorded.onNext(value);
    }

    @Override
    public void onError(Throwable t) {
        recorded.onError(t);
    }

    @Override
    public void onCompleted() {
        recorded.onCompleted();
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setOnCancelHandler(Runnable onCancelHandler) {
        this.onCancel = onCancelHandler;
    }

    @Override
    public void setCompression(String compression) {
    }

    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public void setOnReadyHandler(Runnable onReadyHandler) {
    }

    @Override
    public void disableAutoInboundFlowControl() {
    }

    @Override
    public void request(int count) {
    }

    @Override
    public void setMessageCompression(boolean enable) {
    }
}
