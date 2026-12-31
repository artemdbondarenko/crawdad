package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;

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
     * Reads the registry from {@code store}. A missing registry is an empty one and nothing is written. A link to a main
     * chat that cannot be one is read as no link ({@code SES-46}).
     *
     * @throws UnusableSessionRegistryException when the registry cannot be used ({@code START-9})
     */
    public static SessionRegistry open(SessionStore store) throws IOException {
        Objects.requireNonNull(store, "store");
        List<SessionEntry> loaded = linked(store.load());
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

    /** The entries without the links that lead nowhere, to the chat itself or to a chat that is still a subchat then. */
    private static List<SessionEntry> linked(List<SessionEntry> loaded) {
        List<SessionEntry> found = unlinked(loaded, (entry, main) -> main == null || main == entry);
        return unlinked(found, (entry, main) -> main.isSubchat());
    }

    /** The entries without the links that {@code broken} says so of; it gets the entry and that of its main chat. */
    private static List<SessionEntry> unlinked(List<SessionEntry> entries,
            BiPredicate<SessionEntry, SessionEntry> broken) {
        Map<String, SessionEntry> byId = new HashMap<>();
        entries.forEach(entry -> byId.put(entry.sessionId(), entry));
        return entries.stream().map(entry -> entry.isSubchat() && broken.test(entry, byId.get(entry.mainSessionId()))
                ? entry.withoutMain() : entry).toList();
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
        add(entry, List.of());
    }

    /** Adds a new chat and changes others in the same write; when it cannot be saved, nothing has changed. */
    synchronized void add(SessionEntry entry, List<SessionEntry> changed) throws IOException {
        List<SessionEntry> all = new ArrayList<>(with(changed));
        all.add(entry);
        save(all);
    }

    /** Puts {@code entry} in the place of the one of the same chat; when it cannot be saved, the old one stays. */
    synchronized void replace(SessionEntry entry) throws IOException {
        replaceAll(List.of(entry));
    }

    /** As {@link #replace}, for several chats in one write ({@code SES-52}). */
    synchronized void replaceAll(List<SessionEntry> changed) throws IOException {
        save(with(changed));
    }

    /** As {@link #replace}, but the change holds for this run also when it cannot be saved, which the log tells. */
    synchronized void keep(SessionEntry entry) {
        keepAll(List.of(entry));
    }

    /** As {@link #keep}, for several chats in one write. */
    synchronized void keepAll(List<SessionEntry> changed) {
        holdAll(with(changed));
    }

    /** Removes the chat, if it is here; when that cannot be saved, the chat stays. */
    synchronized void remove(String sessionId) throws IOException {
        List<SessionEntry> left = entries.stream().filter(entry -> !entry.sessionId().equals(sessionId)).toList();
        if (left.size() < entries.size()) {
            save(left);
        }
    }

    private List<SessionEntry> with(List<SessionEntry> changed) {
        Map<String, SessionEntry> byId = new HashMap<>();
        changed.forEach(entry -> byId.put(entry.sessionId(), entry));
        return entries.stream().map(entry -> byId.getOrDefault(entry.sessionId(), entry)).toList();
    }

    private void holdAll(List<SessionEntry> changed) {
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
            holdAll(changed);
        }
        return new Reset(count, List.copyOf(safeNow));
    }

    private synchronized void save(List<SessionEntry> changed) throws IOException {
        store.save(changed);
        entries = List.copyOf(changed);
    }
}
