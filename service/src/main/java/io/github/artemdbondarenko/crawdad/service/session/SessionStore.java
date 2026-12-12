package io.github.artemdbondarenko.crawdad.service.session;

import java.io.IOException;
import java.util.List;

/** Where the registry of chats lives: read whole and replaced whole ({@code SES-1}, {@code FILE-5}). */
public interface SessionStore {

    /**
     * Every entry, in the order they were saved; none when the registry does not exist yet.
     *
     * @throws UnusableSessionRegistryException when the registry exists but cannot be used ({@code START-9})
     */
    List<SessionEntry> load() throws IOException;

    /** Replaces the registry with {@code entries}, so that a reader finds either the old or the new one whole. */
    void save(List<SessionEntry> entries) throws IOException;
}
