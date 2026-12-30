package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionListPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionSummary;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Held;
import io.github.artemdbondarenko.crawdad.service.session.NumberedMap.Numbered;
import io.github.artemdbondarenko.crawdad.service.session.SessionRegistry.Reset;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.ChangedBy;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.NoteKind;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The chats of this run — those of the registry that are of its adapter and its working folder ({@code SES-3}) — and
 * the connections that are told of them. A chat of another run is answered as one that does not exist
 * ({@code SES-24}). Thread-safe.
 */
public final class Chats {

    private static final Logger LOG = System.getLogger(Chats.class.getName());

    static final String UNTRUSTED =
            "The owner has not trusted the working folder; the text was not sent to the agent";

    static final String PICTURE_GONE = "A picture of the message is not there";

    /** How many characters of the first text make the title ({@code SES-6}). */
    private static final int TITLE_LENGTH = 40;

    private static final Pattern CURSOR = Pattern.compile("[1-9][0-9]{0,8}");
    private static final String LONGEST_CURSOR = "999999999";

    private final AgentAdapter adapter;
    private final boolean canStop;
    private final SessionRegistry registry;
    private final TimelineStore timelines;
    private final PictureStore pictures;
    private final PictureCopies copies;
    private final NewChatMode newChats;
    private final FolderGate folder;
    private final InstantSource clock;
    private final Executor threads;
    private final SessionLimits limits = new SessionLimits(new WarningAggregator(LOG));
    private final Set<ChatClient> clients = new CopyOnWriteArraySet<>();
    /** In the order of creation; guarded by itself. */
    private final NumberedMap<Chat> chats = new NumberedMap<>();
    private volatile boolean stopped;

    /**
     * Opens the chats of the adapter and the folder of {@code newChats}. A chat cut by the last stop gets its note
     * ({@code SES-10}), and modes set before {@code lastRevocation} are reset, should an earlier run have failed to
     * ({@code SES-35}). {@code threads} runs each task on a thread of its own.
     */
    public Chats(AgentAdapter adapter, SessionRegistry registry, TimelineStore timelines, PictureStore pictures,
            PictureCopies copies, NewChatMode newChats, FolderGate folder, Optional<Instant> lastRevocation,
            InstantSource clock, Executor threads) {
        this.adapter = adapter;
        this.canStop = adapter.canStop();
        this.registry = registry;
        this.timelines = timelines;
        this.pictures = pictures;
        this.copies = copies;
        this.newChats = newChats;
        this.folder = folder;
        this.clock = clock;
        this.threads = threads;
        if (!registry.interrupted().isEmpty()) {
            LOG.log(Level.INFO, "Chats marked interrupted at start: {0}",
                    String.valueOf(registry.interrupted().size()));
        }
        Set<String> recovered = recoverAnswers();
        registry.interrupted().stream().filter(id -> !recovered.contains(id)).forEach(
                id -> append(id, new TimelineEntry.Note(NoteKind.INTERRUPTED, clock.instant())));
        int reset = lastRevocation.map(at -> resetStored(at, Set.of())).orElse(0);
        if (reset > 0) {
            LOG.log(Level.INFO, "Free modes were reset at start: {0} chats", String.valueOf(reset));
        }
        for (SessionEntry entry : registry.snapshot()) {
            if (entry.adapter().equals(newChats.adapter())
                    && entry.workdir().equals(newChats.workingDirectory().toString())) {
                chats.add(entry.sessionId(), new Chat(this, entry, false));
            }
        }
    }

    /** Puts the answers of a service that was killed into their timelines; returns the chats it found them for. */
    private Set<String> recoverAnswers() {
        Set<String> recovered = new HashSet<>();
        try {
            for (String id : timelines.leftDrafts()) {
                recovered.add(id);
                recoverAnswer(id);
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "The answers that were under way cannot be read: " + LogText.cause(e));
        }
        return recovered;
    }

