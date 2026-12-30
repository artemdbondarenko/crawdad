package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.time.Duration;

/** When a count has to be over, everything it waits for included ({@code CHG-9}). */
record Deadline(long end) {

    /** The time is over. */
    static final class TooSlowException extends IOException {

        private static final long serialVersionUID = 1L;

        private TooSlowException() {
            super("The time of the count is over");
        }
    }

    static Deadline in(Duration time) {
        return new Deadline(System.nanoTime() + time.toNanos());
    }

    long nanosLeft() {
        return end - System.nanoTime();
    }

    void check() throws TooSlowException {
        if (nanosLeft() <= 0) {
            throw new TooSlowException();
        }
    }
}
