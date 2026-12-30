package io.github.artemdbondarenko.crawdad.service.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import java.time.Instant;
import java.util.Objects;

/**
 * One chat as the registry keeps it ({@code SES-1}). {@code externalId} is the adapter's id of the session,
 * {@code null} when the adapter gave none; it never leaves the registry ({@code SES-5}). {@code mode} is {@code null}
 * when nobody chose one, also in a registry written before there were modes: the chat is in the safe mode.
 * {@code title} is made of the first text; {@code ownerTitle} is the name the owner gave instead, {@code null} when
 * there is none. {@code pinned} and {@code archived} are {@code null} in a chat that is not, as in a registry written
 * before chats could be. {@code mainSessionId} is the main chat of a subchat, {@code null} in any other chat, and
 * {@code withoutFork} is {@code true} when the agent of the subchat does not know that chat, else {@code null}.
 */
public record SessionEntry(
        String sessionId,
        String adapter,
        String workdir,
        String externalId,
        String title,
        Instant createdAt,
        Instant lastTurnAt,
        SessionState state,
        @JsonInclude(JsonInclude.Include.NON_NULL) ChosenMode mode,
        @JsonInclude(JsonInclude.Include.NON_NULL) String ownerTitle,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean pinned,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean archived,
        @JsonInclude(JsonInclude.Include.NON_NULL) String mainSessionId,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean withoutFork) {

    public SessionEntry {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(adapter, "adapter");
        Objects.requireNonNull(workdir, "workdir");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(lastTurnAt, "lastTurnAt");
        Objects.requireNonNull(state, "state");
        pinned = Boolean.TRUE.equals(pinned) ? true : null;
        archived = Boolean.TRUE.equals(archived) ? true : null;
        withoutFork = mainSessionId != null && Boolean.TRUE.equals(withoutFork) ? true : null;
    }

    /** A chat the owner has not renamed, pinned or archived, and not a subchat. */
    public SessionEntry(String sessionId, String adapter, String workdir, String externalId, String title,
            Instant createdAt, Instant lastTurnAt, SessionState state, ChosenMode mode) {
        this(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, mode, null, null,
                null, null, null);
    }

    /** The title the clients show ({@code SES-6}, {@code SES-37}). */
    String shownTitle() {
        return ownerTitle != null ? ownerTitle : title;
    }

    boolean isPinned() {
        return pinned != null;
    }

    boolean isArchived() {
        return archived != null;
    }

    boolean isSubchat() {
        return mainSessionId != null;
    }

    public SessionEntry withState(SessionState changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, changed, mode,
                ownerTitle, pinned, archived, mainSessionId, withoutFork);
    }

    /** With the time of the last turn moved on to {@code at}, never back ({@code SES-7}). */
    SessionEntry withTurnAt(Instant at) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt,
                at.isAfter(lastTurnAt) ? at : lastTurnAt, state, mode, ownerTitle, pinned, archived,
                mainSessionId, withoutFork);
    }

    /**
     * As {@link #withTurnAt}, and always later than before, so that a summary shown before the turn has another time
     * than one shown after ({@code SES-41}).
     */
    SessionEntry withTurnStartedAt(Instant at) {
        Instant next = lastTurnAt.plusMillis(1);
        return withTurnAt(at.isAfter(next) ? at : next);
    }

    SessionEntry withExternalId(String changed) {
        return new SessionEntry(sessionId, adapter, workdir, changed, title, createdAt, lastTurnAt, state, mode,
                ownerTitle, pinned, archived, mainSessionId, withoutFork);
    }

    SessionEntry withMode(ChosenMode changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, changed,
                ownerTitle, pinned, archived, mainSessionId, withoutFork);
    }

    SessionEntry withOwnerTitle(String changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, mode,
                changed, pinned, archived, mainSessionId, withoutFork);
    }

    SessionEntry withPinned(boolean changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, mode,
                ownerTitle, changed, archived, mainSessionId, withoutFork);
    }

    SessionEntry withArchived(boolean changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, mode,
                ownerTitle, pinned, changed, mainSessionId, withoutFork);
    }

    /** As a subchat of the chat with this id, whose agent knows that chat unless {@code withoutFork}. */
    SessionEntry asSubchatOf(String mainId, boolean withoutFork) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, mode,
                ownerTitle, pinned, archived, mainId, withoutFork);
    }

    /** As a chat without a main chat. */
    SessionEntry withoutMain() {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, mode,
                ownerTitle, pinned, archived, null, null);
    }

    /** Keeps the title, which is the owner's text, out of logs and error messages ({@code SES-26}). */
    @Override
    public String toString() {
        return "SessionEntry[sessionId=" + sessionId + ", adapter=" + adapter + ", state=" + state + "]";
    }
}
