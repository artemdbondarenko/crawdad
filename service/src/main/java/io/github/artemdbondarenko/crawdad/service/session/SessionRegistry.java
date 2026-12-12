package io.github.artemdbondarenko.crawdad.service.session;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The chats of the service, read from their store at start ({@code SES-10}). A chat that was {@code answering} or
 * {@code waiting} when the service stopped becomes {@code interrupted}, and the change is saved at once; no session
 * is resumed. All methods hold the registry's monitor.
 */
public final class SessionRegistry {

    private final SessionStore store;
    private List<SessionEntry> entries;

    private SessionRegistry(SessionStore store, List<SessionEntry> entries) {
        this.store = store;
        this.entries = entries;
    }

    /**
     * Reads the registry from {@code store}. A missing registry is an empty one and nothing is written.
     *
     * @throws UnusableSessionRegistryException when the registry cannot be used ({@code START-9})
     */
    public static SessionRegistry open(SessionStore store) throws IOException {
        Objects.requireNonNull(store, "store");
        List<SessionEntry> loaded = store.load();
        SessionRegistry registry = new SessionRegistry(store, loaded);
        List<SessionEntry> marked = new ArrayList<>(loaded.size());
        boolean changed = false;
        for (SessionEntry entry : loaded) {
            boolean cut = entry.state() == SessionState.ANSWERING || entry.state() == SessionState.WAITING;
            marked.add(cut ? entry.withState(SessionState.INTERRUPTED) : entry);
            changed |= cut;
        }
        if (changed) {
            registry.save(marked);
        }
        return registry;
    }

    /** Every chat of the registry, of every adapter and folder, in the order of creation. */
    public synchronized List<SessionEntry> snapshot() {
        return entries;
    }

    private synchronized void save(List<SessionEntry> changed) throws IOException {
        store.save(changed);
        entries = List.copyOf(changed);
    }
}
