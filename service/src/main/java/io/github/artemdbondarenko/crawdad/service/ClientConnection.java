package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolException;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.service.adapter.AgentAdapters;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The service side of one WebSocket connection, which is one agent session. Passes the user's
 * messages to the adapter and the agent's answer back as {@code agent.*} messages, and the owner's
 * answers to requests for approval and {@code turn.stop} to the adapter. A message it cannot accept,
 * or one the agent fails to answer, gets an {@code error} reply; the connection stays open.
 *
 * <p>{@link #receive} hands a {@code user.message} to the turns of the connection, which answer one text
 * after another, and handles an {@code approval.answer} or a {@code turn.stop} at once, while a text is
 * still being answered ({@code MSG-20}). The state of the requests is guarded by {@code this}, and the
 * adapter is never called while holding it. Once {@link #end} has run, nothing more reaches the client.
 */
final class ClientConnection {

    private static final Logger LOG = System.getLogger(ClientConnection.class.getName());

    /** The largest frame a client accepts ({@code MSG-1}). */
    static final int MAX_FRAME_BYTES = 64 * 1024;

    /** Ends {@code details} that were cut to fit a frame ({@code MSG-16}). */
    static final String CUT_NOTICE = "\n[The rest of the details was cut.]";

    private final AgentAdapter adapter;
    private final Consumer<String> send;
    /** The mode of the session and of every text: the owner cannot choose another yet. */
    private final String modeId;
    private volatile String sessionId;
    private boolean canStop;

    /** What the log may say about an open request ({@code LOG-8}): its kind and the kinds of its options by id. */
    private record OpenRequest(String kind, Map<String, String> optionKinds) {}

    /** Requests of the answer under way that are still open, by id. */
    private final Map<String, OpenRequest> openRequests = new HashMap<>();
    /** Every request id this session has had, open or closed. */
    private final Set<String> knownRequests = new HashSet<>();
    /** The tool calls of this session that a request was about; a decline of any other was made without asking. */
    private final Set<String> askedToolIds = new HashSet<>();
    private boolean answering;
    /** The connection has closed; guarded by {@code this}. */
    private boolean ended;

    /** {@code send} delivers one text frame to the client. */
    ClientConnection(AgentAdapter adapter, Consumer<String> send) {
        this.adapter = adapter;
        this.send = send;
        this.modeId = AgentAdapters.startingMode(adapter);
    }

    /** Starts the session and tells the client its id and whether an answer can be stopped. */
    void open() {
        String id = adapter.startSession(modeId).id();
        boolean stoppable = adapter.canStop();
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
        send(new ProtocolMessage.SessionStarted(id, stoppable));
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
            case ProtocolMessage.UserMessage user -> turns.accept(() -> converse(user.text()));
            case ProtocolMessage.ApprovalAnswer answer -> answer(answer.requestId(), answer.optionId());
            case ProtocolMessage.TurnStop stop -> stop();
            default -> sendError("A client may only send user.message, approval.answer and turn.stop");
        }
    }

    private void converse(String text) {
        synchronized (this) {
            answering = true;
        }
        try {
            adapter.sendMessage(sessionId, text, modeId, this::report);
        } catch (RuntimeException e) {
            // The cause stays in the log: it may hold internals the client has no business seeing.
            LOG.log(Level.WARNING, "The agent failed to answer in session " + LogText.safe(sessionId), e);
            sendError("The agent could not answer");
        } finally {
            synchronized (this) {
                // The requests of an answer close with it (MSG-17).
                answering = false;
                openRequests.clear();
            }
        }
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
        if (event instanceof AgentEvent.ModeChanged) {
            // Clients know no modes yet, and the next text gives the agent the starting mode again.
            return;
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
                request.options().forEach(option -> optionKinds.put(option.id(), option.kind().wireName()));
                openRequests.put(request.requestId(), new OpenRequest(request.kind().wireName(), optionKinds));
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

    /** The request as a message; its details are cut when the whole would not fit one frame (MSG-1, MSG-16). */
    private ProtocolMessage.AgentApprovalRequest approvalRequest(AgentEvent.ApprovalRequest request) {
        List<ProtocolMessage.ApprovalOption> options = request.options().stream()
                .map(option -> new ProtocolMessage.ApprovalOption(option.id(), option.label(), option.kind().wireName()))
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