    /**
     * Adds what the draft has and the timeline does not, then the note. A start that was killed in the middle of this,
     * or a service that was killed just as the answer ended, left a part of it there already.
     */
    private void recoverAnswer(String id) {
        try {
            Instant now = clock.instant();
            List<TimelineEntry> kept = timelines.page(id, null, Integer.MAX_VALUE).entries();
            List<TimelineEntry> draft = Answer.interrupted(timelines.readDraft(id), now);
            // A full timeline can skip a large entry and keep the next one. Resume after the last match.
            Map<Object, ArrayDeque<Integer>> positions = new HashMap<>();
            for (int i = 0; i < draft.size(); i++) {
                positions.computeIfAbsent(key(draft.get(i)), ignored -> new ArrayDeque<>()).add(i);
            }
            int next = 0;
            TimelineEntry.Agent saved = null;
            for (TimelineEntry entry : kept) {
                var matches = positions.get(key(entry));
                if (matches != null) {
                    while (!matches.isEmpty() && matches.getFirst() < next) {
                        matches.removeFirst();
                    }
                }
                if (matches != null && !matches.isEmpty()) {
                    next = matches.removeFirst() + 1;
                } else if (entry instanceof TimelineEntry.Agent agent && next < draft.size()
                        && draft.getLast() instanceof TimelineEntry.Agent last
                        && agent.messageId().equals(last.messageId()) && agent.text().startsWith(last.text())) {
                    // The draft may lack the final deltas of an answer that reached disk in full.
                    next = draft.size();
                } else {
                    continue;
                }
                if (entry instanceof TimelineEntry.Agent agent) {
                    saved = agent;
                }
            }
            boolean ended = saved != null && saved.end() != TimelineEntry.End.INTERRUPTED;
            for (int i = next; i < draft.size(); i++) {
                TimelineEntry entry = draft.get(i);
                if (ended && entry instanceof TimelineEntry.Agent agent) {
                    entry = new TimelineEntry.Agent(agent.messageId(), agent.text(), saved.end(), saved.at(),
                            agent.pictures());
                }
                appendIfFits(id, entry);
            }
            boolean noted = next == draft.size() && !kept.isEmpty() && kept.getLast() instanceof TimelineEntry.Note note
                    && note.note() == NoteKind.INTERRUPTED;
            if (!ended && !noted) {
                appendIfFits(id, new TimelineEntry.Note(NoteKind.INTERRUPTED, now));
            }
            timelines.deleteDraft(id);
        } catch (IOException e) {
            // The draft stays for the next start.
            LOG.log(Level.WARNING, "The answer that was under way in chat " + LogText.safe(id)
                    + " cannot be put into its timeline: " + LogText.cause(e));
        }
    }

    private void appendIfFits(String id, TimelineEntry entry) throws IOException {
        try {
            timelines.append(id, entry);
        } catch (TimelineStore.TimelineFullException e) {
            limits.timelineFull(id);
        }
    }

    /** What tells an entry from the others of its chat, whatever became of it. */
    private static Object key(TimelineEntry entry) {
        return switch (entry) {
            case TimelineEntry.Agent answer -> List.of("agent", answer.messageId(), answer.text());
            case TimelineEntry.Tool call -> List.of("tool", call.messageId(), call.toolId());
            case TimelineEntry.Approval request -> List.of("approval", request.requestId());
            default -> entry;
        };
    }

    AgentAdapter adapter() {
        return adapter;
    }

    PictureStore pictures() {
        return pictures;
    }

    PictureCopies copies() {
        return copies;
    }

    /** The folder the agent works in. */
    Path workingDirectory() {
        return newChats.workingDirectory();
    }

    /** Whether the agent can stop an answer ({@code MSG-18}). */
    public boolean canStop() {
        return canStop;
    }

    SessionRegistry registry() {
        return registry;
    }

    TimelineStore timelines() {
        return timelines;
    }

    ModePolicy modes() {
        return newChats.policy();
    }

    FolderGate folder() {
        return folder;
    }

    InstantSource clock() {
        return clock;
    }

    Executor threads() {
        return threads;
    }

    SessionLimits limits() {
        return limits;
    }

    /**
     * Takes a place for a live session of {@code chat}, for which the session used least recently ends if it has to;
     * false when every live session is in use ({@code SES-25}).
     */
    boolean makeRoomFor(Chat chat) {
        while (!limits.takeLive(chat)) {
            if (limits.live().stream().noneMatch(Chat::makeRoom)) {
                limits.liveReached(chat.id());
                return false;
            }
        }
        return true;
    }

    // The connections

    /** From now on {@code client} is told of every change of a chat ({@code SES-20}). */
    public void connected(ChatClient client) {
        limits.connected(client);
        clients.add(client);
    }

    /**
     * The connection has closed. After the last one nothing goes on: requests are declined, answers stopped, live
     * sessions ended ({@code SES-13}).
     */
    public void disconnected(ChatClient client) {
        if (!clients.remove(client)) {
            return;
        }
        limits.disconnected(client);
        boolean last = clients.isEmpty();
        all().forEach(last ? Chat::allLeft : chat -> chat.close(client));
    }

    /** Whether the service stops: the files may belong to the next run. */
    boolean stopped() {
        return stopped;
    }

    boolean nobodyConnected() {
        return clients.isEmpty() || stopped;
    }

    void tellAll(ProtocolMessage message) {
        clients.forEach(client -> client.send(message));
    }

    private List<Chat> all() {
        synchronized (chats) {
            return chats.values();
        }
    }

    // What the clients ask for

