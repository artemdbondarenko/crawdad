package io.github.artemdbondarenko.crawdad.service.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import java.time.Instant;
import java.util.Objects;

/**
 * One chat as the registry keeps it ({@code SES-1}). {@code externalId} is the adapter's id of the session,
 * {@code null} when the adapter gave none; it never leaves the registry ({@code SES-5}). {@code mode} is {@code null}
 * when nobody chose one, also in a registry written before there were modes: the chat is in the safe mode.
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
        @JsonInclude(JsonInclude.Include.NON_NULL) ChosenMode mode) {

    public SessionEntry {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(adapter, "adapter");
        Objects.requireNonNull(workdir, "workdir");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(lastTurnAt, "lastTurnAt");
        Objects.requireNonNull(state, "state");
    }

    public SessionEntry withState(SessionState changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, changed, mode);
    }

    /** With the time of the last turn moved on to {@code at}, never back ({@code SES-7}). */
    SessionEntry withTurnAt(Instant at) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt,
                at.isAfter(lastTurnAt) ? at : lastTurnAt, state, mode);
    }

    SessionEntry withExternalId(String changed) {
        return new SessionEntry(sessionId, adapter, workdir, changed, title, createdAt, lastTurnAt, state, mode);
    }

    SessionEntry withMode(ChosenMode changed) {
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, state, changed);
    }

    /** Keeps the title, which is the owner's text, out of logs and error messages ({@code SES-26}). */
    @Override
    public String toString() {
        return "SessionEntry[sessionId=" + sessionId + ", adapter=" + adapter + ", state=" + state + "]";
    }
}
