package io.github.artemdbondarenko.crawdad.service.speech;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** A recognizer whose answers the test gives. */
final class FakeRecognizer implements Recognizer {

    /** A recording given to the recognizer. */
    record Call(byte[] sound, CompletableFuture<String> text) {}

    final BlockingQueue<Call> calls = new LinkedBlockingQueue<>();
    final AtomicInteger prepared = new AtomicInteger();
    volatile boolean closed;

    /** The next recording; fails when none comes. */
    Call next() throws InterruptedException {
        Call call = calls.poll(10, TimeUnit.SECONDS);
        if (call == null) {
            throw new AssertionError("The recognizer got no recording");
        }
        return call;
    }

    @Override
    public void prepare() {
        prepared.incrementAndGet();
    }

    @Override
    public CompletableFuture<String> recognize(byte[] sound) {
        Call call = new Call(sound, new CompletableFuture<>());
        calls.add(call);
        return call.text();
    }

    @Override
    public void close() {
        closed = true;
    }
}