    /** Sends a page of the list, oldest chat first ({@code SES-19}). */
    public void list(ChatClient client, String cursor) {
        // The cursor of a page is the number of its first chat, which stays good when a chat is removed.
        List<Numbered<Chat>> left;
        synchronized (chats) {
            left = cursor == null ? chats.from(0)
                    : CURSOR.matcher(cursor).matches() && Integer.parseInt(cursor) <= chats.next()
                            ? chats.from(Integer.parseInt(cursor)) : null;
        }
        if (left == null) {
            client.send(new ProtocolMessage.Error(null, ErrorCode.UNKNOWN_CURSOR, "Unknown cursor"));
            return;
        }
        int empty = TimelineMessages.size(new SessionListPage(List.of(), LONGEST_CURSOR));
        int used = empty;
        List<SessionSummary> page = new ArrayList<>();
        int index = 0;
        for (; index < left.size(); index++) {
            SessionSummary summary = left.get(index).value().summary();
            // One byte more for the comma between two chats.
            int bytes = TimelineMessages.size(new SessionListPage(List.of(summary), LONGEST_CURSOR)) - empty + 1;
            if (used + bytes > TimelineMessages.MAX_FRAME_BYTES) {
                break;
            }
            page.add(summary);
            used += bytes;
        }
        client.send(new SessionListPage(page, index < left.size() ? String.valueOf(left.get(index).number()) : null));
    }

    public void open(ChatClient client, String sessionId) {
        with(client, sessionId, chat -> open(client, chat, () -> chat.open(client)));
    }

    /** Opens the chat with {@code action}, and closes the one that is one too many for it ({@code SES-25}). */
    private void open(ChatClient client, Chat chat, Runnable action) {
        limits.opened(client, chat).ifPresent(oldest -> oldest.close(client));
        action.run();
    }

    public void close(ChatClient client, String sessionId) {
        with(client, sessionId, chat -> {
            limits.closed(client, chat);
            chat.close(client);
        });
    }

    public void history(ChatClient client, String sessionId, String before) {
        with(client, sessionId, chat -> chat.history(client, before));
    }

    /** Whether there is a chat with this id that a client may see ({@code SES-3}). */
    public boolean isShown(String sessionId) {
        synchronized (chats) {
            return chats.get(sessionId) != null;
        }
    }

    /**
     * Takes a text with the pictures of these ids, if any; {@code shownMode} is the mode the client showed
     * ({@code SES-30}).
     */
    public void text(ChatClient client, String sessionId, String text, List<String> pictureIds, String shownMode) {
        with(client, sessionId, chat -> {
            limits.wrote(client, chat);
            chat.text(client, text, pictureIds, shownMode);
        });
    }

    /** {@code shown} says whether the connection was sent the request ({@code SES-11}). */
    public void answer(ChatClient client, String sessionId, String requestId, String optionId, boolean shown) {
        with(client, sessionId, chat -> chat.answer(client, requestId, optionId, shown));
    }

    public void stop(ChatClient client, String sessionId) {
        with(client, sessionId, chat -> chat.stop(client));
    }

    public void setMode(ChatClient client, String sessionId, String modeId) {
        with(client, sessionId, chat -> chat.setMode(client, modeId));
    }

    /** Gives the chat a name; the connection need not have it open ({@code SES-23}). */
    public void rename(ChatClient client, String sessionId, String title) {
        with(client, sessionId, chat -> chat.rename(client, title));
    }

    /** Pins the chat or unpins it; the connection need not have it open ({@code SES-23}). */
    public void pin(ChatClient client, String sessionId, boolean pinned) {
        with(client, sessionId, chat -> chat.pin(client, pinned));
    }

    /** Archives the chat or takes it out; the connection need not have it open ({@code SES-23}). */
    public void archive(ChatClient client, String sessionId, boolean archived) {
        with(client, sessionId, chat -> chat.archive(client, archived));
    }

    /**
     * Deletes the chat, with the agent's record of it, unless a turn has started in it since the owner was shown
     * {@code shownState} and {@code shownTurnAt} ({@code SES-41}); the connection need not have it open.
     */
    public void delete(ChatClient client, String sessionId, String shownState, String shownTurnAt) {
        with(client, sessionId, chat -> chat.delete(client, shownState, shownTurnAt));
    }

    /** The files of the chat are deleted: from now on it does not exist ({@code SES-44}). */
    void deleted(Chat chat, boolean agentRecordLeft) {
        synchronized (chats) {
            chats.remove(chat.id());
        }
        limits.forget(chat);
        tellAll(new ProtocolMessage.SessionDeleted(chat.id(), agentRecordLeft));
    }

    private void with(ChatClient client, String sessionId, Consumer<Chat> action) {
        Chat chat;
        synchronized (chats) {
            chat = chats.get(sessionId);
        }
        if (chat == null) {
            client.send(new ProtocolMessage.Error(sessionId, ErrorCode.UNKNOWN_CHAT,
                    "Unknown session: " + sessionId));
        } else {
            action.accept(chat);
        }
    }

