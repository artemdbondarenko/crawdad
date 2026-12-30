package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Attached;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Copies files that answers name into their chats, each on a thread of its own: a disk that does not answer holds
 * nothing but that thread ({@code PIC-25}). Pictures an agent has made are kept the same way, without a file to read.
 * Thread-safe.
 */
public final class PictureCopies {

    private static final Logger LOG = System.getLogger(PictureCopies.class.getName());

    /** How long reading one file may take ({@code PIC-18}). */
    static final Duration READ_TIME = Duration.ofSeconds(5);
    /** Files read at the same time, with those that were given up and still hold their thread. */
    static final int MAX_READS = 32;

    /** Reads the file of a path, which starts at the folder unless it is absolute. */
    @FunctionalInterface
    public interface Files {
        AgentPictureFile.Outcome read(String path, Path folder);
    }

    /** Runs a task after a delay, on another thread. */
    @FunctionalInterface
    public interface Timer {
        void after(Duration delay, Runnable task);
    }

    /** What became of a file; exactly one is not null. */
    record Copied(Picture picture, PictureProblem problem) {

        static Copied not(PictureProblem problem) {
            return new Copied(null, problem);
        }
    }

    private enum State { READING, KEPT, OVER }

    /** The copying of one file. Its outcome is told once, on another thread, unless it was given up before. */
    static final class Attempt {

        private final AtomicReference<State> state = new AtomicReference<>(State.READING);
        private final Consumer<Copied> then;

        private Attempt(Consumer<Copied> then) {
            this.then = then;
        }

        /** The keeping of a picture the agent has made; its outcome is that of {@link PictureCopies#keep}. */
        static Attempt ofMade() {
            return new Attempt(copied -> {});
        }

        /** Nothing is told any more, except of a picture that is on its way into the chat already. */
        boolean giveUp() {
            return state.compareAndSet(State.READING, State.OVER);
        }

        /** From now on the picture counts as kept. */
        private boolean keep() {
            return state.compareAndSet(State.READING, State.KEPT);
        }

        private void end(Copied copied) {
            if (state.get() == State.KEPT || giveUp()) {
                then.accept(copied);
            }
        }
    }

    private final Files files;
    private final PictureStore pictures;
    private final Timer timer;
    private final Semaphore reads = new Semaphore(MAX_READS);

    public PictureCopies(Files files, PictureStore pictures) {
        this(files, pictures, (delay, task) -> CompletableFuture.delayedExecutor(delay.toMillis(),
                TimeUnit.MILLISECONDS, late -> Thread.ofVirtual().name("crawdad-chat").start(late)).execute(task));
    }

    public PictureCopies(Files files, PictureStore pictures, Timer timer) {
        this.files = files;
        this.pictures = pictures;
        this.timer = timer;
    }

    Timer timer() {
        return timer;
    }

    /** Copies the file of {@code path} into the chat; it is {@code missing} when it is not read in time. */
    Attempt copy(String sessionId, String path, Path folder, Consumer<Copied> then) {
        Attempt attempt = new Attempt(then);
        boolean free = reads.tryAcquire();
        // Not a virtual thread: a disk that does not answer would hold the carrier of all the others.
        Thread.ofPlatform().daemon().name("crawdad-picture").start(() -> {
            Copied copied = Copied.not(PictureProblem.MISSING);
            try {
                if (free) {
                    copied = copied(sessionId, files.read(path, folder), attempt);
                }
            } finally {
                if (free) {
                    reads.release();
                }
                attempt.end(copied);
            }
        });
        timer.after(READ_TIME, () -> {
            if (attempt.giveUp()) {
                then.accept(Copied.not(PictureProblem.MISSING));
            }
        });
        return attempt;
    }

    /** Keeps a picture the agent has made in the chat; it is {@code missing} without a content ({@code PIC-26}). */
    Copied keep(String sessionId, byte[] content, Attempt attempt) {
        return copied(sessionId, content == null ? AgentPictureFile.Problem.MISSING : AgentPictureFile.check(content),
                attempt);
    }

    private Copied copied(String sessionId, AgentPictureFile.Outcome outcome, Attempt attempt) {
        return switch (outcome) {
            case AgentPictureFile.Problem problem -> Copied.not(switch (problem) {
                case MISSING -> PictureProblem.MISSING;
                case UNSUPPORTED -> PictureProblem.UNSUPPORTED;
                case TOO_LARGE -> PictureProblem.TOO_LARGE;
            });
            case AgentPictureFile.Content content -> kept(sessionId, content, attempt);
        };
    }

    private Copied kept(String sessionId, AgentPictureFile.Content content, Attempt attempt) {
        try {
            Optional<Attached> kept = pictures.keepOfAgent(sessionId, content.header(), content.bytes(), attempt::keep);
            // Without one the attempt was given up, and nobody hears of it.
            return kept.map(picture -> new Copied(new Picture(picture.id(), picture.header().type(),
                    picture.header().width(), picture.header().height()), null))
                    .orElse(Copied.not(PictureProblem.MISSING));
        } catch (PictureStore.RefusedException e) {
            return Copied.not(PictureProblem.NO_SPACE);
        } catch (IOException e) {
            failed("kept in", sessionId, e);
            return Copied.not(PictureProblem.NO_SPACE);
        }
    }

    /** Deletes a picture that came into the chat too late for its answer. */
    void drop(String sessionId, Picture picture) {
        try {
            pictures.detachOfAgent(sessionId, picture.id());
        } catch (IOException e) {
            failed("deleted from", sessionId, e);
        }
    }

    private static void failed(String what, String sessionId, IOException e) {
        // Not its message, which holds the path of the picture (LOG-10).
        LOG.log(Level.WARNING, "A picture of an answer cannot be {0} chat {1}: {2}", what, LogText.safe(sessionId),
                PictureStore.kind(e));
    }
}
