package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolStatus;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * A stand-in for a real agent: no process, no key, no network. It answers {@code You said: <text>},
 * streamed word by word, so tests can check that the whole answer arrives intact and in order. A text
 * {@code approve: <rest>} plays a tool call that waits for the owner's approval, and {@code refuse: <rest>} one
 * the agent declines by itself ({@code FAKE-5}–{@code FAKE-8}). Built into the service under the name
 * {@value #NAME} ({@code FAKE-4}).
 */
public final class FakeAgentAdapter implements AgentAdapter {

    /** The name the owner gives to {@code --agent} for this adapter. */
    public static final String NAME = "fake";

    static final String ANSWER_PREFIX = "You said: ";
    static final String DECLINED_PREFIX = "Declined: ";
    static final String APPROVE = "approve: ";
    static final String REFUSE = "refuse: ";
    static final String ALLOW_OPTION = "allow";
    static final String DECLINE_OPTION = "decline";

    /** Splits before every whitespace character, so the parts joined back give the exact text. */
    private static final Pattern PARTS = Pattern.compile("(?=\\s)");

    /** How a wait for the owner ended besides an option: the answer was stopped, or the session ended. */
    private static final String STOPPED = "\0stop";
    private static final String ENDED = "\0end";

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    /** The wait of one session for the owner; guarded by itself. */
    private static final class Session {
        private String requestId;
        private CompletableFuture<String> choice;
        private boolean answering;
        private boolean stopped;
        private boolean ended;
    }

    @Override
    public SessionStart startSession(String modeId) {
        String sessionId = UUID.randomUUID().toString();
        sessions.put(sessionId, new Session());
        return SessionStart.withoutExternalId(sessionId);
    }

    @Override
    public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
        Session session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Unknown session: " + sessionId);
        }
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException("The message is empty");
        }
        String messageId = UUID.randomUUID().toString();
        listener.accept(new AgentEvent.Start(messageId));
        if (text.startsWith(REFUSE)) {
            String rest = text.substring(REFUSE.length());
            listener.accept(new AgentEvent.ToolCall(messageId, UUID.randomUUID().toString(), ToolKind.EXECUTE, rest,
                    ToolStatus.DECLINED));
            answer(listener, messageId, DECLINED_PREFIX + rest);
            return;
        }
        if (text.startsWith(APPROVE)) {
            askFirst(session, messageId, text.substring(APPROVE.length()), listener);
            return;
        }
        answer(listener, messageId, ANSWER_PREFIX + text);
    }

    /** Reports {@code echo <rest>} as running, asks to run it, and goes on as the owner says ({@code FAKE-5}). */
    private static void askFirst(Session session, String messageId, String rest, Consumer<AgentEvent> listener) {
        String toolId = UUID.randomUUID().toString();
        String requestId = UUID.randomUUID().toString();
        String command = "echo " + rest;
        CompletableFuture<String> choice = new CompletableFuture<>();
        synchronized (session) {
            session.answering = true;
            session.stopped = false;
            session.requestId = requestId;
            session.choice = choice;
            if (session.ended) {
                choice.complete(ENDED);
            }
        }
        try {
            listener.accept(new AgentEvent.ToolCall(messageId, toolId, ToolKind.EXECUTE, command, ToolStatus.RUNNING));
            synchronized (session) {
                // A stop that came before the request was asked stops it at once.
                if (session.stopped) {
                    choice.complete(STOPPED);
                }
            }
            listener.accept(new AgentEvent.ApprovalRequest(messageId, requestId, toolId, ToolKind.EXECUTE,
                    "Run " + command, "The fake agent asks to run: " + command, List.of(
                            new AgentEvent.Option(ALLOW_OPTION, "Allow", OptionKind.ALLOW_ONCE),
                            new AgentEvent.Option(DECLINE_OPTION, "Decline", OptionKind.REJECT_ONCE))));
            // No time limit: the owner may take as long as the connection is open (FAKE-5).
            String chosen = await(choice);
            switch (chosen) {
                case ALLOW_OPTION -> {
                    listener.accept(new AgentEvent.ToolCall(messageId, toolId, ToolKind.EXECUTE, command,
                            ToolStatus.DONE));
                    answer(listener, messageId, ANSWER_PREFIX + rest);
                }
                case DECLINE_OPTION -> {
                    listener.accept(new AgentEvent.ToolCall(messageId, toolId, ToolKind.EXECUTE, command,
                            ToolStatus.DECLINED));
                    answer(listener, messageId, DECLINED_PREFIX + rest);
                }
                default -> {
                    // Stopped, or the session ended (FAKE-7, ADAPTER-14).
                    listener.accept(new AgentEvent.ApprovalClosed(messageId, requestId));
                    listener.accept(new AgentEvent.ToolCall(messageId, toolId, ToolKind.EXECUTE, command,
                            ToolStatus.DECLINED));
                    listener.accept(new AgentEvent.Stopped(messageId));
                }
            }
        } finally {
            synchronized (session) {
                session.answering = false;
                session.requestId = null;
                session.choice = null;
            }
        }
    }

    private static String await(CompletableFuture<String> choice) {
        try {
            return choice.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return STOPPED;
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void answer(Consumer<AgentEvent> listener, String messageId, String text) {
        for (String part : PARTS.split(text)) {
            listener.accept(new AgentEvent.Delta(messageId, part));
        }
        listener.accept(new AgentEvent.End(messageId));
    }

    /** The fake agent runs nothing, so nothing of a repository either ({@code FAKE-4}). */
    @Override
    public boolean executesRepositoryConfiguration() {
        return false;
    }

    /** The owner's choice for the request the session waits on; anything else is ignored. */
    @Override
    public void answer(String sessionId, String requestId, String optionId) {
        Session session = sessions.get(sessionId);
        if (session == null || !(ALLOW_OPTION.equals(optionId) || DECLINE_OPTION.equals(optionId))) {
            return;
        }
        synchronized (session) {
            if (requestId.equals(session.requestId)) {
                session.choice.complete(optionId);
            }
        }
    }

    /** The fake agent can stop an answer ({@code FAKE-7}). */
    @Override
    public boolean canStop() {
        return true;
    }

    /** Stops the wait for the owner, if the session waits; an answer without a request ends by itself at once. */
    @Override
    public void stop(String sessionId) {
        Session session = sessions.get(sessionId);
        if (session == null) {
            return;
        }
        synchronized (session) {
            if (!session.answering) {
                return;
            }
            session.stopped = true;
            session.choice.complete(STOPPED);
        }
    }

    /** Forgets the session and ends the wait for the owner, if any, without waiting for the answer. */
    @Override
    public void endSession(String sessionId) {
        Session session = sessions.remove(sessionId);
        if (session == null) {
            return;
        }
        synchronized (session) {
            session.ended = true;
            if (session.choice != null) {
                session.choice.complete(ENDED);
            }
        }
    }
}