    /**
     * Creates a chat for the first text of a new one, with the pictures of these ids, if any, and answers the text
     * ({@code SES-2}), or answers with an error and creates none. It may wait for the adapter to list files.
     */
    public void create(ChatClient client, String draftId, String text, List<String> pictureIds, String shownMode) {
        Instant at = clock.instant();
        folder.check();
        if (client.gone() || stopped) {
            return;
        }
        if (!folder.trusted()) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.FOLDER_UNTRUSTED, UNTRUSTED));
            return;
        }
        String modeId = newChats.id();
        if (!shownMode.equals(modeId)) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.NEW_CHAT_MODE_CHANGED,
                    "The mode of new chats has changed; check it and send the text again"));
            return;
        }
        if (!limits.mayCreate(client, at)) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.TOO_MANY_NEW_CHATS,
                    "Too many new chats; try again in a minute"));
            return;
        }
        Optional<Held> held = pictures.hold(client.device().id(), pictureIds);
        if (held.isEmpty()) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.PICTURE_GONE, PICTURE_GONE));
            return;
        }
        SessionEntry entry = new SessionEntry(UUID.randomUUID().toString(), newChats.adapter(),
                newChats.workingDirectory().toString(), null, title(text), at, at, SessionState.ANSWERING,
                new ChosenMode(modeId, client.device().id(), at));
        Chat chat = new Chat(this, entry, true);
        synchronized (chats) {
            if (stopped) {
                // Since the check above; shutDown() may not see this chat.
                pictures.release(held.get());
                return;
            }
            try {
                registry.add(entry);
            } catch (IOException e) {
                pictures.release(held.get());
                LOG.log(Level.WARNING, "A new chat cannot be saved: " + LogText.cause(e));
                client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.CHAT_NOT_CREATED,
                        "The chat could not be created"));
                return;
            }
            chats.add(entry.sessionId(), chat);
        }
        if (!modeId.equals(newChats.id())) {
            // Reset by a revocation that did not see this chat yet (SES-35).
            chat.resetMode();
        }
        LOG.log(Level.INFO, "A chat is created: {0}", entry.sessionId());
        open(client, chat, () -> chat.begin(client, draftId, new Chat.Sent(text, held.get()), shownMode, at));
    }

    /** The first characters of the text on one line ({@code SES-6}). */
    static String title(String text) {
        String line = text.replace("\r\n", " ").replaceAll("[\\n\\r\\t\\u000B\\f\\u0085\\u2028\\u2029]", " ");
        return line.codePointCount(0, line.length()) <= TITLE_LENGTH ? line
                : line.substring(0, line.offsetByCodePoints(0, TITLE_LENGTH)) + "…";
    }

    // What happens to the service

    /** The owner does not trust the folder any more: every live session ends, after its answer ({@code TRUST-5}). */
    public void trustLost() {
        all().forEach(Chat::trustLost);
    }

    /**
     * A device was revoked: the answers to its texts stop ({@code SES-14}) and every free mode goes back to the safe
     * one, in every folder ({@code SES-35}). Returns how many modes were reset.
     */
    public int deviceRevoked(Predicate<Device> revoked, Instant revokedAt) {
        List<Chat> own = all();
        own.forEach(chat -> chat.deviceRevoked(revoked));
        int reset = (int) own.stream().filter(Chat::resetMode).count();
        Set<String> done;
        synchronized (chats) {
            done = Set.copyOf(chats.ids());
        }
        return reset + resetStored(revokedAt, done);
    }

    private int resetStored(Instant revokedAt, Set<String> except) {
        String safe = modes().safe().id();
        // The one mode of an adapter that reports none is both free and the safe one.
        Set<String> confined = modes().modes().stream().filter(mode -> !mode.free() || mode.id().equals(safe))
                .map(Mode::id).collect(Collectors.toSet());
        Instant now = clock.instant();
        Reset reset = registry.resetModes(newChats.adapter(), confined, new ChosenMode(safe, null, now), revokedAt,
                except);
        // A cleared mode of another adapter has no entry: the id of its safe mode is not known here.
        reset.safe().forEach(id -> append(id, new TimelineEntry.Mode(safe, ChangedBy.RESET, null, now)));
        return reset.count();
    }

    private void append(String sessionId, TimelineEntry entry) {
        try {
            timelines.append(sessionId, entry);
        } catch (IOException | IllegalArgumentException e) {
            LOG.log(Level.WARNING, "The timeline of chat " + LogText.safe(sessionId) + " cannot be written: "
                    + LogText.cause(e));
        }
    }

    /** The service stops: answers under way are kept as far as they have come, marked interrupted ({@code SES-10}). */
    public void shutDown() {
        stopped = true;
        all().forEach(Chat::interrupt);
    }
}
