package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolException;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.mode.ChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The service side of one WebSocket connection, which is one agent session. Passes the user's
 * messages to the adapter and the agent's answer back as {@code agent.*} messages, and the owner's
 * answers to requests for approval and {@code turn.stop} to the adapter, and keeps the mode of the session. A
 * message it cannot accept, or one the agent fails to answer, gets an {@code error} reply; the connection stays open.
 *
 * <p>{@link #receive} hands a {@code user.message} to the turns of the connection, which answer one text
 * after another, and handles every other message at once, while a text is still being answered
 * ({@code MSG-20}). The state of the requests and the mode are guarded by {@code this}, and the adapter is
 * never called while holding it. Once {@link #end} has run, nothing more reaches the client.
 */
final class ClientConnection {

    private static final Logger LOG = System.getLogger(ClientConnection.class.getName());

    /** The largest frame a client accepts ({@code MSG-1}). */
    static final int MAX_FRAME_BYTES = 64 * 1024;

    /** The Markdown dialect of the one contract version there is ({@code MD-19}). */
    static final String MARKDOWN_VERSION = "1.0";

    /** Ends {@code details} that were cut to fit a frame ({@code MSG-16}). */
    static final String CUT_NOTICE = "\n[The rest of the details was cut.]";

    private final AgentAdapter adapter;
    private final Consumer<String> send;
    private final NewChatMode newChats;
    private final Function<String, Optional<String>> setNewChatMode;
    private final ModePolicy modes;
    private final String deviceName;
    private final InstantSource clock;
    private final Instant createdAt;
    /** Null until {@link #open}; guarded by {@code this}. */
    private ChatMode mode;
    private volatile String sessionId;
    private boolean canStop;

    /**
     * An open request: its kind and the kinds of its options by id, which the log may tell ({@code LOG-8}), and the
     * modes of the options that change the mode.
     */
    private record OpenRequest(String kind, Map<String, String> optionKinds, Map<String, String> optionModes) {}

    /** Requests of the answer under way that are still open, by id. */
    private final Map<String, OpenRequest> openRequests = new HashMap<>();
    /** Every request id this session has had, open or closed. */
    private final Set<String> knownRequests = new HashSet<>();
    /** The tool calls of this session that a request was about; a decline of any other was made without asking. */
    private final Set<String> askedToolIds = new HashSet<>();
    /** The modes the owner let the agent go on in, by request; of the answer under way ({@code SES-33}). */
    private final Map<String, String> agreedModes = new HashMap<>();
    private boolean answering;
    /** The mode was reset during the answer under way, so the answer must not go on ({@code SES-35}). */
    private boolean resetMeanwhile;
    private Instant lastTurnAt;
    /** The client has been told the id of the session. */
    private boolean announced;
    /** The connection has closed; guarded by {@code this}. */
    private boolean ended;

    /**
     * {@code setNewChatMode} sets the mode of a new chat for the device of the connection and returns why it did
     * not, if so; {@code deviceName} is for the log; {@code send} delivers one text frame to the client.
     */
    ClientConnection(AgentAdapter adapter, NewChatMode newChats, Function<String, Optional<String>> setNewChatMode,
            String deviceName, InstantSource clock, Consumer<String> send) {
        this.adapter = adapter;
        this.newChats = newChats;
        this.setNewChatMode = setNewChatMode;
        this.modes = newChats.policy();
        this.deviceName = deviceName;
        this.clock = clock;
        this.createdAt = clock.instant();
        this.lastTurnAt = createdAt;
        this.send = send;
    }

    /** Tells the client what the agent can do and its modes, starts the session and tells its id. */
    void open() {
        boolean stoppable = adapter.canStop();
        String startingMode;
        synchronized (this) {
            // Read and kept in one step, so that a reset finds either the old setting gone or this chat (SES-35).
            startingMode = newChats.id();
            mode = new ChatMode(modes, startingMode, clock);
            send(new ProtocolMessage.ServiceReady(stoppable, MARKDOWN_VERSION, ModeMessages.of(modes), startingMode,
                    null));
        }
        String id = adapter.startSession(startingMode).id();
        boolean endedMeanwhile;
        synchronized (this) {
            sessionId = id;
            canStop = stoppable;
            endedMeanwhile = ended;
        }
        if (endedMeanwhile) {
            // The connection closed while the session was starting: it ends at once (ADAPTER-14).
            adapter.endSession(id);
            return;
        }
        synchronized (this) {
            send(new ProtocolMessage.SessionStarted(id, stoppable));
            announced = true;
            if (!mode.id().equals(startingMode)) {
                send(new ProtocolMessage.SessionChanged(summary()));
            }
        }
    }

    /** Tells the client the mode of a new chat; one that has not been told any yet gets it from {@link #open}. */
    synchronized void newChatModeChanged(String modeId) {
        if (mode != null && !ended) {
            send(new ProtocolMessage.SettingsChanged(modeId));
        }
    }

    /**
     * Puts a free mode of the chat back to the safe one, because a device was revoked, and stops the answer under
     * way ({@code SES-35}); false when the mode was not a free one.
     */
    synchronized boolean resetMode() {
        if (mode == null || ended || !mode.reset()) {
            return false;
        }
        if (announced) {
            send(new ProtocolMessage.SessionChanged(summary()));
        }
        if (answering) {
            resetMeanwhile = true;
            stopAnswer();
        }
        return true;
    }

    /** Whether {@link #open} has started the session; before that, frames must wait for it. */
    boolean started() {
        return sessionId != null;
    }

    /**
     * Ends the session because the connection has closed ({@code ADAPTER-14}): the adapter is told at once,
     * without waiting for the answer under way, and nothing more is sent to the client. Only the first call counts.
     */
    void end() {
        String id;
        synchronized (this) {
            if (ended) {
                return;
            }
            ended = true;
            openRequests.clear();
            id = sessionId;
        }
        if (id != null) {
            adapter.endSession(id);
        }
    }

    /** Handles one text frame from the client; a {@code user.message} is answered on the calling thread. */
    void receive(String text) {
        receive(text, Runnable::run);
    }

    /**
     * Handles one text frame from the client. The answer to a {@code user.message} is handed to {@code turns};
     * everything else is handled at once, on the calling thread. Call only once {@link #started()}.
     */
    void receive(String text, Consumer<Runnable> turns) {
        ProtocolMessage message;
        try {
            message = ProtocolCodec.read(text);
        } catch (ProtocolException e) {
            sendError(e.getMessage());
            return;
        }
        if (message instanceof ProtocolMessage.SettingsNewChatModeSet set) {
            // An error without a session: it is not about the chat, whose answer may be under way.
            setNewChatMode.apply(set.modeId()).ifPresent(why -> send(new ProtocolMessage.Error(null, why)));
            return;
        }
        if (message.sessionId() == null) {
            // The messages of the list of chats and a new chat's draft_id come with the registry of chats.
            sendError("A message must name the session of this connection");
            return;
        }
        if (!sessionId.equals(message.sessionId())) {
            sendError("Unknown session: " + message.sessionId());
            return;
        }
        switch (message) {
            case ProtocolMessage.UserMessage user -> turns.accept(() -> converse(user.text(), user.modeId()));
            case ProtocolMessage.ApprovalAnswer answer -> answer(answer.requestId(), answer.optionId());
            case ProtocolMessage.TurnStop stop -> stop();
            case ProtocolMessage.SessionModeSet set -> setMode(set.modeId());
            default -> sendError(
                    "A client may only send user.message, approval.answer, turn.stop, session.mode.set and "
                            + "settings.new_chat_mode.set");
        }
    }

    /** Answers one text in the mode of the session, unless the client showed another, {@code shownMode}. */
    private void converse(String text, String shownMode) {
        if (!dropGrants()) {
            sendError("The agent could not change its mode; send the text again");
            return;
        }
        String turnMode;
        synchronized (this) {
            turnMode = mode.id();
            if (shownMode != null && !shownMode.equals(turnMode)) {
                // Changed after the client sent the text: the owner has not seen the mode it would run in (SES-30).
                sendError("The mode of the chat has changed; check it and send the text again");
                return;
            }
            answering = true;
            resetMeanwhile = false;
            lastTurnAt = clock.instant();
        }
        try {
            adapter.sendMessage(sessionId, text, turnMode, this::report);
        } catch (RuntimeException e) {
            // The cause stays in the log: it may hold internals the client has no business seeing.
            LOG.log(Level.WARNING, "The agent failed to answer in session " + LogText.safe(sessionId), e);
            sendError("The agent could not answer");
        } finally {
            synchronized (this) {
                // The requests of an answer close with it (MSG-17).
                answering = false;
                openRequests.clear();
                agreedModes.clear();
                lastTurnAt = clock.instant();
            }
        }
    }

    /**
     * Makes the agent forget what the owner allowed in an earlier mode ({@code SES-29}); false when it could not,
     * and then the next text tries again.
     */
    private boolean dropGrants() {
        while (true) {
            int changes;
            synchronized (this) {
                if (!mode.hasGrantsToDrop()) {
                    return true;
                }
                changes = mode.changes();
            }
            try {
                adapter.dropSessionGrants(sessionId);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "The agent failed to drop the grants of session " + LogText.safe(sessionId), e);
                return false;
            }
            synchronized (this) {
                mode.grantsDropped(changes);
            }
        }
    }

    /** The owner's choice of the mode, from the next text on (SES-28, SES-29). */
    private synchronized void setMode(String modeId) {
        if (!ended) {
            changeMode(modeId, "the owner");
        }
    }

    /** Changes the mode and tells the client and the log; false, after an error, when it cannot be changed. */
    private synchronized boolean changeMode(String modeId, String by) {
        String before = mode.id();
        switch (mode.set(modeId)) {
            case SAME -> {
                return true;
            }
            case UNAVAILABLE -> {
                sendError("The mode is not available: " + modeId);
                return false;
            }
            case TOO_OFTEN -> {
                sendError("The mode of the chat changes too often; try again in a minute");
                return false;
            }
            case CHANGED -> {
                LOG.log(Level.INFO, "The mode of session {0} changed from {1} to {2} by {3} on {4}",
                        LogText.safe(sessionId), before, modeId, by, LogText.safe(deviceName));
                send(new ProtocolMessage.SessionChanged(summary()));
                return true;
            }
        }
        throw new IllegalStateException("No such outcome");
    }

    /** What a client may know of the chat; it has no title while it is not in the registry. */
    private synchronized ProtocolMessage.SessionSummary summary() {
        String state = !answering ? "idle" : openRequests.isEmpty() ? "answering" : "waiting";
        return new ProtocolMessage.SessionSummary(sessionId, "", createdAt.toString(), lastTurnAt.toString(), state,
                mode.id());
    }

    /** The owner's choice: the first one for an open request goes to the agent (MSG-17). */
    private void answer(String requestId, String optionId) {
        String requestKind;
        String optionKind;
        synchronized (this) {
            if (ended) {
                return;
            }
            OpenRequest request = openRequests.get(requestId);
            if (request == null) {
                if (!knownRequests.contains(requestId)) {
                    sendError("Unknown request: " + requestId);
                }
                // A request of this session that is closed: the answer came too late and is ignored.
                return;
            }
            optionKind = request.optionKinds().get(optionId);
            if (optionKind == null) {
                sendError("Unknown option: " + optionId);
                return;
            }
            String optionMode = request.optionModes().get(optionId);
            if (optionMode != null && !changeMode(optionMode, "the agent, as the owner chose,")) {
                // Refused before the agent hears of it; the request stays open for another option (SES-33).
                return;
            }
            if (optionMode != null) {
                agreedModes.put(requestId, optionMode);
            }
            openRequests.remove(requestId);
            requestKind = request.kind();
        }
        // No title, details or label: they are content of the repository (LOG-8).
        LOG.log(Level.INFO, "The owner answered a request in session {0}: kind {1}, option {2} ({3})",
                LogText.safe(sessionId), requestKind, LogText.safe(optionId), optionKind);
        adapter.answer(sessionId, requestId, optionId);
    }

    /** Stops the answer under way, if any (MSG-18). */
    private void stop() {
        synchronized (this) {
            if (ended) {
                return;
            }
            if (!canStop) {
                sendError("The agent cannot stop an answer");
                return;
            }
            if (!answering) {
                return;
            }
        }
        adapter.stop(sessionId);
    }

    /** Sends one event of the agent's answer, and keeps track of the requests it opens and closes. */
    private synchronized void report(AgentEvent event) {
        if (ended) {
            // Events after the end of the session reach no client (ADAPTER-14).
            return;
        }
        if (event instanceof AgentEvent.ModeChanged changed) {
            if (!changed.modeId().equals(agreedModes.remove(changed.requestId()))) {
                stopRunaway("changed its mode without the owner");
            }
            return;
        }
        if (event instanceof AgentEvent.ApprovalRequest request && offered(request).isEmpty()) {
            stopRunaway("asked with no option the owner may choose");
            return;
        }
        if (event instanceof AgentEvent.Start && resetMeanwhile) {
            // The reset came before the agent had an answer to stop.
            stopAnswer();
        }
        send(switch (event) {
            case AgentEvent.Start start -> new ProtocolMessage.AgentMessageStart(sessionId, start.messageId());
            case AgentEvent.Delta delta ->
                    new ProtocolMessage.AgentMessageDelta(sessionId, delta.messageId(), delta.text());
            case AgentEvent.End end -> {
                openRequests.clear();
                yield new ProtocolMessage.AgentMessageEnd(sessionId, end.messageId());
            }
            case AgentEvent.Stopped stopped -> {
                openRequests.clear();
                yield new ProtocolMessage.AgentMessageStopped(sessionId, stopped.messageId());
            }
            case AgentEvent.ToolCall call -> {
                if (call.status() == AgentEvent.ToolStatus.DECLINED && !askedToolIds.contains(call.toolId())) {
                    // Neither the title nor the command: a command line may hold a secret (LOG-8).
                    LOG.log(Level.INFO, "The agent declined a tool call without asking in session {0}: kind {1}",
                            LogText.safe(sessionId), call.kind().wireName());
                }
                yield new ProtocolMessage.AgentTool(sessionId, call.messageId(),
                        call.toolId(), call.kind().wireName(), call.title(), call.status().wireName());
            }
            case AgentEvent.ApprovalRequest request -> {
                Map<String, String> optionKinds = new HashMap<>();
                Map<String, String> optionModes = new HashMap<>();
                for (AgentEvent.Option option : offered(request)) {
                    optionKinds.put(option.id(), option.kind().wireName());
                    if (option.modeId() != null) {
                        optionModes.put(option.id(), option.modeId());
                    }
                }
                openRequests.put(request.requestId(),
                        new OpenRequest(request.kind().wireName(), optionKinds, optionModes));
                knownRequests.add(request.requestId());
                if (request.toolId() != null) {
                    askedToolIds.add(request.toolId());
                }
                yield approvalRequest(request);
            }
            case AgentEvent.ApprovalClosed closed -> {
                openRequests.remove(closed.requestId());
                yield new ProtocolMessage.AgentApprovalClosed(sessionId, closed.messageId(), closed.requestId());
            }
            case AgentEvent.ModeChanged changed -> throw new IllegalStateException("Handled above");
        });
    }

    /** The options without those of a mode the chat cannot go to now ({@code SES-33}). */
    private List<AgentEvent.Option> offered(AgentEvent.ApprovalRequest request) {
        return request.options().stream().filter(option -> option.modeId() == null || switch (mode.check(
                option.modeId())) {
            case CHANGED, SAME -> true;
            case UNAVAILABLE, TOO_OFTEN -> false;
        }).toList();
    }

    /** Stops an answer of an agent that left what the owner agreed to. */
    private void stopRunaway(String why) {
        LOG.log(Level.WARNING, "The agent {0} in session {1}; its answer is stopped", why, LogText.safe(sessionId));
        stopAnswer();
    }

    /** Stops the answer, or ends the session of an agent that cannot; off this thread, which holds the monitor. */
    private void stopAnswer() {
        boolean stoppable = canStop;
        Thread.ofVirtual().name("crawdad-stop").start(() -> {
            try {
                if (stoppable) {
                    adapter.stop(sessionId);
                } else {
                    adapter.endSession(sessionId);
                }
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "The agent failed to stop in session " + LogText.safe(sessionId), e);
            }
        });
    }

    /** The request as a message; its details are cut when the whole would not fit one frame (MSG-1, MSG-16). */
    private ProtocolMessage.AgentApprovalRequest approvalRequest(AgentEvent.ApprovalRequest request) {
        List<ProtocolMessage.ApprovalOption> options = offered(request).stream()
                .map(option -> new ProtocolMessage.ApprovalOption(option.id(), option.label(),
                        option.kind().wireName(), option.modeId()))
                .toList();
        ProtocolMessage.AgentApprovalRequest whole = approvalRequest(request, request.details(), options);
        if (fits(whole)) {
            return whole;
        }
        String details = request.details();
        // The longest prefix, in code points, that fits together with the notice.
        int low = 0;
        int high = details.codePointCount(0, details.length());
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (fits(approvalRequest(request, cut(details, middle), options))) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return approvalRequest(request, cut(details, low), options);
    }

    private ProtocolMessage.AgentApprovalRequest approvalRequest(
            AgentEvent.ApprovalRequest request, String details, List<ProtocolMessage.ApprovalOption> options) {
        return new ProtocolMessage.AgentApprovalRequest(sessionId, request.messageId(), request.requestId(),
                request.toolId(), request.kind().wireName(), request.title(), details, options);
    }

    private static String cut(String details, int codePoints) {
        return details.substring(0, details.offsetByCodePoints(0, codePoints)) + CUT_NOTICE;
    }

    private static boolean fits(ProtocolMessage message) {
        return ProtocolCodec.write(message).getBytes(StandardCharsets.UTF_8).length <= MAX_FRAME_BYTES;
    }

    private void sendError(String text) {
        send(new ProtocolMessage.Error(sessionId, text));
    }

    private synchronized void send(ProtocolMessage message) {
        if (ended) {
            return;
        }
        send.accept(ProtocolCodec.write(message));
    }
}
