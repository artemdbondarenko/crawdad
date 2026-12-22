package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.speech.Frames.Frame;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Type;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException.Kind;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The recognizer as a child process that talks through its standard input and output ({@code SPEECH-11}). It is
 * started when a recording is expected, kept for the next ones and stopped when it had nothing to do for a while.
 * After a failure or the time limit it is killed, and the next recording starts a new one ({@code SPEECH-13}).
 *
 * <p>One thread starts the process, writes to it and reads from it, so recordings go one by one. It has no time limits
 * of its own: a timer kills the process, which ends any reading or writing.
 */
final class RecognizerProcess implements Recognizer {

    /** Starts the process; the error output of the process must not be a pipe, since nobody reads it. */
    @FunctionalInterface
    interface Launcher {
        Process start() throws IOException;
    }

    /**
     * How long the process may take.
     *
     * @param extra to load, and to recognize a recording on top of its own length
     * @param idle how long it stays without work
     */
    record Limits(Duration extra, Duration idle) {

        static final Limits DEFAULT = new Limits(Duration.ofSeconds(30), Duration.ofMinutes(5));
    }

    private static final int BYTES_PER_SECOND = 16_000 * 2;

    /** A recording; {@code sent} is true while the process has it, and is guarded by {@link #output}. */
    private static final class Recording {

        private final long number;
        private final CompletableFuture<String> text = new CompletableFuture<>();
        private final Duration length;
        /** Null once it is not needed any more (SPEECH-9). */
        private volatile byte[] sound;
        private boolean sent;

        Recording(long number, byte[] sound) {
            this.number = number;
            this.sound = sound;
            this.length = Duration.ofMillis(sound.length * 1000L / BYTES_PER_SECOND);
        }
    }

