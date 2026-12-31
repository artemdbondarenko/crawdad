package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ChangeOutcome;
import io.github.artemdbondarenko.crawdad.adapter.DeleteOutcome;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.PicturesOutcome;
import io.github.artemdbondarenko.crawdad.adapter.SessionBusyException;
import io.github.artemdbondarenko.crawdad.adapter.SessionGoneException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionSummary;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.mode.ChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Attached;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Held;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Copied;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.ChangedBy;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.End;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.NoteKind;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * One chat of this run: who has it open, its live session, its mode and the answer under way. Texts are answered one
 * after another on a thread of the chat ({@code MSG-20}); everything else is done at once, on the calling thread.
 *
 * <p>The state is guarded by {@code this}, also while it goes to the clients, the registry and the timeline, so that
 * all of them see the same order. The agent and the folder are never called while holding it.
 */
final class Chat {

    private static final Logger LOG = System.getLogger(Chat.class.getName());

    /** The outcome of a request closed without an answer of the owner. */
    private static final String CLOSED = "closed";
    /** The outcome of a request the service declined. */
    private static final String DECLINED = "declined";

    /** How long a completed answer waits for its pictures, all together ({@code PIC-18}). */
    private static final Duration PICTURES_TIME = Duration.ofSeconds(5);

    /** Why a live session ended, as the log tells it. */
    private enum Why {
        IDLE("idle"),
        LIMIT("limit"),
        ARCHIVED("archived"),
        DELETED("the chat is deleted"),
        NO_CLIENT("no client"),
        REVOKED("revoked device"),
        UNTRUSTED("folder not trusted"),
        RUNAWAY("its answer had to be stopped"),
        SERVICE_STOPS("the service stops");

        private final String words;

        Why(String words) {
            this.words = words;
        }
    }

    /** What the owner sent in one message: a text, pictures, or both. */
    record Sent(String text, Held pictures) {}

    /** An answer that has begun, and what the agent gets for it. */
    private record Begun(Answer answer, String session, String modeId, String text) {}

    private final Chats chats;
    private final AgentAdapter adapter;
    private final SerialTasks turns;
    /** New names for the agent's record of the chat, which wait for no answer ({@code SES-40}). */
    private final SerialTasks records;
    private final String id;
    /** The id of the main chat, null when this is no subchat; it does not change once others know the chat. */
    private volatile String mainId;
    private final ChatMode mode;
    private final Set<ChatClient> viewers = new LinkedHashSet<>();
    private SessionEntry entry;
    /** The live session, null when there is none. */
    private String live;
    private Answer answer;
    /** The answer was stopped here at once, and the agent has not returned from its turn yet ({@code SES-36}). */
    private boolean lettingGo;
    /** A text is on its way to the agent: the live session stays, whoever closes the chat. */
    private boolean turning;
    /** How many texts were taken and wait for the ones before them. */
    private int inLine;
    /** The first text of a new chat is on its way; the chat counts as answering already. */
    private boolean starting;
    /** No session was raised for the chat yet, so there is nothing for the agent to forget. */
    private boolean fresh;
    /** An answer has ended in the chat, in whatever way ({@code SES-54}). */
    private boolean answered;
    /** The live session does not know the chat, and the timeline does not say so yet ({@code SES-9}). */
    private boolean contextLost;
    private SessionSummary lastTold;
    /** What the summary said of the last turn when the turn under way, or the last one, had started. */
    private Instant turnStartedAt;
    /** Completes when the live session that ended last has ended with the agent too. */
    private CompletableFuture<Void> lastEnd = CompletableFuture.completedFuture(null);
    /** The deletion under way, null when there is none ({@code SES-42}). */
    private Deletion deleting;
    /** The files of the chat are deleted; nothing may write them again. */
    private boolean deleted;

    /** {@code fresh} is for a chat its first text creates now; in another one an answer may have {@code answered}. */
    Chat(Chats chats, SessionEntry entry, boolean fresh, boolean answered) {
        this.chats = chats;
        this.adapter = chats.adapter();
        this.turns = new SerialTasks(chats.threads());
        this.records = new SerialTasks(chats.threads());
        this.id = entry.sessionId();
        this.entry = entry;
        this.mainId = entry.mainSessionId();
        this.mode = new ChatMode(chats.modes(), entry.mode() == null ? null : entry.mode().id(), chats.clock());
        if (entry.mode() != null && !entry.mode().id().equals(mode.id())) {
            LOG.log(Level.INFO, "The mode of chat {0}, {1}, is not available; the safe one is taken",
                    LogText.safe(id), LogText.safe(entry.mode().id()));
        }
        this.fresh = fresh;
        this.starting = fresh;
        this.answered = answered;
        this.turnStartedAt = entry.lastTurnAt();
        this.lastTold = summary();
    }

    String id() {
        return id;
    }

    String mainId() {
        return mainId;
    }

    // Subchats

    /** Why no subchat of this chat may be created now, null when one may ({@code SES-47}). */
    synchronized Chats.Refusal refusesSubchat() {
        if (deleted) {
            return Chats.Refusal.noMainChat(id);
        }
        if (deleting != null) {
            return new Chats.Refusal(ErrorCode.CHAT_DELETING, "The chat is being deleted",
                    "the main chat is being deleted");
        }
        return entry.isSubchat() ? new Chats.Refusal(ErrorCode.INVALID_MESSAGE, "A subchat has no subchats",
                "the main chat is a subchat") : null;
    }

    /** The id of the session a subchat may be started from as a fork now, if one may ({@code SES-54}). */
    synchronized Optional<String> forkable() {
        return canFork() ? Optional.of(entry.externalId()) : Optional.empty();
    }

    private boolean canFork() {
        return answered && chats.canFork() && entry.externalId() != null;
    }

    synchronized String modeId() {
        return mode.id();
    }

    /**
     * Makes this new chat, which nobody has seen yet, a subchat of the chat {@code mainId} with the live session
     * {@code start}; its first text is on its way, so the session stays. Returns the entry to be saved.
     */
    synchronized SessionEntry startedAsSubchat(String mainId, SessionStart start, boolean withoutFork) {
        entry = entry.withExternalId(start.externalId().orElse(null)).asSubchatOf(mainId, withoutFork);
        this.mainId = mainId;
        live = start.id();
        fresh = false;
        turning = true;
        lastTold = summary();
        return entry;
    }

    /** Has the agent archive its record of an archived chat once more: a fork may have taken it out. */
    synchronized void archiveRecordAgain() {
        if (entry.isArchived() && deleting == null && !deleted) {
            tellAgentThePlace();
        }
    }

    // The connections

    /** Opens the chat for {@code client} ({@code SES-21}). */
    synchronized void open(ChatClient client) {
        if (deleted) {
            error(client, ErrorCode.UNKNOWN_CHAT, "Unknown session: " + id);
        } else if (!client.gone()) {
            viewers.add(client);
            client.send(new ProtocolMessage.SessionOpened(id, null, summary()));
        }
    }

