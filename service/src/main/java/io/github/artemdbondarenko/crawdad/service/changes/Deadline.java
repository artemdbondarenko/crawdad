package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When a count or the reading of a file has to be over, everything it waits for included ({@code CHG-9}); it can be
 * ended before that. Thread-safe.
 */
final class Deadline {

    /** The time is over. */
    static final class TooSlowException extends IOException {

        private static final long serialVersionUID = 1L;

        private TooSlowException() {
            super("The time of the count is over");
        }
    }

    private final long end;
    private final Set<Process> running = ConcurrentHashMap.newKeySet();
    private volatile boolean ended;

    private Deadline(long end) {
        this.end = end;
    }

    static Deadline in(Duration time) {
        return new Deadline(System.nanoTime() + time.toNanos());
    }

    long nanosLeft() {
        return ended ? 0 : end - System.nanoTime();
    }

    void check() throws TooSlowException {
        if (nanosLeft() <= 0) {
            throw new TooSlowException();
        }
    }

    /** From now on the time is over, also for the programs that run. */
    void endNow() {
        ended = true;
        running.forEach(Process::destroyForcibly);
    }

    /** {@code process} has to end with the time. */
    void started(Process process) {
        running.add(process);
        if (ended) {
            process.destroyForcibly();
        }
    }

    void over(Process process) {
        running.remove(process);
    }
}
