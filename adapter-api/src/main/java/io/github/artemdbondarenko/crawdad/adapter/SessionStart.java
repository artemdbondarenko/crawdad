package io.github.artemdbondarenko.crawdad.adapter;

import java.util.Objects;
import java.util.Optional;

/**
 * A session the adapter has just started: its id, and the external id the adapter can resume or fork it or change the
 * agent's record of it by later ({@code ADAPTER-23}). An adapter that can do none of these gives no external id. The
 * external id is the adapter's own and stays out of logs and of anything a client sees ({@code ADAPTER-29}), so
 * {@link #toString()} leaves it out.
 */
public record SessionStart(String id, Optional<String> externalId) {

    public SessionStart {
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("A session needs an id");
        }
        Objects.requireNonNull(externalId, "externalId");
        if (externalId.isPresent() && externalId.get().isEmpty()) {
            throw new IllegalArgumentException("An external id cannot be empty");
        }
    }

    /** A session of an adapter that can neither resume or fork sessions nor change the records of its agent. */
    public static SessionStart withoutExternalId(String id) {
        return new SessionStart(id, Optional.empty());
    }

    /** A session that can be resumed later by {@code externalId}. */
    public static SessionStart resumable(String id, String externalId) {
        return new SessionStart(id, Optional.of(Objects.requireNonNull(externalId, "externalId")));
    }

    @Override
    public String toString() {
        return "SessionStart[id=" + id + ", externalId=" + (externalId.isPresent() ? "<hidden>" : "none") + "]";
    }
}