    private final Launcher launcher;
    private final Limits limits;
    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("speech-recognizer").factory());
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("speech-recognizer-timer").factory());

    /** Held while a frame is written: a recording and its cancelling come from different threads. */
    private final Object output = new Object();

    /** Guarded by {@code this}, as are the two below; the process is changed by the worker only. */
    private Process process;
    private boolean closed;
    private long lastNumber = Frames.NO_RECORDING;

    // Of the worker only.
    private InputStream answers;
    private long uses;

    RecognizerProcess(Launcher launcher, Limits limits) {
        this.launcher = Objects.requireNonNull(launcher, "launcher");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    @Override
    public void prepare() {
        try {
            worker.execute(() -> {
                try {
                    within(limits.extra(), this::ensureStarted);
                } catch (RecognizerException e) {
                    // The recording that follows meets the same and reports it.
                }
                stopWhenIdle();
            });
        } catch (RejectedExecutionException e) {
            // Closed.
        }
    }

    @Override
    public CompletableFuture<String> recognize(byte[] sound) {
        Recording recording;
        synchronized (this) {
            recording = new Recording(++lastNumber, sound);
        }
        recording.text.whenComplete((text, failure) -> {
            recording.sound = null;
            if (recording.text.isCancelled()) {
                // Writing may wait for the process, and whoever cancels must not.
                Thread.ofVirtual().start(() -> tellCancelled(recording));
            }
        });
        try {
            worker.execute(() -> recognize(recording));
        } catch (RejectedExecutionException e) {
            recording.text.completeExceptionally(new RecognizerException(Kind.ENDED));
        }
        return recording.text;
    }

    private void recognize(Recording recording) {
        if (recording.text.isDone()) {
            return;
        }
        try {
            within(limits.extra().plus(recording.length), () -> {
                ensureStarted();
                exchange(recording);
            });
        } catch (RecognizerException e) {
            recording.text.completeExceptionally(e);
        }
        stopWhenIdle();
    }

    /** Work with the process, which ends with an exception when the process does. */
    @FunctionalInterface
    private interface Work {
        void run() throws IOException, RecognizerException;
    }

    /** Runs the work; kills the process when it takes longer than the limit or fails. */
    private void within(Duration limit, Work work) throws RecognizerException {
        AtomicBoolean over = new AtomicBoolean();
        AtomicBoolean late = new AtomicBoolean();
        Future<?> alarm = schedule(limit, () -> {
            synchronized (this) {
                // An alarm that comes just after the work must not kill the process of the next recording.
                if (!over.get()) {
                    late.set(true);
                    kill();
                }
            }
        });
        try {
            work.run();
        } catch (IOException | RecognizerException | RuntimeException e) {
            kill();
            if (late.get()) {
                throw new RecognizerException(Kind.TIME_LIMIT);
            }
            // The cause is left out: it may quote what the process sent.
            throw e instanceof RecognizerException known ? known : new RecognizerException(Kind.ENDED);
        } finally {
            synchronized (this) {
                over.set(true);
            }
            alarm.cancel(false);
        }
    }

    private void ensureStarted() throws RecognizerException {
        synchronized (this) {
            if (process != null && process.isAlive()) {
                return;
            }
            if (closed) {
                throw new RecognizerException(Kind.ENDED);
            }
            try {
                process = launcher.start();
            } catch (IOException e) {
                throw new RecognizerException(Kind.NOT_STARTED);
            }
            answers = new BufferedInputStream(process.getInputStream());
        }
        try {
            Frame version = Frames.read(answers);
            if (version.type() != Type.VERSION || !version.text().equals(String.valueOf(Frames.VERSION))) {
                throw new RecognizerException(Kind.NOT_STARTED);
            }
            Frame state = Frames.read(answers);
            if (state.type() == Type.DAMAGED) {
                throw RecognizerException.damaged(state.text());
            }
            if (state.type() != Type.READY) {
                throw new RecognizerException(Kind.NOT_STARTED);
            }
        } catch (IOException e) {
            throw new RecognizerException(Kind.NOT_STARTED);
        }
    }

    private void exchange(Recording recording) throws IOException {
        if (!send(recording)) {
            return;
        }
        try {
            Frame answer = Frames.read(answers);
            while (answer.number() != recording.number) {
                answer = Frames.read(answers);
            }
            switch (answer.type()) {
                // Does nothing when the recording was cancelled meanwhile.
                case TEXT -> recording.text.complete(answer.text());
                case CANCELLED -> recording.text.cancel(false);
                default -> throw new IOException("Not an answer: " + answer);
            }
        } finally {
            synchronized (output) {
                recording.sent = false;
            }
        }
    }

    /** Gives the recording to the process, unless it was cancelled. */
    private boolean send(Recording recording) throws IOException {
        synchronized (output) {
            byte[] sound = recording.sound;
            if (sound == null) {
                return false;
            }
            recording.sent = true;
            recording.sound = null;
            Frames.write(current().getOutputStream(), new Frame(Type.RECOGNIZE, recording.number, sound));
            return true;
        }
    }

    private void tellCancelled(Recording recording) {
        synchronized (output) {
            if (!recording.sent) {
                return;
            }
            try {
                Frames.write(current().getOutputStream(), new Frame(Type.CANCEL, recording.number, new byte[0]));
            } catch (IOException e) {
                // The process ended; the worker sees that itself.
            }
        }
    }

    private synchronized Process current() throws IOException {
        if (process == null) {
            throw new IOException("There is no process");
        }
        return process;
    }

    /** Stops the process later, unless it is used again before that. */
    private void stopWhenIdle() {
        long use = ++uses;
        schedule(limits.idle(), () -> {
            try {
                worker.execute(() -> {
                    if (uses == use) {
                        kill();
                    }
                });
            } catch (RejectedExecutionException e) {
                // Closed, and the process is gone.
            }
        });
    }

    private Future<?> schedule(Duration delay, Runnable task) {
        try {
            return timer.schedule(task, delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // Closed: the process is gone, and there is nothing to limit.
            return CompletableFuture.completedFuture(null);
        }
    }

    private synchronized void kill() {
        if (process != null) {
            process.destroyForcibly();
            process = null;
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
            kill();
        }
        // What still waits runs into the closed state and fails.
        worker.shutdown();
        timer.shutdownNow();
    }
}
