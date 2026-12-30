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

    /** Whether the timeline has a message of the owner; reads it only up to the first one. */
    boolean hasMessage(String sessionId) throws IOException;

    /**
     * Starts the draft of the answer under way in the chat, in the place of one that is there. It keeps what has come
     * of the answer should the service be killed ({@code SES-10}); the pages do not show it.
     */
    Draft draft(String sessionId) throws IOException;

    /** The chats with a draft that an earlier run left. */
    List<String> leftDrafts() throws IOException;

    /**
     * The parts of a left draft in the order they were kept: each entry as often as it changed, and the text of the
     * answer in {@code agent} entries that follow one another. What cannot be read is left out, with a warning.
     */
    List<TimelineEntry> readDraft(String sessionId) throws IOException;

    /** Deletes the draft of the chat, if there is one. */
    void deleteDraft(String sessionId) throws IOException;

    /**
     * Deletes the timeline and the draft of the chat, each if there is one, and frees their place within the limits of
     * {@code SES-25}. No answer may be under way in the chat. After a failure it can be asked for again.
     */
    void delete(String sessionId) throws IOException;

    /** The draft of one answer. Not thread-safe. */
    interface Draft {

        /**
         * Keeps an entry, or a later state of one; an {@code agent} entry comes before any text.
         *
         * @throws TimelineFullException when the answer would not fit the limits of {@code SES-25}; nothing is
         *     written then
         */
        void keep(TimelineEntry entry) throws IOException;

        /** Keeps the next part of the text; after a loss of power the last second of it may be missing. */
        void keep(String text) throws IOException;

        /** Closes the draft and deletes it: the answer is in the timeline. */
        void delete() throws IOException;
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
