package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The chats of the service, read from their store at start ({@code SES-10}). A chat that was {@code answering} or
 * {@code waiting} when the service stopped becomes {@code interrupted}, and the change is saved at once; no session
 * is resumed. All methods hold the registry's monitor.
 */
public final class SessionRegistry {

    private static final Logger LOG = System.getLogger(SessionRegistry.class.getName());

    private final SessionStore store;
    private final List<String> interrupted;
    private List<SessionEntry> entries;

    private SessionRegistry(SessionStore store, List<SessionEntry> entries, List<String> interrupted) {
        this.store = store;
        this.entries = entries;
        this.interrupted = interrupted;
    }

    /**
     * Reads the registry from {@code store}. A missing registry is an empty one and nothing is written.
     *
     * @throws UnusableSessionRegistryException when the registry cannot be used ({@code START-9})
     */
    public static SessionRegistry open(SessionStore store) throws IOException {
        Objects.requireNonNull(store, "store");
        List<SessionEntry> loaded = store.load();
        List<String> interrupted = new ArrayList<>();
        List<SessionEntry> marked = new ArrayList<>(loaded.size());
        for (SessionEntry entry : loaded) {
            boolean cut = entry.state() == SessionState.ANSWERING || entry.state() == SessionState.WAITING;
            marked.add(cut ? entry.withState(SessionState.INTERRUPTED) : entry);
            if (cut) {
                interrupted.add(entry.sessionId());
            }
        }
        SessionRegistry registry = new SessionRegistry(store, loaded, List.copyOf(interrupted));
        if (!interrupted.isEmpty()) {
            registry.save(marked);
        }
        return registry;
    }

    /** The chats whose answer the last stop of the service cut without a word in their timelines. */
    List<String> interrupted() {
        return interrupted;
    }

    /** Every chat of the registry, of every adapter and folder, in the order of creation. */
    public synchronized List<SessionEntry> snapshot() {
        return entries;
    }

    /** Adds a new chat; when it cannot be saved, there is none. */
    synchronized void add(SessionEntry entry) throws IOException {
        List<SessionEntry> changed = new ArrayList<>(entries);
        changed.add(entry);
        save(changed);
    }

    /** Puts {@code entry} in the place of the one of the same chat; when it cannot be saved, the old one stays. */
    synchronized void replace(SessionEntry entry) throws IOException {
        save(with(entry));
    }

    /** As {@link #replace}, but the change holds for this run also when it cannot be saved, which the log tells. */
    synchronized void keep(SessionEntry entry) {
        keepAll(with(entry));
    }

    /** Removes the chat, if it is here; when that cannot be saved, the chat stays. */
    synchronized void remove(String sessionId) throws IOException {
        List<SessionEntry> left = entries.stream().filter(entry -> !entry.sessionId().equals(sessionId)).toList();
        if (left.size() < entries.size()) {
            save(left);
        }
    }

    private List<SessionEntry> with(SessionEntry changed) {
        return entries.stream().map(entry -> entry.sessionId().equals(changed.sessionId()) ? changed : entry).toList();
    }

    private void keepAll(List<SessionEntry> changed) {
        entries = List.copyOf(changed);
        try {
            store.save(changed);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "The registry of chats cannot be saved: " + LogText.cause(e));
        }
    }

    /** What {@link #resetModes} did: how many chats it changed, and those that are in the safe mode now. */
    record Reset(int count, List<String> safe) {}

    /**
     * Sets every mode of a chat of {@code adapter} chosen up to {@code until} that is not one of {@code confined} to
     * {@code safe}, in every folder, and clears such modes of other adapters, whose modes are not known here
     * ({@code SES-35}). The chats in {@code except} are left alone.
     */
    synchronized Reset resetModes(String adapter, Set<String> confined, ChosenMode safe, Instant until,
            Set<String> except) {
        List<SessionEntry> changed = new ArrayList<>(entries.size());
        List<String> safeNow = new ArrayList<>();
        int count = 0;
        for (SessionEntry entry : entries) {
            boolean own = entry.adapter().equals(adapter);
            if (except.contains(entry.sessionId()) || entry.mode() == null || entry.mode().at().isAfter(until)
                    || own && confined.contains(entry.mode().id())) {
                changed.add(entry);
                continue;
            }
            count++;
            changed.add(entry.withMode(own ? safe : null));
            if (own) {
                safeNow.add(entry.sessionId());
            }
        }
        if (count > 0) {
            keepAll(changed);
        }
        return new Reset(count, List.copyOf(safeNow));
    }

    private synchronized void save(List<SessionEntry> changed) throws IOException {
        store.save(changed);
        entries = List.copyOf(changed);
    }
}
