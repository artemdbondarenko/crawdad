package io.github.artemdbondarenko.crawdad.service.session;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/** The timelines of the chats: appended to, read in pages from the end ({@code SES-16}, {@code SES-17}). */
public interface TimelineStore {

    /**
     * Appends {@code entry} to the timeline of the chat, after every entry appended before.
     *
     * @throws TimelineFullException when the entry would take the timeline or all of them past their limit
     *     ({@code SES-25}); nothing is written then
     */
    void append(String sessionId, TimelineEntry entry) throws IOException;

    /**
     * A page of the timeline followed by {@code underWay}, the entries of the answer under way: without
     * {@code before}, the last one; with the {@code before} of a page, the one before it. Its entries, written as
     * JSON, take at most {@code maxBytes} together. A cursor stays good when {@code underWay} is appended later.
     *
     * @throws IllegalArgumentException when {@code before} is not a cursor of this timeline
     */
    TimelinePage page(String sessionId, List<TimelineEntry> underWay, String before, int maxBytes)
            throws IOException;

    /** As the other, with no answer under way. */
    default TimelinePage page(String sessionId, String before, int maxBytes) throws IOException {
        return page(sessionId, List.of(), before, maxBytes);
    }

    /** Entries in their order and the cursor of the page before them, null when there is none ({@code SES-17}). */
    record TimelinePage(List<TimelineEntry> entries, String before) {
        public TimelinePage {
            entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
        }
    }

    /** A timeline, or all of them, would grow past the limit of {@code SES-25}. */
    final class TimelineFullException extends IOException {

        private static final long serialVersionUID = 1L;

        public TimelineFullException(String message) {
            super(message);
        }
    }
}