    /** Opens the new chat for the connection its first text came from and answers the text ({@code SES-2}). */
    void begin(ChatClient client, String draftId, Sent sent, String shownMode, Instant at) {
        synchronized (this) {
            if (!client.gone()) {
                viewers.add(client);
            }
            client.send(new ProtocolMessage.SessionOpened(id, draftId, summary()));
            chats.tellAll(new ProtocolMessage.SessionChanged(summary()));
        }
        turns.execute(() -> converse(client, sent, shownMode, at, true));
    }

    /** Closes the chat for {@code client}, which hears of it no more ({@code SES-22}). It stops nothing. */
    void close(ChatClient client) {
        synchronized (this) {
            viewers.remove(client);
        }
        endUnused();
    }

    /** Sends the page of the timeline before {@code before}, or the last one ({@code SES-17}). */
    synchronized void history(ChatClient client, String before) {
        if (refuseNotOpen(client)) {
            return;
        }
        List<TimelineEntry> underWay = answer == null ? List.of() : answer.entries(null, null);
        try {
            client.send(TimelineMessages.page(id, chats.timelines().page(id, underWay, before,
                    TimelineMessages.pageBytes(id))));
        } catch (IllegalArgumentException e) {
            error(client, ErrorCode.UNKNOWN_CURSOR, "Unknown cursor");
        } catch (IOException e) {
            LOG.log(Level.WARNING, "The timeline of chat " + LogText.safe(id) + " cannot be read: " + LogText.cause(e));
            error(client, ErrorCode.TIMELINE_UNREADABLE, "The timeline of the chat could not be read");
        }
    }

    /** Answers a connection that does not have the chat open with an error ({@code SES-23}). */
    private boolean refuseNotOpen(ChatClient client) {
        if (client.gone()) {
            return true;
        }
        if (!viewers.contains(client)) {
            error(client, ErrorCode.CHAT_NOT_OPEN, "The chat is not open: " + id);
            return true;
        }
        return false;
    }

    /** Answers what would change a chat that is being deleted with an error ({@code SES-42}). */
    private boolean refuseDeleting(ChatClient client) {
        if (deleting == null && !deleted) {
            return false;
        }
        error(client, ErrorCode.CHAT_DELETING, "The chat is being deleted");
        return true;
    }

    private void error(ChatClient client, ErrorCode code, String text) {
        client.send(new ProtocolMessage.Error(id, code, text));
    }

    private void tellViewers(ProtocolMessage message) {
        viewers.forEach(viewer -> viewer.send(message));
    }

    /** Tells every connection the summary when it is another one than it was told last ({@code SES-20}). */
    private void tellSummary() {
        SessionSummary now = summary();
        if (!now.equals(lastTold)) {
            lastTold = now;
            chats.tellAll(new ProtocolMessage.SessionChanged(now));
        }
    }

    synchronized SessionSummary summary() {
        return new SessionSummary(id, entry.shownTitle(), entry.createdAt().toString(), entry.lastTurnAt().toString(),
                TimelineMessages.wireName(state()), mode.id(), entry.isPinned(), entry.isArchived(),
                canFork(), entry.mainSessionId(), entry.isSubchat() ? entry.withoutFork() != null : null);
    }

    private SessionState state() {
        if (answer != null) {
            return answer.open.isEmpty() ? SessionState.ANSWERING : SessionState.WAITING;
        }
        return starting ? SessionState.ANSWERING : entry.state();
    }

    /** Keeps the state, with the safe mode in place of one that is not in force ({@code SES-32}), and tells it. */
    private void stateChanged() {
        entry = entry.withState(state());
        if (entry.mode() == null || !entry.mode().id().equals(mode.id())) {
            entry = entry.withMode(new ChosenMode(mode.id(), null, chats.clock().instant()));
        }
        chats.registry().keep(entry);
        tellSummary();
    }

    // Texts and their answers

    /** Takes a text of the owner with the pictures of these ids, to be answered after those before it. */
    void text(ChatClient from, String text, List<String> pictureIds, String shownMode) {
        Instant at = chats.clock().instant();
        Optional<Held> held;
        synchronized (this) {
            if (refuseNotOpen(from) || refuseDeleting(from)) {
                return;
            }
            if (lettingGo) {
                // Behind that turn the text would wait without a word, for as long as the agent takes.
                error(from, ErrorCode.AGENT_NOT_RELEASED,
                        "The agent has not let go of the answer that was stopped; send the text again in a moment");
                return;
            }
            held = chats.pictures().hold(from.device().id(), pictureIds);
            if (held.isEmpty()) {
                error(from, ErrorCode.PICTURE_GONE, Chats.PICTURE_GONE);
                return;
            }
            inLine++;
        }
        turns.execute(() -> {
            synchronized (this) {
                inLine--;
                turning = true;
            }
            converse(from, new Sent(text, held.get()), shownMode, at, false);
        });
    }

    /** Answers one text, when the folder is trusted, and looks at the folder again after the answer. */
    private void converse(ChatClient from, Sent sent, String shownMode, Instant at, boolean folderChecked) {
        boolean refused;
        synchronized (this) {
            turning = true;
            refused = refuseDeleting(from);
        }
        try {
            if (refused || from.gone()) {
                return;
            }
            if (!folderChecked) {
                chats.folder().check();
            }
            if (refuseUntrusted(from) || !raise(from)) {
                return;
            }
            if (turn(from, sent, shownMode, at)) {
                chats.folder().check();
            }
        } finally {
            chats.pictures().release(sent.pictures());
            synchronized (this) {
                turning = false;
                if (live != null) {
                    // Used until now.
                    chats.limits().takeLive(this);
                }
                if (starting) {
                    // The first text did not get to the agent.
                    starting = false;
                    entry = entry.withState(SessionState.IDLE);
                    stateChanged();
                }
                if (entry.isArchived() && live != null) {
                    // The text started no turn, but a session was raised for it.
                    putAway();
                }
            }
            endUnused();
        }
    }

    /** Answers a text with an error while the folder is not trusted ({@code TRUST-4}). */
    private boolean refuseUntrusted(ChatClient from) {
        if (chats.folder().trusted()) {
            return false;
        }
        error(from, ErrorCode.FOLDER_UNTRUSTED, Chats.UNTRUSTED);
        return true;
    }

