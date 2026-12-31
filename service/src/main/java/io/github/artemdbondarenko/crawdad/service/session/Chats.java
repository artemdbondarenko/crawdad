package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.DeleteOutcome;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.SessionForkException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionListPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionSummary;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ShownChat;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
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
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

    /** Why a chat is not created: for the client, and for the log. */
    record Refusal(ErrorCode code, String text, String why) {

        static Refusal noMainChat(String id) {
            return new Refusal(ErrorCode.UNKNOWN_CHAT, "Unknown session: " + id, "there is no main chat any more");
        }
    }

    private static final Pattern CURSOR = Pattern.compile("[1-9][0-9]{0,8}");
    private static final String LONGEST_CURSOR = "999999999";

    private final AgentAdapter adapter;
    private final boolean canStop;
    private final boolean canFork;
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
    /**
     * Held while a subchat is added, while a chat goes into the archive or out of it, and while one begins to be
     * deleted, so that a group stays whole. It comes before the monitors of the chats, of which only its holder may
     * have several, and of {@link #chats}. No agent is waited for under it.
     */
    private final Object groups = new Object();
    /** Free modes are being reset: no subchat is added in one ({@code SES-50}). */
    private volatile boolean resetting;
    private volatile boolean stopped;
    private volatile Runnable workEnded = () -> {};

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
        this.canFork = adapter.canForkSessions();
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
                chats.add(entry.sessionId(), new Chat(this, entry, false, hasMessage(entry.sessionId())));
            }
        }
    }

    /** Whether an earlier run took a text in the chat; its answer has ended by now, in whatever way. */
    private boolean hasMessage(String id) {
        try {
            return canFork && timelines.hasMessage(id);
        } catch (IOException | IllegalArgumentException e) {
            LOG.log(Level.WARNING, "The timeline of chat " + LogText.safe(id) + " cannot be read: " + LogText.cause(e));
            return false;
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

    /** {@code told} is run after every tool call and every answer that ended; it must not wait, nor call a chat. */
    public void whenWorkEnds(Runnable told) {
        workEnded = told;
    }

    void workEnded() {
        workEnded.run();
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

    /** Whether the agent can fork a session ({@code ADAPTER-58}). */
    boolean canFork() {
        return canFork;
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
        with(client, sessionId, chat -> move(client, chat, archived));
    }

    /**
     * Deletes the chat and its subchats, with the agent's records of them, unless a turn has started in any since the
     * owner was shown {@code state} and {@code turnAt} and those of {@code subchats}, or these are not all of them
     * ({@code SES-41}, {@code SES-53}). A deletion under way is joined. The connection need not have the chat open.
     */
    public void delete(ChatClient client, String sessionId, String state, String turnAt, List<ShownChat> subchats) {
        with(client, sessionId, chat -> {
            synchronized (groups) {
                List<Chat> group = chat.mainId() == null ? goingWith(chat) : List.of(chat);
                together(group, () -> {
                    if (chat.joinsDeletion(client)) {
                        return;
                    }
                    List<Chat> others = group.stream().filter(one -> one != chat && !one.isDeleted()).toList();
                    if (chat.turnStartedSince(state, turnAt) || !areThese(others, subchats)) {
                        client.send(new ProtocolMessage.Error(sessionId, ErrorCode.CHAT_CHANGED,
                                "A turn has started or the subchats have changed; look at them and delete it again"));
                        return;
                    }
                    deleteInTurn(others, chat, chat.beginDeletion(client));
                });
            }
        });
    }

    /**
     * Goes on with the deletion of a main chat with the subchats that are left, unless a turn has started in one since
     * {@code turns} were its last ones: the subchats were free for a moment.
     */
    private void deleteAgain(Chat chat, Deletion main, Map<Chat, Instant> turns) {
        synchronized (groups) {
            List<Chat> group = goingWith(chat);
            together(group, () -> {
                List<Chat> others = group.stream().filter(one -> one != chat && !one.isDeleted()).toList();
                if (others.stream().allMatch(one -> one.turnStartedAt().equals(turns.get(one)))) {
                    deleteInTurn(others, chat, main);
                } else {
                    chat.staysAsMain(main, Deletion.CHANGED, () -> {});
                }
            });
        }
    }

    /** Whether the owner was shown exactly these chats and no turn has started in any since. */
    private static boolean areThese(List<Chat> subchats, List<ShownChat> shown) {
        Map<String, ShownChat> byId = new HashMap<>();
        shown.forEach(one -> byId.put(one.sessionId(), one));
        return shown.size() == subchats.size() && subchats.stream().allMatch(chat -> {
            ShownChat seen = byId.get(chat.id());
            return seen != null && !chat.turnStartedSince(seen.state(), seen.lastTurnAt());
        });
    }

    /**
     * Deletes the subchats one after another, then the main chat. The first failure ends it, also that of a deletion
     * the group has only joined and whose turn has not come. Only for the holder of the monitors of all these chats.
     */
    private void deleteInTurn(List<Chat> subchats, Chat chat, Deletion main) {
        // What is under way comes first, so that the group hears soon how it ends.
        Map<Chat, Deletion> parts = new LinkedHashMap<>();
        subchats.stream().sorted(Comparator.comparing(one -> !one.isDeleting()))
                .forEach(one -> parts.put(one, one.beginDeletionWith(main)));
        Map<Chat, Instant> turns = new HashMap<>();
        subchats.forEach(one -> turns.put(one, one.turnStartedAt()));
        AtomicBoolean ended = new AtomicBoolean();
        Consumer<Deletion.Failure> endAt = failure -> {
            if (failure != null && ended.compareAndSet(false, true)) {
                parts.forEach((part, deletion) -> part.staysWithGroup(deletion, failure));
                chat.staysAsMain(main, failure, () -> deleteAgain(chat, main, turns));
            }
        };
        parts.values().stream().filter(Deletion::hasStarted).forEach(part -> part.start().thenAccept(endAt));
        startNext(new ArrayDeque<>(parts.values()), main, ended, endAt);
    }

    private static void startNext(Deque<Deletion> left, Deletion main, AtomicBoolean ended,
            Consumer<Deletion.Failure> endAt) {
        if (ended.get()) {
            return;
        }
        if (left.isEmpty()) {
            main.start();
            return;
        }
        left.poll().start().thenAccept(failure -> {
            endAt.accept(failure);
            startNext(left, main, ended, endAt);
        });
    }

    /** The files of the chat are deleted: from now on it does not exist ({@code SES-44}). */
    void deleted(Chat chat, boolean agentRecordLeft) {
        synchronized (chats) {
            chats.remove(chat.id());
        }
        limits.forget(chat);
        tellAll(new ProtocolMessage.SessionDeleted(chat.id(), agentRecordLeft));
    }

    private Chat find(String sessionId) {
        synchronized (chats) {
            return chats.get(sessionId);
        }
    }

    private void with(ChatClient client, String sessionId, Consumer<Chat> action) {
        Chat chat = find(sessionId);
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
        if (client.gone() || stopped || refuseUntrusted(client, draftId)) {
            return;
        }
        String modeId = newChats.id();
        if (!shownMode.equals(modeId)) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.NEW_CHAT_MODE_CHANGED,
                    "The mode of new chats has changed; check it and send the text again"));
            return;
        }
        Optional<Held> held = place(client, draftId, pictureIds, at);
        if (held.isEmpty()) {
            return;
        }
        SessionEntry entry = newEntry(client, text, modeId, at);
        Chat chat = new Chat(this, entry, true, false);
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

    private boolean refuseUntrusted(ChatClient client, String draftId) {
        if (folder.trusted()) {
            return false;
        }
        client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.FOLDER_UNTRUSTED, UNTRUSTED));
        return true;
    }

    /** Counts a new chat of the device and holds the pictures of its first message; empty, after an error, if not. */
    private Optional<Held> place(ChatClient client, String draftId, List<String> pictureIds, Instant at) {
        if (!limits.mayCreate(client, at)) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.TOO_MANY_NEW_CHATS,
                    "Too many new chats; try again in a minute"));
            return Optional.empty();
        }
        Optional<Held> held = pictures.hold(client.device().id(), pictureIds);
        if (held.isEmpty()) {
            client.send(new ProtocolMessage.Error(null, draftId, ErrorCode.PICTURE_GONE, PICTURE_GONE));
        }
        return held;
    }

    private SessionEntry newEntry(ChatClient client, String text, String modeId, Instant at) {
        return new SessionEntry(UUID.randomUUID().toString(), newChats.adapter(),
                newChats.workingDirectory().toString(), null, title(text), at, at, SessionState.ANSWERING,
                new ChosenMode(modeId, client.device().id(), at));
    }

    // Groups

    /** Puts the chat and those that go with it into the archive or takes them out, all or none ({@code SES-52}). */
    private void move(ChatClient client, Chat chat, boolean archived) {
        synchronized (groups) {
            List<Chat> group = goingWith(chat);
            together(group, () -> {
                // The error is about the chat that is being deleted, which may be another one of the group.
                if (chat.refusesMove(client, archived)
                        || archived && group.stream().anyMatch(one -> one.keepsGroup(client))) {
                    return;
                }
                Optional<Refusal> refusal = !archived ? Optional.empty() : group.stream()
                        .map(one -> one.refusesArchive(one == chat)).flatMap(Optional::stream).findFirst();
                if (refusal.isPresent()) {
                    client.send(new ProtocolMessage.Error(chat.id(), refusal.get().code(), refusal.get().text()));
                    return;
                }
                List<Chat> moving = group.stream().filter(one -> one.movesTo(archived)).toList();
                if (saveMoved(moving, archived)) {
                    String what = (archived ? "archived on " : "unarchived on ") + client.device().name();
                    moving.forEach(one -> one.moved(archived, what));
                } else {
                    client.send(new ProtocolMessage.Error(chat.id(), ErrorCode.CHAT_NOT_SAVED,
                            "The change of the chat could not be saved"));
                }
            });
        }
    }

    /**
     * Runs {@code turn}, which starts a turn in {@code chat}, with the archived chats that leave the archive by that,
     * itself among them ({@code SES-52}). It holds their monitors, so that they do not change meanwhile. A chat outside
     * the archive cannot get there before its turn has started, and nothing is held for it.
     */
    <T> T startingTurn(Chat chat, Function<List<Chat>, T> turn) {
        if (!chat.isArchived()) {
            return turn.apply(List.of());
        }
        synchronized (groups) {
            // Not when it came out meanwhile: a subchat archived alone since then stays there.
            List<Chat> group = chat.isArchived() ? goingWith(chat) : List.of();
            AtomicReference<T> result = new AtomicReference<>();
            together(group, () -> result.set(turn.apply(
                    group.stream().filter(one -> one.movesTo(false)).toList())));
            return result.get();
        }
    }

    /**
     * The chats that change their place together with {@code chat}: with a main chat its group, with a subchat of an
     * archived main chat that group too. Only for the holder of {@link #groups}.
     */
    private List<Chat> goingWith(Chat chat) {
        Chat main = chat.mainId() == null ? chat : find(chat.mainId());
        if (main == null || main != chat && !main.isArchived()) {
            return List.of(chat);
        }
        return Stream.concat(Stream.of(main), all().stream().filter(one -> main.id().equals(one.mainId()))).toList();
    }

    /** Runs {@code action} with the monitors of all these chats. Only for the holder of {@link #groups}. */
    private static void together(List<Chat> group, Runnable action) {
        if (group.isEmpty()) {
            action.run();
            return;
        }
        synchronized (group.getFirst()) {
            together(group.subList(1, group.size()), action);
        }
    }

    /** Writes the new place of these chats in one go; false when it cannot be saved, and then none has changed. */
    boolean saveMoved(List<Chat> moving, boolean archived) {
        try {
            registry.replaceAll(moving.stream().map(one -> one.entryIn(archived)).toList());
            return true;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "A change of chats cannot be saved: " + LogText.cause(e));
            return false;
        }
    }

    /** The chats have not left the archive after all: the registry says so again, for this run at least. */
    void keepArchived(List<Chat> chats) {
        registry.keepAll(chats.stream().map(one -> one.entryIn(true)).toList());
    }

    // Subchats

    /**
     * Creates a subchat for its first text and answers the text ({@code SES-47}), or answers with an error and creates
     * none. Its session is started on a thread of its own, so that the connection goes on meanwhile.
     */
    public void createSubchat(ChatClient client, UserMessage first) {
        Instant at = clock.instant();
        folder.check();
        if (client.gone() || stopped || refuseUntrusted(client, first.draftId())) {
            return;
        }
        Chat main = find(first.mainSessionId());
        Refusal refusal = main == null ? Refusal.noMainChat(first.mainSessionId()) : main.refusesSubchat();
        if (refusal == null) {
            refusal = refusesMode(first);
        }
        if (refusal != null) {
            refuse(client, first, refusal);
            return;
        }
        place(client, first.draftId(), first.pictures(), at)
                .ifPresent(held -> threads.execute(() -> startSubchat(client, first, main, held, at)));
    }

    private static void refuse(ChatClient client, UserMessage first, Refusal refusal) {
        client.send(new ProtocolMessage.Error(null, first.draftId(), refusal.code(), refusal.text()));
    }

    /** Why a subchat may not start in the mode of its first message now, null when it may ({@code SES-50}). */
    private Refusal refusesMode(UserMessage first) {
        String modeId = first.modeId();
        if (!newChats.available(modeId)) {
            return new Refusal(ErrorCode.MODE_UNAVAILABLE, "The mode is not available: " + modeId,
                    "its mode is not available");
        }
        boolean free = modes().inForce(modeId).free() && !modeId.equals(modes().safe().id());
        if (!free || !resetting && first.modeResetId().equals(newChats.resetId())) {
            return null;
        }
        return new Refusal(ErrorCode.CHAT_MODE_CHANGED,
                "Free modes were reset; check the mode and send the text again", "free modes were reset");
    }

    /** Starts the session of a subchat, as a fork of that of {@code main} if it can be, and then adds the chat. */
    private void startSubchat(ChatClient client, UserMessage first, Chat main, Held held, Instant at) {
        Chat chat = new Chat(this, newEntry(client, first.text(), first.modeId(), at), true, false);
        if (!makeRoomFor(chat)) {
            pictures.release(held);
            refuse(client, first, new Refusal(ErrorCode.TOO_MANY_ANSWERS,
                    "Too many chats have an answer under way; send the text again when one has ended", null));
            return;
        }
        Optional<String> source = Boolean.TRUE.equals(first.withoutFork()) ? Optional.empty() : main.forkable();
        SessionStart start = null;
        Refusal refusal;
        try {
            start = source.isPresent() ? adapter.forkSession(source.get(), first.modeId())
                    : adapter.startSession(first.modeId());
            // The agent may have taken its time, and the first turn does not look at the folder again.
            folder.check();
            refusal = add(client, first, main, chat.startedAsSubchat(main.id(), start, source.isEmpty()), chat);
        } catch (SessionForkException | RuntimeException e) {
            if (source.isEmpty()) {
                // That of a fork may hold the external id (SES-26).
                LOG.log(Level.WARNING, "The agent failed to start a session for a subchat", e);
            }
            refusal = source.isPresent()
                    ? new Refusal(ErrorCode.FORK_UNAVAILABLE, "The agent could not fork the main chat", "no fork")
                    : new Refusal(ErrorCode.AGENT_FAILED, "The agent could not answer", "the agent failed to start");
        }
        if (refusal == null) {
            LOG.log(Level.INFO, "Subchat {0} of chat {1} is created on {2}: mode {3}, that of the main chat {4}, {5}",
                    chat.id(), main.id(), LogText.safe(client.device().name()), first.modeId(), main.modeId(),
                    source.isPresent() ? "with a fork" : "without a fork");
            open(client, chat, () -> chat.begin(client, first.draftId(), new Chat.Sent(first.text(), held),
                    first.modeId(), at));
            return;
        }
        limits.releaseLive(chat);
        pictures.release(held);
        refuse(client, first, refusal);
        String fork = "";
        if (start != null) {
            fork = letGo(start, source.isPresent());
        }
        if (source.isPresent()) {
            main.archiveRecordAgain();
        }
        LOG.log(Level.WARNING, "A subchat of chat {0} could not be created on {1}: {2}{3}", main.id(),
                LogText.safe(client.device().name()), refusal.why(), fork);
    }

    /**
     * Adds a subchat whose session has started, or says why there can be none any more: while the agent was asked, the
     * main chat may have been deleted, a device revoked or the trust taken back ({@code SES-49}).
     */
    private Refusal add(ChatClient client, UserMessage first, Chat main, SessionEntry entry, Chat chat) {
        synchronized (groups) {
            List<Chat> group = main.isArchived() ? goingWith(main) : List.of();
            AtomicReference<Refusal> refusal = new AtomicReference<>();
            together(group, () -> {
                List<Chat> moving = group.stream().filter(one -> one.movesTo(false)).toList();
                refusal.set(add(client, first, main, entry, chat, moving));
                if (refusal.get() == null) {
                    moving.forEach(one -> one.moved(false,
                            "unarchived by a new subchat on " + client.device().name()));
                }
            });
            return refusal.get();
        }
    }

    /** Adds the subchat and takes the chats of {@code moving} out of the archive, in one write ({@code SES-52}). */
    private Refusal add(ChatClient client, UserMessage first, Chat main, SessionEntry entry, Chat chat,
            List<Chat> moving) {
        Refusal refusal = main.refusesSubchat();
        if (refusal != null) {
            return refusal;
        }
        synchronized (chats) {
            // Whoever ends chats marks why before it looks at them all, and so sees this one or is seen here.
            if (stopped) {
                return new Refusal(ErrorCode.CHAT_NOT_CREATED, "The service stops", "the service stops");
            }
            if (client.gone()) {
                return new Refusal(ErrorCode.CHAT_NOT_CREATED, "The connection is gone",
                        "the device was revoked or has left");
            }
            if (!folder.trusted()) {
                return new Refusal(ErrorCode.FOLDER_UNTRUSTED, UNTRUSTED, "the folder is not trusted any more");
            }
            refusal = refusesMode(first);
            if (refusal != null) {
                return refusal;
            }
            try {
                registry.add(entry, moving.stream().map(one -> one.entryIn(false)).toList());
            } catch (IOException e) {
                return new Refusal(ErrorCode.CHAT_NOT_CREATED, "The chat could not be created",
                        "it cannot be saved: " + LogText.cause(e));
            }
            chats.add(chat.id(), chat);
            return null;
        }
    }

    /** Ends the session of a subchat that is not created; a fork is also deleted, and the log hears whether it was. */
    private String letGo(SessionStart start, boolean fork) {
        try {
            adapter.endSession(start.id());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "The agent failed to end a session that is not used");
        }
        if (!fork || start.externalId().isEmpty()) {
            return "";
        }
        DeleteOutcome outcome;
        try {
            outcome = adapter.deleteSession(start.externalId().get());
        } catch (RuntimeException e) {
            outcome = DeleteOutcome.FAILED;
        }
        return outcome == DeleteOutcome.DELETED || outcome == DeleteOutcome.GONE ? "; the record of its fork is deleted"
                : "; the record of its fork is left";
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
     * one, in every folder ({@code SES-35}). Returns how many modes were reset. The id of the last reset is another
     * one afterwards: a connection opened meanwhile knows an id by which it may have seen a chat in its old mode.
     */
    public int deviceRevoked(Predicate<Device> revoked, Instant revokedAt) {
        List<Chat> own;
        synchronized (chats) {
            resetting = true;
            own = chats.values();
        }
        try {
            return deviceRevoked(own, revoked, revokedAt);
        } finally {
            newChats.renewResetId();
            resetting = false;
        }
    }

    private int deviceRevoked(List<Chat> own, Predicate<Device> revoked, Instant revokedAt) {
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
