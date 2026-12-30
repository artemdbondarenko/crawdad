package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolStatus;
import io.github.artemdbondarenko.crawdad.adapter.ChangeOutcome;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.DeleteOutcome;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.PicturesOutcome;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.adapter.SessionForkException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A stand-in for a real agent: no process, no key, no network. It answers {@code You said: <text>}, streamed word by
 * word, so tests can check that the whole answer arrives intact and in order. A text {@code approve: <rest>} plays a
 * tool call that waits for the owner's approval, and {@code refuse: <rest>} one the agent declines by itself
 * ({@code FAKE-5}–{@code FAKE-8}). A text {@code plan: <rest>} asks to go on in another mode ({@code FAKE-10}); the modes
 * change nothing else. A text {@code record: <outcome>} says how the agent's record of the session answers when it is
 * renamed, archived or deleted ({@code FAKE-12}). Pictures it names by their type and size ({@code FAKE-13}). For a
 * text {@code draw: <rest>} it reports a picture it has made, for {@code draw badly: <rest>} one that is none
 * ({@code FAKE-14}). A text {@code recall: <rest>} is answered with the earlier texts, those of a session this one was forked
 * from too, and after {@code fork: fails} the session cannot be forked ({@code FAKE-15}). Built into the service
 * under the name {@value #NAME} ({@code FAKE-4}).
 */
public final class FakeAgentAdapter implements AgentAdapter {

    /** The name the owner gives to {@code --agent} for this adapter. */
    public static final String NAME = "fake";

    static final String ANSWER_PREFIX = "You said: ";
    static final String DECLINED_PREFIX = "Declined: ";
    static final String APPROVE = "approve: ";
    static final String REFUSE = "refuse: ";
    static final String PLAN = "plan: ";
    static final String RECORD = "record: ";
    static final String RECALL = "recall: ";
    static final String RECALLED_PREFIX = "I remember: ";
    static final String DRAW = "draw: ";
    static final String DRAW_BADLY = "draw badly: ";
    static final String DRAWN_PATH = "/fake/picture.png";
    static final String FORK_FAILS = "fork: fails";
    static final String ALLOW_OPTION = "allow";
    static final String DECLINE_OPTION = "decline";
    static final String KEEP_OPTION = "keep";

    /** A PNG of 48 x 36 pixels: a disc. */
    private static final String DRAWN = """
            iVBORw0KGgoAAAANSUhEUgAAADAAAAAkAQMAAAD1iytJAAAABlBMVEX06djSWgrDzGuGAAAARElEQVR42mNgIAGwPwBT9n/A
            VP0/MPX/P4hk/P+/AUgx//9/AKTw//8HGBT///8fiKOwaocaDbUIai3MEVAnQR1IJAAA/jI5B4+6xlkAAAAASUVORK5CYII=""";

    /** The id of the mode, and of the option of a plan that goes on in it. */
    static final String SANDBOX = "sandbox";

    /** The modes of {@code FAKE-9}; it reads no file, so both hide the places of device keys. */
    private static final List<Mode> MODES = List.of(
            new Mode("ask", "Ask", "Runs commands that only read. Asks before anything else.",
                    Set.of(Mode.Unasked.READ_COMMAND), Mode.Decider.OWNER, Mode.Bound.OS_SANDBOX, true, true),
            new Mode(SANDBOX, "Sandbox", "Runs commands without asking, in a sandbox. Asks before anything else.",
                    Set.of(Mode.Unasked.READ_COMMAND, Mode.Unasked.CHANGE_COMMAND), Mode.Decider.OWNER,
                    Mode.Bound.OS_SANDBOX, false, true));

    /** What the owner may write after {@link #RECORD}. */
    private static final Map<String, DeleteOutcome> OUTCOMES = Map.of(
            "deleted", DeleteOutcome.DELETED,
            "gone", DeleteOutcome.GONE,
            "unsupported", DeleteOutcome.UNSUPPORTED,
            "busy", DeleteOutcome.BUSY,
            "failed", DeleteOutcome.FAILED,
            "unknown", DeleteOutcome.UNKNOWN);

    /** Splits before every whitespace character, so the parts joined back give the exact text. */
    private static final Pattern PARTS = Pattern.compile("(?=\\s)");

    /** How a wait for the owner ended besides an option: the answer was stopped, or the session ended. */
    private static final String STOPPED = "\0stop";
    private static final String ENDED = "\0end";

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    /** The records of the sessions by their external ids. */
    private final Map<String, AgentRecord> records = new ConcurrentHashMap<>();
    private final Path workingDirectory;

    /** A fake agent in the current folder. */
    public FakeAgentAdapter() {
        this(Path.of("").toAbsolutePath());
    }

    public FakeAgentAdapter(Path workingDirectory) {
        this.workingDirectory = workingDirectory;
    }

    /** What the fake agent keeps of a session; guarded by itself. */
    private static final class AgentRecord {
        /** How it answers when it is deleted ({@code FAKE-12}). */
        private DeleteOutcome outcome = DeleteOutcome.DELETED;
        /** The texts whose answers have ended, in their order ({@code FAKE-15}). */
        private final List<String> texts;
        private boolean forkFails;

        AgentRecord(List<String> texts) {
            this.texts = new ArrayList<>(texts);
        }

        synchronized DeleteOutcome outcome() {
            return outcome;
        }

        synchronized void answer(DeleteOutcome changed) {
            outcome = changed;
        }

        synchronized void remember(String text) {
            texts.add(text);
        }

        synchronized String recall() {
            return String.join(", ", texts);
        }

        synchronized void failForks() {
            forkFails = true;
        }

        /** The record of a fork; empty when there can be none. */
        synchronized Optional<AgentRecord> fork() {
            return forkFails || outcome == DeleteOutcome.GONE || texts.isEmpty() ? Optional.empty()
                    : Optional.of(new AgentRecord(texts));
        }
    }

    /** The wait of one session for the owner; guarded by itself. */
    private static final class Session {
        private final AgentRecord record;
        private String requestId;
        private Set<String> options;
        private CompletableFuture<String> choice;
        private boolean answering;
        private boolean stopped;
        private boolean ended;
        private List<Picture> pictures = List.of();
        /** The text whose answer is under way, or {@code null}. */
        private String text;

        Session(AgentRecord record) {
            this.record = record;
        }

        /** The answer under way, if any, has ended, in whatever way: a fork made from now on remembers its text. */
        synchronized void turnEnded() {
            if (text != null) {
                record.remember(text);
                text = null;
            }
        }
    }

    @Override
    public List<Mode> modes() {
        return MODES;
    }

    /** The fake agent remembers no answer of the owner, so there is nothing to forget ({@code ADAPTER-36}). */
    @Override
    public void dropSessionGrants(String sessionId) {}

    @Override
    public List<ConfigurationItem> repositoryConfiguration() throws RepositoryConfigurationException {
        return FakeConfiguration.list(workingDirectory);
    }

    @Override
    public SessionStart startSession(String modeId) {
        return start(new AgentRecord(List.of()));
    }

    private SessionStart start(AgentRecord record) {
        String sessionId = UUID.randomUUID().toString();
        String externalId = UUID.randomUUID().toString();
        records.put(externalId, record);
        sessions.put(sessionId, new Session(record));
        return new SessionStart(sessionId, Optional.of(externalId));
    }

    /** The fake agent can fork a session whose record it keeps ({@code FAKE-15}). */
    @Override
    public boolean canForkSessions() {
        return true;
    }

    @Override
    public SessionStart forkSession(String externalId, String modeId) throws SessionForkException {
        return start(Optional.ofNullable(records.get(externalId)).flatMap(AgentRecord::fork)
                .orElseThrow(() -> new SessionForkException("The fake agent cannot fork this session")));
    }

    /** The record is gone after its deletion, and with the service: it is only in memory ({@code FAKE-12}). */
    @Override
    public DeleteOutcome deleteSession(String externalId) {
        DeleteOutcome outcome = outcome(externalId);
        if (outcome == DeleteOutcome.DELETED) {
            records.remove(externalId);
        }
        return outcome;
    }

    private DeleteOutcome outcome(String externalId) {
        AgentRecord record = records.get(externalId);
        return record == null ? DeleteOutcome.GONE : record.outcome();
    }

    @Override
    public ChangeOutcome renameSession(String externalId, String title) {
        return change(externalId);
    }

    @Override
    public ChangeOutcome archiveSession(String externalId) {
        return change(externalId);
    }

    @Override
    public ChangeOutcome unarchiveSession(String externalId) {
        return change(externalId);
    }

    private ChangeOutcome change(String externalId) {
        return switch (outcome(externalId)) {
            case DELETED -> ChangeOutcome.DONE;
            case UNSUPPORTED -> ChangeOutcome.UNSUPPORTED;
            case GONE, BUSY, FAILED, UNKNOWN -> ChangeOutcome.FAILED;
        };
    }

    @Override
    public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
        Session session = known(sessionId);
        List<Picture> pictures;
        synchronized (session) {
            pictures = session.pictures;
            session.pictures = List.of();
        }
        if (text == null || text.isEmpty() && pictures.isEmpty()) {
            throw new IllegalArgumentException("The message is empty");
        }
        synchronized (session) {
            session.text = text;
        }
        try {
            reply(session, text, pictures, event -> {
                if (event instanceof AgentEvent.End || event instanceof AgentEvent.Stopped) {
                    // First, so that whoever hears of the end can fork the session with this text.
                    session.turnEnded();
                }
                listener.accept(event);
            });
        } finally {
            session.turnEnded();
        }
    }

    private static void reply(Session session, String text, List<Picture> pictures, Consumer<AgentEvent> listener) {
        String messageId = UUID.randomUUID().toString();
        listener.accept(new AgentEvent.Start(messageId));
        if (!pictures.isEmpty()) {
            answer(listener, messageId, ANSWER_PREFIX + text + "\nPictures: " + pictures.stream()
                    .map(picture -> picture.type() + " " + picture.content().length + " bytes")
                    .collect(Collectors.joining(", ")));
            return;
        }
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
        if (text.startsWith(PLAN)) {
            plan(session, messageId, text.substring(PLAN.length()), listener);
            return;
        }
        if (text.startsWith(RECALL)) {
            answer(listener, messageId, RECALLED_PREFIX + session.record.recall());
            return;
        }
        if (text.startsWith(DRAW)) {
            draw(listener, messageId, Base64.getMimeDecoder().decode(DRAWN), text.substring(DRAW.length()));
            return;
        }
        if (text.startsWith(DRAW_BADLY)) {
            draw(listener, messageId, "not a picture".getBytes(StandardCharsets.UTF_8),
                    text.substring(DRAW_BADLY.length()));
            return;
        }
        if (text.equals(FORK_FAILS)) {
            session.record.failForks();
        }
        if (text.startsWith(RECORD)) {
            DeleteOutcome outcome = OUTCOMES.get(text.substring(RECORD.length()));
            if (outcome != null) {
                session.record.answer(outcome);
            }
        }
        answer(listener, messageId, ANSWER_PREFIX + text);
    }

    /** Reports a picture, of which there is no file, and answers ({@code FAKE-14}). */
    private static void draw(Consumer<AgentEvent> listener, String messageId, byte[] content, String rest) {
        listener.accept(new AgentEvent.PictureMade(messageId, content, DRAWN_PATH));
        answer(listener, messageId, ANSWER_PREFIX + rest);
    }

    /** The fake agent looks at no picture, but says which ones it got ({@code FAKE-13}). */
    @Override
    public PicturesOutcome givePictures(String sessionId, List<Picture> pictures) {
        Session session = known(sessionId);
        synchronized (session) {
            session.pictures = List.copyOf(pictures);
        }
        return PicturesOutcome.TAKEN;
    }

    private Session known(String sessionId) {
        Session session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("Unknown session: " + sessionId);
        }
        return session;
    }

    /** Reports {@code echo <rest>} as running, asks to run it, and goes on as the owner says ({@code FAKE-5}). */
    private static void askFirst(Session session, String messageId, String rest, Consumer<AgentEvent> listener) {
        String toolId = UUID.randomUUID().toString();
        String command = "echo " + rest;
        String chosen = ask(session, listener,
                new AgentEvent.ToolCall(messageId, toolId, ToolKind.EXECUTE, command, ToolStatus.RUNNING),
                new AgentEvent.ApprovalRequest(messageId, UUID.randomUUID().toString(), toolId, ToolKind.EXECUTE,
                        "Run " + command, "The fake agent asks to run: " + command, List.of(
                                new AgentEvent.Option(ALLOW_OPTION, "Allow", OptionKind.ALLOW_ONCE),
                                new AgentEvent.Option(DECLINE_OPTION, "Decline", OptionKind.REJECT_ONCE))));
        boolean allowed = chosen.equals(ALLOW_OPTION);
        listener.accept(new AgentEvent.ToolCall(messageId, toolId, ToolKind.EXECUTE, command,
                allowed ? ToolStatus.DONE : ToolStatus.DECLINED));
        if (allowed) {
            answer(listener, messageId, ANSWER_PREFIX + rest);
        } else if (chosen.equals(DECLINE_OPTION)) {
            answer(listener, messageId, DECLINED_PREFIX + rest);
        } else {
            // Stopped, or the session ended (FAKE-7, ADAPTER-14).
            listener.accept(new AgentEvent.Stopped(messageId));
        }
    }

    /** Asks to go on in the other mode, reports the change when the owner agrees, and answers ({@code FAKE-10}). */
    private static void plan(Session session, String messageId, String rest, Consumer<AgentEvent> listener) {
        String requestId = UUID.randomUUID().toString();
        String chosen = ask(session, listener, null, new AgentEvent.ApprovalRequest(messageId, requestId, null,
                ToolKind.OTHER, "Go on in Sandbox", "", List.of(
                        new AgentEvent.Option(SANDBOX, "Go on in Sandbox", OptionKind.ALLOW_ONCE, SANDBOX),
                        new AgentEvent.Option(KEEP_OPTION, "Keep the mode", OptionKind.REJECT_ONCE))));
        if (chosen.equals(STOPPED) || chosen.equals(ENDED)) {
            listener.accept(new AgentEvent.Stopped(messageId));
            return;
        }
        if (chosen.equals(SANDBOX)) {
            listener.accept(new AgentEvent.ModeChanged(messageId, requestId, SANDBOX));
        }
        answer(listener, messageId, ANSWER_PREFIX + rest);
    }

    /**
     * Reports {@code before}, if any, and {@code request}, and waits for the owner. Returns the id of the option
     * chosen, or {@link #STOPPED} or {@link #ENDED} once the request is closed without one.
     */
    private static String ask(Session session, Consumer<AgentEvent> listener, AgentEvent.ToolCall before,
            AgentEvent.ApprovalRequest request) {
        CompletableFuture<String> choice = new CompletableFuture<>();
        synchronized (session) {
            session.answering = true;
            session.stopped = false;
            session.requestId = request.requestId();
            session.options = request.options().stream().map(AgentEvent.Option::id).collect(Collectors.toSet());
            session.choice = choice;
            if (session.ended) {
                choice.complete(ENDED);
            }
        }
        try {
            if (before != null) {
                listener.accept(before);
            }
            synchronized (session) {
                // A stop that came before the request was asked stops it at once.
                if (session.stopped) {
                    choice.complete(STOPPED);
                }
            }
            listener.accept(request);
            // No time limit: the owner may take as long as the connection is open (FAKE-5).
            String chosen = await(choice);
            if (chosen.equals(STOPPED) || chosen.equals(ENDED)) {
                listener.accept(new AgentEvent.ApprovalClosed(request.messageId(), request.requestId()));
            }
            return chosen;
        } finally {
            synchronized (session) {
                session.answering = false;
                session.requestId = null;
                session.options = null;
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
        if (session == null) {
            return;
        }
        synchronized (session) {
            if (requestId.equals(session.requestId) && session.options.contains(optionId)) {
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
            session.turnEnded();
            session.ended = true;
            if (session.choice != null) {
                session.choice.complete(ENDED);
            }
        }
    }
}