    /**
     * Makes sure that the chat has a live session: the one it had, resumed, or a new one ({@code SES-9}). False when
     * there is none; {@code from} knows why then.
     */
    private boolean raise(ChatClient from) {
        String startingMode;
        String externalId;
        int changes;
        synchronized (this) {
            if (live != null) {
                chats.limits().takeLive(this);
                return true;
            }
            startingMode = mode.id();
            externalId = entry.externalId();
            changes = mode.changes();
        }
        if (!chats.makeRoomFor(this)) {
            error(from, ErrorCode.TOO_MANY_ANSWERS,
                    "Too many chats have an answer under way; send the text again when one has ended");
            return false;
        }
        String resumed = null;
        SessionStart started = null;
        try {
            if (externalId != null) {
                try {
                    resumed = adapter.resumeSession(externalId, startingMode);
                } catch (SessionGoneException e) {
                    // A new one takes its place, and the log says so below.
                }
            }
            if (resumed == null) {
                started = adapter.startSession(startingMode);
            }
        } catch (SessionBusyException e) {
            chats.limits().releaseLive(this);
            LOG.log(Level.INFO, "The session of chat {0} is busy", LogText.safe(id));
            from.send(new ProtocolMessage.SessionBusy(id));
            return false;
        } catch (RuntimeException e) {
            chats.limits().releaseLive(this);
            LOG.log(Level.WARNING, "The agent failed to start in session " + LogText.safe(id), e);
            error(from, ErrorCode.AGENT_FAILED, "The agent could not answer");
            return false;
        }
        String raised = resumed != null ? resumed : started.id();
        Why unused = Why.NO_CLIENT;
        LOG.log(Level.INFO, resumed != null ? "The session of chat {0} is resumed"
                : "A new session is started for chat {0}", LogText.safe(id));
        synchronized (this) {
            boolean delete = refuseDeleting(from);
            if (delete || !chats.nobodyConnected()) {
                if (started != null) {
                    if (!fresh) {
                        contextLost = true;
                        LOG.log(Level.INFO, "The agent does not remember chat {0}: {1}", LogText.safe(id),
                                externalId == null ? "no external id" : "its session is gone");
                    }
                    entry = entry.withExternalId(started.externalId().orElse(null));
                    // Also for a chat that is being deleted: the id leads to the record the agent has now.
                    chats.registry().keep(entry);
                    tellAgentTheName();
                }
                fresh = false;
                if (!delete) {
                    live = raised;
                    // A session that begins now has no grants of an earlier mode.
                    mode.grantsDropped(changes);
                    return true;
                }
                unused = Why.DELETED;
            }
        }
        // The last client left meanwhile (SES-13), or the chat is being deleted.
        chats.limits().releaseLive(this);
        logEnd(unused);
        adapter.endSession(raised);
        return false;
    }

    /** Has the agent answer one text in the mode of the chat; false when the agent did not get the text. */
    private boolean turn(ChatClient from, Sent sent, String shownMode, Instant at) {
        if (!dropGrants()) {
            error(from, ErrorCode.AGENT_MODE_NOT_CHANGED, "The agent could not change its mode; send the text again");
            return false;
        }
        Begun begun = chats.startingTurn(this, archived -> begin(from, sent, shownMode, at, archived));
        if (begun == null) {
            return false;
        }
        Answer current = begun.answer();
        try {
            adapter.sendMessage(begun.session(), begun.text(), begun.modeId(), event -> report(current, event));
        } catch (RuntimeException e) {
            synchronized (this) {
                if (answer == current && current.completedId == null) {
                    settle(current);
                    // The cause stays in the log: it may hold internals the client has no business seeing.
                    LOG.log(Level.WARNING, "The agent failed to answer in session " + LogText.safe(id), e);
                    error(from, ErrorCode.AGENT_FAILED, "The agent could not answer");
                }
            }
        }
        if (current.completedId != null) {
            // Its last pictures are on their way, for a few seconds at most.
            current.over.join();
        }
        synchronized (this) {
            lettingGo = false;
            // Nothing to do after an answer that ended; one that did not has failed (MSG-9).
            finish(current, End.FAILED, CLOSED, null, SessionState.IDLE);
        }
        return true;
    }

    /**
     * Puts the text into the timeline and begins its answer; null, after an error, when the agent is not to get it. The
     * chats of {@code archived}, this one among them if there are any, leave the archive by that.
     */
    private synchronized Begun begin(ChatClient from, Sent sent, String shownMode, Instant at, List<Chat> archived) {
        // Since the checks before, the connection may have closed, or a revocation taken the trust back.
        if (refuseDeleting(from) || from.gone() || live == null || refuseUntrusted(from)) {
            return null;
        }
        if (!shownMode.equals(mode.id())) {
            // Changed after the client sent the text: the owner has not seen the mode it would run in (SES-30).
            error(from, ErrorCode.CHAT_MODE_CHANGED,
                    "The mode of the chat has changed; check it and send the text again");
            return null;
        }
        Optional<List<Attached>> attached = attach(from, sent.pictures());
        if (attached.isEmpty()) {
            return null;
        }
        List<Attached> pictures = attached.get();
        boolean seen;
        try {
            seen = pictures.isEmpty() || give(pictures);
        } catch (IOException e) {
            detach(pictures);
            notKept(from, e);
            return null;
        }
        if (!archived.isEmpty() && !chats.saveMoved(archived, false)) {
            takeBack(pictures, seen);
            textNotKept(from);
            return null;
        }
        try {
            if (contextLost) {
                chats.timelines().append(id,
                        new TimelineEntry.Note(NoteKind.CONTEXT_LOST, chats.clock().instant()));
                contextLost = false;
            }
            chats.timelines().append(id, new TimelineEntry.User(sent.text(), at, pictures.stream()
                    .map(picture -> new TimelineEntry.Picture(picture.id(), picture.header().type(),
                            picture.header().width(), picture.header().height())).toList(), !seen));
        } catch (IOException e) {
            takeBack(pictures, seen);
            if (!archived.isEmpty()) {
                chats.keepArchived(archived);
            }
            unwritten(e);
            textNotKept(from);
            return null;
        }
        Answer current = new Answer(from, chats.clock().instant(), newDraft(), this::unwritten);
        current.onImage(pictures(current)::add);
        answer = current;
        // The first turn of a new chat is in its first summary already.
        entry = (starting ? entry.withTurnAt(at) : entry.withTurnStartedAt(at)).withArchived(false);
        turnStartedAt = entry.lastTurnAt();
        starting = false;
        stateChanged();
        for (Chat chat : archived) {
            chat.moved(false, "unarchived by a new text on " + from.device().name());
        }
        if (!seen) {
            tellViewers(new ProtocolMessage.UserPicturesUnseen(id));
        }
        return new Begun(current, live, mode.id(), forAgent(sent.text(), pictures.size(), seen));
    }

