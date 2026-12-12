package io.github.artemdbondarenko.crawdad.service.session;

import java.time.Instant;
import java.util.Objects;

/**
 * One chat as the registry keeps it ({@code SES-1}). {@code externalId} is the adapter's id of the session,
 * {@code null} when the adapter gave none; it never leaves the registry ({@code SES-5}).
 */
public record SessionEntry(
        String sessionId,
        String adapter,
        String workdir,
        String externalId,
        String title,
        Instant createdAt,
        Instant lastTurnAt,
        SessionState state) {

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
        return new SessionEntry(sessionId, adapter, workdir, externalId, title, createdAt, lastTurnAt, changed);
    }

    /** Keeps the title, which is the owner's text, out of logs and error messages ({@code SES-26}). */
    @Override
    public String toString() {
        return "SessionEntry[sessionId=" + sessionId + ", adapter=" + adapter + ", state=" + state + "]";
    }
}
