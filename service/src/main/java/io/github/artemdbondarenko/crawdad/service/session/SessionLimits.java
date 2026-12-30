package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Counts what {@code SES-25} limits besides the sizes of timelines and the changes of a mode, and tells the log when
 * a limit is reached. Thread-safe; it calls no chat, so a chat may call it while holding its own monitor.
 */
final class SessionLimits {

    /** Chats open in one connection. */
    static final int OPEN_CHATS = 16;
    /** Live sessions of the agent. */
    static final int LIVE_SESSIONS = 8;
    /** New chats from one device in a minute. */
    static final int NEW_CHATS = 30;

    private static final Duration MINUTE = Duration.ofMinutes(1);

    private final WarningAggregator warnings;
    /** The chats each connection has open, the one opened or written in least recently first. */
    private final Map<ChatClient, LinkedHashSet<Chat>> open = new HashMap<>();
    /** The chats with a live session, or with one on its way, the one used least recently first. */
    private final LinkedHashSet<Chat> live = new LinkedHashSet<>();
    /** When each device created its chats of the last minute, by the id of the device. */
    private final Map<String, Deque<Instant>> created = new HashMap<>();

    SessionLimits(WarningAggregator warnings) {
        this.warnings = warnings;
    }

    synchronized void connected(ChatClient client) {
        open.put(client, new LinkedHashSet<>());
    }

    synchronized void disconnected(ChatClient client) {
        open.remove(client);
    }

    /** The connection opened the chat; returns the one it has to close for that, if any. */
    Optional<Chat> opened(ChatClient client, Chat chat) {
        Chat oldest;
        synchronized (this) {
            Set<Chat> chats = open.get(client);
            if (chats == null) {
                return Optional.empty();
            }
            chats.remove(chat);
            chats.add(chat);
            if (chats.size() <= OPEN_CHATS) {
                return Optional.empty();
            }
            oldest = chats.iterator().next();
            chats.remove(oldest);
        }
        warnings.warn(client.device().name(), "A limit of chats is reached: " + OPEN_CHATS
                + " chats open in one connection");
        return Optional.of(oldest);
    }

    /** The connection wrote in a chat; nothing happens when it does not have it open. */
    synchronized void wrote(ChatClient client, Chat chat) {
        Set<Chat> chats = open.get(client);
        if (chats != null && chats.remove(chat)) {
            chats.add(chat);
        }
    }

    synchronized void closed(ChatClient client, Chat chat) {
        Set<Chat> chats = open.get(client);
        if (chats != null) {
            chats.remove(chat);
        }
    }

    /** The chat is deleted and takes no place any more. */
    synchronized void forget(Chat chat) {
        open.values().forEach(chats -> chats.remove(chat));
        live.remove(chat);
    }

    /** Takes a place for a live session of the chat, or marks the one it has as used; false when there is none. */
    synchronized boolean takeLive(Chat chat) {
        if (!live.remove(chat) && live.size() >= LIVE_SESSIONS) {
            return false;
        }
        live.add(chat);
        return true;
    }

    synchronized void releaseLive(Chat chat) {
        live.remove(chat);
    }

    /** The chats with a live session, the one used least recently first. */
    synchronized List<Chat> live() {
        return List.copyOf(live);
    }

    void liveReached(String sessionId) {
        warnings.warn(sessionId, "A limit of chats is reached: " + LIVE_SESSIONS + " live sessions");
    }

    /** Whether the device of {@code client} may create another chat now; counts it if so. */
    boolean mayCreate(ChatClient client, Instant now) {
        synchronized (this) {
            Deque<Instant> recent = created.computeIfAbsent(client.device().id(), id -> new ArrayDeque<>());
            Instant minuteAgo = now.minus(MINUTE);
            while (!recent.isEmpty() && !recent.getFirst().isAfter(minuteAgo)) {
                recent.removeFirst();
            }
            if (recent.size() < NEW_CHATS) {
                recent.addLast(now);
                return true;
            }
        }
        warnings.warn(client.device().name(), "A limit of chats is reached: " + NEW_CHATS
                + " new chats from one device in a minute");
        return false;
    }

    /** The timeline of the chat, or all of them together, cannot take an entry. */
    void timelineFull(String sessionId) {
        warnings.warn(sessionId, "A limit of chats is reached: the size of timelines");
    }

    /** A picture of an answer is not shown; the entry holds nothing of the file ({@code LOG-10}). */
    void pictureNotShown(String sessionId, String reason) {
        // Each reason is a warning of its own, so that one does not hide another.
        warnings.warn(sessionId, "A picture of an answer is not shown: " + reason);
    }
}