    /**
     * Gives the adapter the pictures of the message that comes next ({@code PIC-19}) and says whether the agent gets them;
     * not when the adapter fails.
     */
    private boolean give(List<Attached> pictures) throws IOException {
        List<Picture> contents = new ArrayList<>();
        for (Attached picture : pictures) {
            contents.add(new Picture(picture.header().type(), chats.pictures().content(id, picture.id())));
        }
        try {
            return adapter.givePictures(live, contents) == PicturesOutcome.TAKEN;
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "The agent did not take the pictures in session " + LogText.safe(id), e);
            return false;
        }
    }

    private void textNotKept(ChatClient from) {
        error(from, ErrorCode.TEXT_NOT_KEPT, "The text could not be kept in the chat and was not sent to the agent");
    }

    /** Takes the pictures of a message that is not sent out of the chat, and has the adapter forget those it took. */
    private void takeBack(List<Attached> pictures, boolean given) {
        detach(pictures);
        if (pictures.isEmpty() || !given) {
            return;
        }
        try {
            adapter.givePictures(live, List.of());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "The agent did not drop the pictures in session " + LogText.safe(id), e);
        }
    }

    /** Puts the pictures of a message into the chat ({@code PIC-13}); nothing, after an error, when it cannot. */
    private Optional<List<Attached>> attach(ChatClient from, Held pictures) {
        try {
            Optional<List<Attached>> attached = chats.pictures().attach(pictures, id);
            if (attached.isEmpty()) {
                error(from, ErrorCode.PICTURE_GONE, Chats.PICTURE_GONE);
            }
            return attached;
        } catch (IOException e) {
            notKept(from, e);
            return Optional.empty();
        }
    }

    /** Says that the pictures of a message cannot be kept or read, without the message of the failure ({@code LOG-10}). */
    private void notKept(ChatClient from, IOException e) {
        // It holds the path of a picture.
        LOG.log(Level.WARNING, "A picture cannot be kept in chat {0}: {1}", LogText.safe(id), PictureStore.kind(e));
        error(from, ErrorCode.TEXT_NOT_KEPT,
                "The pictures could not be kept in the chat and the message was not sent to the agent");
    }

    /** Takes the pictures of a message that is not in the timeline out of the chat. */
    private void detach(List<Attached> pictures) {
        if (pictures.isEmpty()) {
            return;
        }
        try {
            chats.pictures().detach(id, pictures.stream().map(Attached::id).toList());
        } catch (IOException e) {
            LOG.log(Level.WARNING, "A picture cannot be deleted from chat {0}: {1}", LogText.safe(id),
                    PictureStore.kind(e));
        }
    }

    /** The text as the agent gets it: with a line about the pictures it does not get ({@code PIC-20}). */
    private static String forAgent(String text, int pictures, boolean seen) {
        if (seen) {
            return text;
        }
        String about = pictures == 1 ? "[The owner attached a picture to this message. You cannot see it.]"
                : "[The owner attached " + pictures + " pictures to this message. You cannot see them.]";
        return text.isEmpty() ? about : text + "\n\n" + about;
    }

    /**
     * Makes the agent forget what the owner allowed in an earlier mode ({@code SES-29}); false when it could not,
     * and then the next text tries again.
     */
    private boolean dropGrants() {
        while (true) {
            int changes;
            String session;
            synchronized (this) {
                if (live == null || !mode.hasGrantsToDrop()) {
                    return true;
                }
                changes = mode.changes();
                session = live;
            }
            try {
                adapter.dropSessionGrants(session);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "The agent failed to drop the grants of session " + LogText.safe(id), e);
                return false;
            }
            synchronized (this) {
                mode.grantsDropped(changes);
            }
        }
    }

    /** Passes one event of the answer {@code current} on and keeps track of it. */
    private void report(Answer current, AgentEvent event) {
        // Not under the guard: nobody waits for the disk but the agent.
        Copied kept = event instanceof AgentEvent.PictureMade made ? keep(current, made) : null;
        synchronized (this) {
            if (isOpen(current)) {
                report(current, event, kept);
                return;
            }
        }
        if (kept != null && kept.picture() != null) {
            chats.copies().drop(id, kept.picture());
        }
    }

    /** Whether the agent may add to the answer: not when it was stopped here (ADAPTER-14) or has all of its text. */
    private boolean isOpen(Answer current) {
        return answer == current && current.completedId == null;
    }

    /** Keeps a picture the agent has made; null when its answer is over. */
    private Copied keep(Answer current, AgentEvent.PictureMade made) {
        Optional<PictureCopies.Attempt> attempt;
        synchronized (this) {
            if (!isOpen(current)) {
                return null;
            }
            attempt = current.pictures.making();
        }
        return attempt.map(place -> chats.copies().keep(id, made.content(), place))
                .orElse(Copied.not(TimelineEntry.PictureProblem.TOO_MANY));
    }

    private void report(Answer current, AgentEvent event, Copied kept) {
        switch (event) {
            case AgentEvent.Start start -> {
                if (current.resetMeanwhile) {
                    // The reset came before the agent had an answer to stop.
                    stopAnswer();
                }
                current.started(start.messageId());
                tellViewers(new ProtocolMessage.AgentMessageStart(id, start.messageId()));
            }
            case AgentEvent.Delta delta -> {
                tellViewers(new ProtocolMessage.AgentMessageDelta(id, delta.messageId(), delta.text()));
                current.add(delta.text());
            }
            case AgentEvent.End end -> completed(current, end.messageId());
            case AgentEvent.Stopped stopped -> {
                settle(current);
                tellViewers(new ProtocolMessage.AgentMessageStopped(id, stopped.messageId()));
                finish(current, End.STOPPED, CLOSED, null, SessionState.IDLE);
            }
            case AgentEvent.ToolCall call -> {
                if (call.status() == AgentEvent.ToolStatus.DECLINED && !current.askedToolIds.contains(call.toolId())) {
                    // Neither the title nor the command: a command line may hold a secret (LOG-8).
                    LOG.log(Level.INFO, "The agent declined a tool call without asking in session {0}: kind {1}",
                            LogText.safe(id), call.kind().wireName());
                }
                current.add(new TimelineEntry.Tool(call.messageId(), call.toolId(), call.kind().wireName(),
                        call.title(), call.status().wireName()));
                tellViewers(new ProtocolMessage.AgentTool(id, call.messageId(), call.toolId(),
                        call.kind().wireName(), call.title(), call.status().wireName()));
                if (call.status() != AgentEvent.ToolStatus.RUNNING) {
                    chats.workEnded();
                }
            }
            case AgentEvent.PictureMade made -> {
                Copied copied = current.pictures.made(kept);
                TimelineEntry.AgentPicture picture = new TimelineEntry.AgentPicture(made.messageId(), copied.picture(),
                        copied.problem());
                // First: images before the picture do not mean its file.
                current.add(picture);
                if (made.path() != null) {
                    current.pictures.mean(made.path(), copied.picture() != null);
                }
                tellViewers(TimelineMessages.message(id, picture));
                notShown(copied.problem());
            }
            case AgentEvent.ApprovalRequest request -> asked(current, request);
            case AgentEvent.ApprovalClosed closed -> {
                current.close(closed.requestId(), CLOSED);
                tellViewers(new ProtocolMessage.AgentApprovalClosed(id, closed.messageId(), closed.requestId()));
                stateChanged();
            }
            case AgentEvent.ModeChanged changed -> {
                if (!changed.modeId().equals(current.agreedModes.remove(changed.requestId()))) {
                    stopRunaway("changed its mode without the owner");
                }
            }
        }
    }

    /** The images of {@code current}, whose files are copied while the chat goes on ({@code PIC-25}). */
    private AnswerPictures pictures(Answer current) {
        current.pictures = new AnswerPictures(chats.workingDirectory(),
                (path, then) -> chats.copies().copy(id, path, chats.workingDirectory(), copied -> {
                    synchronized (this) {
                        then.accept(copied);
                        if (current.completedId != null && current.pictures.complete()) {
                            end(current);
                        }
                    }
                }),
                image -> {
                    current.add(image);
                    tellViewers(TimelineMessages.message(id, current.messageId(), image));
                    notShown(image.problem());
                },
                late -> chats.copies().drop(id, late));
        return current.pictures;
    }

    private void notShown(TimelineEntry.PictureProblem problem) {
        if (problem != null) {
            chats.limits().pictureNotShown(id, TimelineMessages.wireName(problem));
        }
    }

    /** The agent has completed the answer: it ends once each of its images has a picture or a reason. */
    private void completed(Answer current, String messageId) {
        current.endText();
        current.completedId = messageId;
        if (current.pictures.complete()) {
            end(current);
            return;
        }
        // The agent waits for no choice any more.
        closeRequests(current);
        stateChanged();
        chats.copies().timer().after(PICTURES_TIME, () -> {
            synchronized (this) {
                end(current);
            }
        });
    }

    /** Ends a completed answer, with or without its last pictures. */
    private void end(Answer current) {
        if (answer == current) {
            settle(current);
            tellViewers(new ProtocolMessage.AgentMessageEnd(id, current.completedId));
            finish(current, End.END, CLOSED, null, SessionState.IDLE);
        }
    }

    /** Nothing comes to the text any more, and no picture is waited for. */
    private void settle(Answer current) {
        current.endText();
        current.pictures.giveUp();
    }

    private void closeRequests(Answer current) {
        List.copyOf(current.open.keySet()).forEach(requestId -> {
            current.close(requestId, CLOSED);
            tellViewers(new ProtocolMessage.AgentApprovalClosed(id, current.messageId(), requestId));
        });
    }

    private void asked(Answer current, AgentEvent.ApprovalRequest request) {
        List<AgentEvent.Option> offered = offered(request);
        if (offered.isEmpty()) {
            stopRunaway("asked with no option the owner may choose");
            return;
        }
        Map<String, String> kinds = new HashMap<>();
        Map<String, String> modes = new HashMap<>();
        for (AgentEvent.Option option : offered) {
            kinds.put(option.id(), option.kind().wireName());
            if (option.modeId() != null) {
                modes.put(option.id(), option.modeId());
            }
        }
        if (request.toolId() != null) {
            current.askedToolIds.add(request.toolId());
        }
        // Cut when the whole would not fit one frame (MSG-1, MSG-16).
        List<ApprovalOption> options = offered.stream().map(option -> new ApprovalOption(option.id(), option.label(),
                option.kind().wireName(), option.modeId())).toList();
        String details = TimelineMessages.fitting(request.details(), part -> message(request, part, options));
        current.add(TimelineMessages.fitting(id, new TimelineEntry.Approval(request.messageId(), request.requestId(),
                request.toolId(), request.kind().wireName(), request.title(), details, offered.stream()
                        .map(option -> new TimelineEntry.Option(option.id(), option.label(),
                                option.kind().wireName(), option.modeId())).toList(), null)),
                new Answer.OpenRequest(request.kind().wireName(), kinds, modes));
        tellViewers(message(request, details, options));
        stateChanged();
    }

    private ProtocolMessage.AgentApprovalRequest message(AgentEvent.ApprovalRequest request, String details,
            List<ApprovalOption> options) {
        return new ProtocolMessage.AgentApprovalRequest(id, request.messageId(), request.requestId(),
                request.toolId(), request.kind().wireName(), request.title(), details, options);
    }

    /** The options without those of a mode the chat cannot go to now ({@code SES-33}). */
    private List<AgentEvent.Option> offered(AgentEvent.ApprovalRequest request) {
        return request.options().stream().filter(option -> option.modeId() == null || switch (mode.check(
                option.modeId())) {
            case CHANGED, SAME -> true;
            case UNAVAILABLE, TOO_OFTEN -> false;
        }).toList();
    }

    /**
     * Ends the answer {@code current}, if it has not ended yet: its requests that are still open get {@code outcome},
     * and the timeline gets all of it, then {@code note} unless null.
     */
    private void finish(Answer current, End end, String outcome, NoteKind note, SessionState after) {
        if (answer != current) {
            return;
        }
        try {
            write(current, end, outcome, note, after);
        } finally {
            // Whatever has failed, the turn does not wait for this answer for ever.
            current.over.complete(null);
            chats.workEnded();
        }
    }

    private void write(Answer current, End end, String outcome, NoteKind note, SessionState after) {
        settle(current);
        answer = null;
        answered = true;
        // The session is free from now on, though the agent may take a moment to return from the turn.
        turning = false;
        current.closeAll(outcome);
        Instant now = chats.clock().instant();
        List<TimelineEntry> entries = new ArrayList<>(current.entries(end, now));
        if (note != null) {
            entries.add(new TimelineEntry.Note(note, now));
        }
        IOException failure = null;
        for (TimelineEntry part : entries) {
            try {
                chats.timelines().append(id, part);
            } catch (IOException e) {
                // A shorter one may still fit (SES-25).
                failure = e;
            }
        }
        if (failure != null) {
            unwritten(failure);
        }
        entry = entry.withTurnAt(now).withState(after);
        stateChanged();
        try {
            current.deleteDraft();
        } catch (IOException e) {
            unwritten(e);
        }
    }

    /** The draft of an answer, or null when it cannot be written: the answer is worth more than its draft. */
    private TimelineStore.Draft newDraft() {
        try {
            return chats.timelines().draft(id);
        } catch (IOException e) {
            unwritten(e);
            return null;
        }
    }

    private void unwritten(IOException e) {
        if (e instanceof TimelineStore.TimelineFullException) {
            chats.limits().timelineFull(id);
            return;
        }
        LOG.log(Level.WARNING, "The timeline of chat " + LogText.safe(id) + " cannot be written: " + LogText.cause(e));
    }

    // Requests, stops and the end of live sessions

    /**
     * The owner's choice: the first one for an open request goes to the agent ({@code MSG-17}). {@code shown} says
     * whether the connection was sent the request ({@code SES-11}).
     */
    void answer(ChatClient from, String requestId, String optionId, boolean shown) {
        String requestKind;
        String optionKind;
        String session;
        synchronized (this) {
            if (refuseNotOpen(from)) {
                return;
            }
            if (!shown) {
                error(from, ErrorCode.UNKNOWN_REQUEST, "Unknown request: " + requestId);
                return;
            }
            Answer.OpenRequest request = answer == null ? null : answer.open.get(requestId);
            if (request == null) {
                // Closed by now: the answer came too late and is ignored.
                return;
            }
            optionKind = request.optionKinds().get(optionId);
            if (optionKind == null) {
                error(from, ErrorCode.UNKNOWN_OPTION, "Unknown option: " + optionId);
                return;
            }
            String optionMode = request.optionModes().get(optionId);
            if (optionMode != null && !changeMode(from, optionMode, ChangedBy.AGENT)) {
                // Refused before the agent hears of it; the request stays open for another option (SES-33).
                return;
            }
            if (optionMode != null) {
                answer.agreedModes.put(requestId, optionMode);
            }
            answer.close(requestId, optionId);
            stateChanged();
            requestKind = request.kind();
            session = live;
        }
        // No title, details or label: they are content of the repository (LOG-8).
        LOG.log(Level.INFO, "The owner answered a request in session {0}: kind {1}, option {2} ({3})",
                LogText.safe(id), requestKind, LogText.safe(optionId), optionKind);
        adapter.answer(session, requestId, optionId);
    }

    /** Stops the answer under way, if any ({@code MSG-18}). */
    void stop(ChatClient from) {
        String session;
        synchronized (this) {
            if (refuseNotOpen(from)) {
                return;
            }
            if (!chats.canStop()) {
                error(from, ErrorCode.CANNOT_STOP, "The agent cannot stop an answer");
                return;
            }
            if (answer == null) {
                return;
            }
            if (answer.completedId != null) {
                // Only its pictures are waited for.
                end(answer);
                return;
            }
            session = live;
        }
        adapter.stop(session);
    }

    /** Stops an answer of an agent that left what the owner agreed to. */
    private void stopRunaway(String why) {
        LOG.log(Level.WARNING, "The agent {0} in session {1}; its answer is stopped", why, LogText.safe(id));
        stopAnswer();
    }

    /** Stops the answer, or ends the session of an agent that cannot; off this thread, which holds the monitor. */
    private void stopAnswer() {
        if (answer != null && answer.completedId != null) {
            // The agent has no answer to stop any more.
            end(answer);
            return;
        }
        if (!chats.canStop()) {
            cut(End.STOPPED, CLOSED, null, SessionState.IDLE, true, Why.RUNAWAY);
            return;
        }
        String session = live;
        onThread(chats.threads(), "stop", () -> adapter.stop(session));
    }

    private void onThread(Executor thread, String what, Runnable call) {
        thread.execute(() -> {
            try {
                call.run();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "The agent failed to " + what + " in session " + LogText.safe(id), e);
            }
        });
    }

    /**
     * Ends the live session and, at once, the answer under way: whatever the agent still says of it reaches nobody.
     * {@code tell} says whether those who have the chat open hear of it.
     */
    private void cut(End end, String outcome, NoteKind note, SessionState after, boolean tell, Why why) {
        if (answer != null && answer.completedId != null) {
            // The agent has said all of it: nothing is cut, only its pictures are not waited for.
            end(answer);
        }
        Answer current = answer;
        if (current != null && tell) {
            settle(current);
            if (current.messageId() != null) {
                current.open.keySet().forEach(requestId -> tellViewers(
                        new ProtocolMessage.AgentApprovalClosed(id, current.messageId(), requestId)));
                tellViewers(new ProtocolMessage.AgentMessageStopped(id, current.messageId()));
            } else {
                error(current.from, ErrorCode.AGENT_FAILED, "The agent could not answer");
            }
        }
        if (current != null) {
            lettingGo = true;
            finish(current, end, outcome, note, after);
        }
        endLive(why);
    }

    private void endLive(Why why) {
        endLive(why, chats.threads());
    }

    private void endLive(Why why, Executor thread) {
        String session = live;
        live = null;
        if (session != null) {
            chats.limits().releaseLive(this);
            logEnd(why);
            CompletableFuture<Void> end = new CompletableFuture<>();
            lastEnd = end;
            onThread(thread, "end its session", () -> {
                try {
                    adapter.endSession(session);
                } finally {
                    end.complete(null);
                }
            });
        }
    }

    private void logEnd(Why why) {
        LOG.log(Level.INFO, "The live session of chat {0} is ended: {1}", LogText.safe(id), why.words);
    }

    /** Ends the live session to make room for another chat, unless this one is in use; whether it did. */
    synchronized boolean makeRoom() {
        if (live == null || answer != null || turning) {
            return false;
        }
        endLive(Why.LIMIT);
        return true;
    }

    /** No client is connected any more: nothing goes on ({@code SES-13}). */
    synchronized void allLeft() {
        viewers.clear();
        cut(End.STOPPED, DECLINED, NoteKind.NO_CLIENT, SessionState.IDLE, false, Why.NO_CLIENT);
    }

    /** Stops the answer to a text of a device that {@code revoked} accepts ({@code SES-14}). */
    synchronized void deviceRevoked(Predicate<Device> revoked) {
        if (answer != null && revoked.test(answer.from.device())) {
            cut(End.STOPPED, DECLINED, NoteKind.DEVICE_REVOKED, SessionState.IDLE, true, Why.REVOKED);
        }
        if (deleting != null) {
            // With nobody left to ask for it, the deletion does not go on (SES-43).
            deleting.revoked(revoked);
        }
    }

    /**
     * The service stops: the answer is kept as far as it has come ({@code SES-10}). The chat writes nothing about it
     * afterwards: the files may belong to the next run by then.
     */
    synchronized void interrupt() {
        if (starting) {
            // The first text has not got to the agent, and will not any more.
            starting = false;
            try {
                chats.timelines().append(id, new TimelineEntry.Note(NoteKind.INTERRUPTED, chats.clock().instant()));
            } catch (IOException e) {
                unwritten(e);
            }
            entry = entry.withState(SessionState.INTERRUPTED);
            stateChanged();
        }
        cut(End.INTERRUPTED, CLOSED, NoteKind.INTERRUPTED, SessionState.INTERRUPTED, false, Why.SERVICE_STOPS);
    }

    /** Ends the live session after the texts taken so far, because the trust is gone ({@code TRUST-5}). */
    void trustLost() {
        turns.execute(() -> {
            synchronized (this) {
                endLive(Why.UNTRUSTED);
            }
        });
    }

    /** Ends the live session of a chat nobody has open, unless an answer is under way ({@code SES-15}). */
    private synchronized void endUnused() {
        if (viewers.isEmpty() && answer == null && !turning) {
            endLive(Why.IDLE);
        }
    }

    // The owner's order of the list

    /** Gives the chat a name, in Crawdad and then with the agent ({@code SES-37}, {@code SES-40}). */
    synchronized void rename(ChatClient from, String title) {
        if (from.gone() || refuseDeleting(from) || title.equals(entry.shownTitle())) {
            return;
        }
        if (change(from, entry.withOwnerTitle(title), "renamed")) {
            tellAgentTheName();
        }
    }

    /** Pins the chat or unpins it, never a subchat ({@code SES-38}, {@code SES-51}). */
    synchronized void pin(ChatClient from, boolean pinned) {
        if (from.gone() || refuseDeleting(from)) {
            return;
        }
        if (entry.isSubchat()) {
            error(from, ErrorCode.SUBCHAT_NOT_PINNED, "A subchat cannot be pinned; pin its main chat");
            return;
        }
        if (pinned == entry.isPinned()) {
            return;
        }
        if (entry.isArchived()) {
            error(from, ErrorCode.CHAT_ARCHIVED, "An archived chat cannot be pinned");
            return;
        }
        change(from, entry.withPinned(pinned), pinned ? "pinned" : "unpinned");
    }

    // The archive: Chats moves a chat, together with those that go with it (SES-52)

    synchronized boolean isArchived() {
        return entry.isArchived();
    }

    /** Whether the chat is not to move into the archive or out of it; {@code from} hears why, if at all. */
    synchronized boolean refusesMove(ChatClient from, boolean archived) {
        return from.gone() || refuseDeleting(from) || archived == entry.isArchived();
    }

    /** Whether its group is to stay because this chat is being deleted; one that is gone keeps nobody back. */
    synchronized boolean keepsGroup(ChatClient from) {
        return !deleted && refuseDeleting(from);
    }

    /** Why the chat may not go into the archive now ({@code SES-39}); {@code asked} when it is the one asked for. */
    synchronized Optional<Chats.Refusal> refusesArchive(boolean asked) {
        if (answer != null || starting || turning || inLine > 0) {
            return Optional.of(new Chats.Refusal(ErrorCode.CHAT_BUSY,
                    (asked ? "The chat" : "A chat of the group") + " has an answer under way", null));
        }
        return Optional.empty();
    }

    /** Whether the chat changes its place when its group goes there. */
    synchronized boolean movesTo(boolean archived) {
        return !deleted && archived != entry.isArchived();
    }

    /** The entry of the chat in its new place. An archived chat is not pinned. */
    synchronized SessionEntry entryIn(boolean archived) {
        return entry.withArchived(archived).withPinned(!archived && entry.isPinned());
    }

    /** The registry has the new place: tells everyone, then the agent ({@code SES-40}); {@code what} is for the log. */
    synchronized void moved(boolean archived, String what) {
        entry = entryIn(archived);
        LOG.log(Level.INFO, "Chat {0} is {1}", LogText.safe(id), LogText.safe(what));
        tellSummary();
        if (archived) {
            putAway();
        } else {
            tellAgentThePlace();
        }
    }

    /**
     * Ends the live session of an archived chat and has the agent archive its record. Both go in line with the texts,
     * so that the session has ended before, and the next text raises one only afterwards.
     */
    private void putAway() {
        endLive(Why.ARCHIVED, turns::execute);
        tellAgentThePlace();
    }

    /** Has the agent put its record, if there is one, where the chat is: into its archive or out of it. */
    private void tellAgentThePlace() {
        if (entry.externalId() != null) {
            turns.execute(this::moveRecord);
        }
    }

    private void moveRecord() {
        String externalId;
        boolean archived;
        synchronized (this) {
            externalId = deleted ? null : entry.externalId();
            archived = entry.isArchived();
        }
        if (externalId != null) {
            changeRecord(archived ? "archive" : "unarchive", () -> archived ? adapter.archiveSession(externalId)
                    : adapter.unarchiveSession(externalId));
        }
    }

    /** Saves the change and tells everyone; false, after an error, when it cannot be saved ({@code SES-45}). */
    private boolean change(ChatClient from, SessionEntry changed, String what) {
        try {
            chats.registry().replace(changed);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "A change of chat " + LogText.safe(id) + " cannot be saved: " + LogText.cause(e));
            error(from, ErrorCode.CHAT_NOT_SAVED, "The change of the chat could not be saved");
            return false;
        }
        entry = changed;
        LOG.log(Level.INFO, "Chat {0} is {1} on {2}", LogText.safe(id), what, LogText.safe(from.device().name()));
        tellSummary();
        return true;
    }

    /** Passes the name the owner gave on to the agent's record, if there are both; off this thread. */
    private void tellAgentTheName() {
        if (entry.ownerTitle() != null && entry.externalId() != null) {
            records.execute(this::renameRecord);
        }
    }

    private void renameRecord() {
        String externalId;
        String title;
        synchronized (this) {
            // The newest ones: a later change has a task of its own, which then does the same once more.
            externalId = deleting != null || deleted ? null : entry.externalId();
            title = entry.ownerTitle();
        }
        if (externalId == null) {
            return;
        }
        changeRecord("rename", () -> adapter.renameSession(externalId, title));
    }

    /** Asks the agent for a change of its record; what comes of it is told to the log only ({@code SES-40}). */
    private void changeRecord(String what, Supplier<ChangeOutcome> change) {
        boolean failed;
        try {
            failed = change.get() == ChangeOutcome.FAILED;
        } catch (RuntimeException e) {
            // Not its message, which may hold the name or the external id (SES-26).
            failed = true;
        }
        if (failed) {
            LOG.log(Level.WARNING, "The agent could not {0} its record of chat {1}", what, LogText.safe(id));
        }
    }

    // Deleting

    /** Whether {@code from} has its answer already: the chat is gone, or being deleted, and that is joined. */
    synchronized boolean joinsDeletion(ChatClient from) {
        if (from.gone()) {
            return true;
        }
        if (deleted) {
            error(from, ErrorCode.UNKNOWN_CHAT, "Unknown session: " + id);
            return true;
        }
        if (deleting == null) {
            return false;
        }
        deleting.askedBy(from);
        return true;
    }

    /**
     * Stops the answer under way ({@code SES-41}). From now on nothing may change the chat, until the deletion, which
     * the caller starts, has ended. It comes after the texts taken so far, which are refused.
     */
    synchronized Deletion beginDeletion(ChatClient from) {
        Deletion deletion = markDeleting();
        deletion.askedBy(from);
        return deletion;
    }

    /** The same for a subchat as a part of the deletion of its main chat; one under way becomes a part of it. */
    synchronized Deletion beginDeletionWith(Deletion main) {
        Deletion deletion = deleting == null ? markDeleting() : deleting;
        deletion.partOf(main);
        return deletion;
    }

    private Deletion markDeleting() {
        cut(End.STOPPED, DECLINED, null, SessionState.IDLE, true, Why.DELETED);
        Deletion deletion = new Deletion(begun -> turns.execute(() -> erase(begun)));
        deleting = deletion;
        return deletion;
    }

    synchronized boolean isDeleting() {
        return deleting != null;
    }

    synchronized Instant turnStartedAt() {
        return turnStartedAt;
    }

    synchronized boolean isDeleted() {
        return deleted;
    }

    /**
     * The deletion of the group has ended before it came to this subchat ({@code SES-53}). The chat is free again after
     * the texts taken so far, which are refused.
     */
    void staysWithGroup(Deletion deletion, Deletion.Failure failure) {
        deletion.partOf(null);
        turns.execute(() -> {
            synchronized (this) {
                if (deleting != deletion || deletion.isPart() || deletion.hasStarted()) {
                    return;
                }
                if (!deletion.isWanted()) {
                    deleting = null;
                } else if (failure == Deletion.REVOKED) {
                    // Another device asked for this very chat.
                    deletion.start();
                } else {
                    stays(failure);
                }
            }
        });
    }

    /**
     * A subchat could not be deleted, and so the main chat stays with it ({@code SES-53}), after its texts too;
     * {@code again} goes on when that was for want of a device, and one has joined since ({@code SES-43}).
     */
    void staysAsMain(Deletion deletion, Deletion.Failure failure, Runnable again) {
        turns.execute(() -> {
            synchronized (this) {
                if (failure != Deletion.REVOKED || !deletion.isWanted()) {
                    stays(failure);
                    return;
                }
            }
            again.run();
        });
    }

    /** Whether a turn has started since a summary with this state and time of the last turn. */
    synchronized boolean turnStartedSince(String shownState, String shownTurnAt) {
        boolean shownBusy = shownState.equals(TimelineMessages.wireName(SessionState.ANSWERING))
                || shownState.equals(TimelineMessages.wireName(SessionState.WAITING));
        SessionState now = state();
        if (!shownBusy && (now == SessionState.ANSWERING || now == SessionState.WAITING)) {
            return true;
        }
        try {
            return Instant.parse(shownTurnAt).isBefore(turnStartedAt);
        } catch (DateTimeParseException e) {
            // No time the service gave.
            return true;
        }
    }

    /** Deletes the chat and says how that has ended, to those who wait for it with its group too. */
    private void erase(Deletion deletion) {
        synchronized (this) {
            if (deleting != deletion) {
                // Its group was given up at the moment its turn came.
                return;
            }
        }
        Deletion.Failure failure;
        try {
            failure = eraseAll();
        } catch (RuntimeException e) {
            // The chat would be held back for ever otherwise, and its group with it.
            LOG.log(Level.WARNING, "Deleting chat " + LogText.safe(id) + " failed", e);
            synchronized (this) {
                failure = deleted ? null : stays(notErased("an unexpected failure"));
            }
        }
        deletion.end(failure);
    }

    /**
     * Deletes the agent's record, the pictures, the timeline and the entry of the registry ({@code SES-43}); null when
     * they are gone, or why the chat stays.
     */
    private Deletion.Failure eraseAll() {
        CompletableFuture<Void> end;
        synchronized (this) {
            end = lastEnd;
        }
        // The agent may hold the record for as long as the session is there.
        end.join();
        String externalId;
        synchronized (this) {
            if (chats.stopped()) {
                return stays(Deletion.STOPPED);
            }
            if (!deleting.isWanted()) {
                return stays(Deletion.REVOKED);
            }
            externalId = entry.externalId();
        }
        DeleteOutcome outcome = externalId == null ? DeleteOutcome.GONE : deleteRecord(externalId);
        synchronized (this) {
            if (chats.stopped()) {
                return stays(Deletion.STOPPED);
            }
            return switch (outcome) {
                case BUSY -> stays(new Deletion.Failure(ErrorCode.AGENT_RECORD_BUSY,
                        "Another program has the chat open", "another program holds the agent's record"));
                case FAILED -> stays(new Deletion.Failure(ErrorCode.AGENT_DELETE_FAILED,
                        "The agent could not delete its record", "the agent could not delete its record"));
                case UNKNOWN -> stays(new Deletion.Failure(ErrorCode.AGENT_DELETE_UNKNOWN,
                        "The agent did not say in time whether it deleted its record",
                        "the agent did not answer in time"));
                case DELETED, GONE, UNSUPPORTED -> eraseFiles(outcome);
            };
        }
    }

    private DeleteOutcome deleteRecord(String externalId) {
        try {
            return adapter.deleteSession(externalId);
        } catch (RuntimeException e) {
            // Not its message, which may hold the external id (SES-26).
            return DeleteOutcome.FAILED;
        }
    }

    private Deletion.Failure eraseFiles(DeleteOutcome outcome) {
        try {
            chats.pictures().deleteChat(id);
        } catch (IOException e) {
            // Not its message, which holds the path of a picture (LOG-10).
            return stays(notErased("a picture: " + PictureStore.kind(e)));
        }
        try {
            chats.timelines().delete(id);
            chats.registry().remove(id);
        } catch (IOException | IllegalArgumentException e) {
            return stays(notErased(LogText.cause(e)));
        }
        LOG.log(Level.INFO, "Chat {0} is deleted on {1}; the agent''s record {2}", LogText.safe(id),
                deleting.askedOn(), switch (outcome) {
                    case DELETED -> "is deleted";
                    case UNSUPPORTED -> "is left";
                    default -> "was not found";
                });
        deleted = true;
        deleting = null;
        viewers.clear();
        chats.deleted(this, outcome == DeleteOutcome.UNSUPPORTED);
        return null;
    }

    private static Deletion.Failure notErased(String why) {
        return new Deletion.Failure(ErrorCode.CHAT_NOT_DELETED, "A file of the chat could not be deleted", why);
    }

    /** The chat is not deleted; those who asked for it hear why. */
    private Deletion.Failure stays(Deletion.Failure failure) {
        if (failure.why() != null) {
            LOG.log(Level.WARNING, "Chat {0} could not be deleted on {1}: {2}", LogText.safe(id),
                    deleting.askedOn(), failure.why());
        }
        if (failure.code() != null) {
            deleting.askers().forEach(client -> error(client, failure.code(), failure.text()));
        }
        deleting = null;
        return failure;
    }

    // The mode

    /** The owner's choice of the mode, from the next text on ({@code SES-28}, {@code SES-29}). */
    synchronized void setMode(ChatClient from, String modeId) {
        if (!refuseNotOpen(from) && !refuseDeleting(from)) {
            changeMode(from, modeId, ChangedBy.OWNER);
        }
    }

    /** Changes the mode and tells everyone; false, after an error, when it cannot be changed. */
    private boolean changeMode(ChatClient from, String modeId, ChangedBy by) {
        String before = mode.id();
        switch (mode.check(modeId)) {
            case SAME -> {
                return true;
            }
            case UNAVAILABLE -> {
                error(from, ErrorCode.MODE_UNAVAILABLE, "The mode is not available: " + modeId);
                return false;
            }
            case TOO_OFTEN -> {
                error(from, ErrorCode.MODE_CHANGES_TOO_OFTEN,
                        "The mode of the chat changes too often; try again in a minute");
                return false;
            }
            case CHANGED -> {
                Instant now = chats.clock().instant();
                SessionEntry changed = entry.withMode(new ChosenMode(modeId, from.device().id(), now));
                try {
                    chats.registry().replace(changed);
                } catch (IOException e) {
                    LOG.log(Level.WARNING, "The mode of session " + LogText.safe(id) + " cannot be saved: "
                            + LogText.cause(e));
                    error(from, ErrorCode.MODE_NOT_SAVED, "The mode of the chat could not be saved");
                    return false;
                }
                entry = changed;
                mode.set(modeId);
                LOG.log(Level.INFO, "The mode of session {0} changed from {1} to {2} by {3} on {4}",
                        LogText.safe(id), before, modeId,
                        by == ChangedBy.OWNER ? "the owner" : "the agent, as the owner chose,",
                        LogText.safe(from.device().name()));
                modeEntry(new TimelineEntry.Mode(modeId, by, from.device().name(), now));
                tellSummary();
                return true;
            }
        }
        throw new IllegalStateException("No such outcome");
    }

    /** Puts the change where the clients saw it: inside the answer under way, or at the end of the timeline. */
    private void modeEntry(TimelineEntry.Mode change) {
        if (answer != null) {
            answer.add(change);
            return;
        }
        try {
            chats.timelines().append(id, change);
        } catch (IOException e) {
            unwritten(e);
        }
    }

    /**
     * Puts a free mode of the chat back to the safe one, because a device was revoked, and stops the answer under
     * way ({@code SES-35}); false when the mode was not a free one.
     */
    synchronized boolean resetMode() {
        if (deleted || !mode.reset()) {
            return false;
        }
        Instant now = chats.clock().instant();
        entry = entry.withMode(new ChosenMode(mode.id(), null, now));
        chats.registry().keep(entry);
        modeEntry(new TimelineEntry.Mode(mode.id(), ChangedBy.RESET, null, now));
        tellSummary();
        if (answer != null) {
            answer.resetMeanwhile = true;
            stopAnswer();
        }
        return true;
    }
}
