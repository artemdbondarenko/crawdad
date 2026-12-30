package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SettingsChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SettingsNewChatModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.session.Chats;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The mode of a chat over the messages of one connection, with the modes of the fake agent. */
class ModeConversationTest {

    private static final Instant AT = Instant.parse("2026-12-19T10:00:00Z");

    private final RecordingAgent agent = new RecordingAgent();
    private final List<ProtocolMessage> sent = new CopyOnWriteArrayList<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private NewChatMode newChats;
    private ProtocolMessage.Error refusal;
    private ClientConnection connection;
    private Chats chats;
    private String session = Endpoints.CHAT;

    /** A connection of a service that works in {@code workdir} and keeps its data in {@code /no/data}. */
    private void open(String workdir) {
        create(workdir);
        connection.open();
        connection.receive(ProtocolCodec.write(new ProtocolMessage.SessionOpen(session)));
    }

    private void create(String workdir) {
        ModePolicy modes = new ModePolicy(agent.modes(), Path.of(workdir), Path.of("/no/data"), Path.of("/no/home"));
        newChats = Endpoints.newChats(modes);
        FolderGate folder = Endpoints.trustedFolder();
        chats = Endpoints.chats(agent, newChats, folder, () -> AT, Runnable::run, session);
        connection = new ClientConnection(chats, newChats, modeId -> {
            asked.add(modeId);
            return Optional.ofNullable(refusal);
        }, folder, Endpoints.device("d1", "laptop"), frame -> sent.add(ProtocolCodec.read(frame)));
    }

    /** Another device was revoked; whether the chat had a free mode to reset. */
    private boolean reset() {
        return chats.deviceRevoked(device -> false, AT) > 0;
    }

    /** The modes the chat was told to be in, one for each change of its summary that changed the mode. */
    private List<String> modesTold() {
        List<String> modes = new ArrayList<>(List.of("ask"));
        sent.stream().filter(SessionChanged.class::isInstance)
                .map(message -> ((SessionChanged) message).summary().modeId())
                .filter(mode -> !mode.equals(modes.getLast())).forEach(modes::add);
        return modes.subList(1, modes.size());
    }

    @Test
    @Tag("MSG-3")
    @Tag("SES-31")
    void serviceReadyListsTheModesWithWhyAFreeOneIsNotAvailable() {
        open("/no");

        assertThat(sent.getFirst()).isEqualTo(new ServiceReady(true, "1.0", List.of(
                new ProtocolMessage.Mode("ask", "Ask", "Runs commands that only read. Asks before anything else.",
                        List.of("read_command"), "owner", "os_sandbox", true, true, true, null),
                new ProtocolMessage.Mode("sandbox", "Sandbox",
                        "Runs commands without asking, in a sandbox. Asks before anything else.",
                        List.of("read_command", "change_command"), "owner", "os_sandbox", false, true,
                        false, "data_directory")), "ask", ((ServiceReady) sent.getFirst()).modeResetId(), true));

        setMode("sandbox");
        say("hi", "ask");

        assertThat(errors()).containsExactly("The mode is not available: sandbox");
        assertThat(agent.turnModes).containsExactly("ask");
    }

    @Test
    @Tag("SES-28")
    @Tag("SES-29")
    @Tag("SES-20")
    void aChangeIsToldAndTheNextTextRunsInItAfterTheGrantsAreDropped() {
        open("/no/work");
        say("first", "ask");
        agent.calls.clear();
        agent.turnModes.clear();

        List<String> logged = logged(() -> setMode("sandbox"));
        say("hi", "sandbox");
        say("again", "sandbox");

        assertThat(sent).contains(new SessionChanged(new ProtocolMessage.SessionSummary(session, session,
                "2026-12-12T10:00:00Z", AT.toString(), "idle", "sandbox", false, false, false)));
        assertThat(agent.calls).containsExactly("drop", "turn", "turn");
        assertThat(agent.turnModes).containsExactly("sandbox", "sandbox");
        assertThat(logged).containsExactly(
                "The mode of session " + session + " changed from ask to sandbox by the owner on laptop");
    }

    @Test
    @Tag("SES-28")
    void settingTheModeTheChatIsInChangesNothing() {
        open("/no/work");
        sent.clear();

        setMode("ask");

        assertThat(sent).isEmpty();
    }

    @Test
    @Tag("SES-29")
    void aTextIsRefusedWhileTheGrantsCannotBeDroppedAndTheNextOneTriesAgain() {
        open("/no/work");
        say("first", "ask");
        agent.turnModes.clear();
        setMode("sandbox");
        agent.dropFails = true;

        say("hi", "sandbox");
        assertThat(errors()).containsExactly("The agent could not change its mode; send the text again");
        assertThat(agent.turnModes).isEmpty();

        agent.dropFails = false;
        say("hi", "sandbox");
        assertThat(agent.turnModes).containsExactly("sandbox");
    }

    @Test
    @Tag("SES-30")
    void aTextThatShowedAnotherModeIsRefused() {
        open("/no/work");
        setMode("sandbox");

        say("hi", "ask");

        assertThat(errors()).containsExactly("The mode of the chat has changed; check it and send the text again");
        assertThat(agent.turnModes).isEmpty();
    }

    @Test
    @Tag("SES-30")
    void aTextThatNamesNoModeIsRefused() {
        open("/no/work");

        connection.receive("{\"type\":\"user.message\",\"session_id\":\"" + session + "\",\"text\":\"hi\"}");

        assertThat(errors()).singleElement().asString().contains("Missing field: mode_id");
        assertThat(agent.turnModes).isEmpty();
    }

    @Test
    @Tag("SES-25")
    void theSeventhChangeInAMinuteIsRefused() {
        open("/no/work");
        for (int change = 0; change < 7; change++) {
            setMode(change % 2 == 0 ? "sandbox" : "ask");
        }

        assertThat(modesTold()).hasSize(6);
        assertThat(errors()).containsExactly("The mode of the chat changes too often; try again in a minute");
    }

    @Test
    @Tag("SES-33")
    void theOwnerLetsTheAgentGoOnInAnotherMode() throws Exception {
        open("/no/work");
        CompletableFuture<Void> turn = CompletableFuture.runAsync(() -> say("plan: go", "ask"));
        AgentApprovalRequest request = await(AgentApprovalRequest.class);
        assertThat(request.options()).containsExactly(
                new ApprovalOption("sandbox", "Go on in Sandbox", "allow_once", "sandbox"),
                new ApprovalOption("keep", "Keep the mode", "reject_once"));

        List<String> logged = logged(() -> answer(request, "sandbox"));
        turn.get(5, TimeUnit.SECONDS);

        assertThat(modesTold()).containsExactly("sandbox");
        assertThat(sent).anyMatch(AgentMessageEnd.class::isInstance);
        assertThat(agent.calls).containsExactly("turn", "answer sandbox");
        // The owner agreed to the change, so the agent is not stopped for it.
        assertThat(agent.stopped.await(200, TimeUnit.MILLISECONDS)).isFalse();
        assertThat(logged).contains("The mode of session " + session
                + " changed from ask to sandbox by the agent, as the owner chose, on laptop");
    }

    @Test
    @Tag("SES-33")
    void anOptionOfTheModeTheChatIsInByNowStillReachesTheAgent() throws Exception {
        open("/no/work");
        CompletableFuture<Void> turn = CompletableFuture.runAsync(() -> say("plan: go", "ask"));
        AgentApprovalRequest request = await(AgentApprovalRequest.class);
        setMode("sandbox");

        answer(request, "sandbox");
        turn.get(5, TimeUnit.SECONDS);

        assertThat(agent.calls).containsExactly("turn", "answer sandbox");
        assertThat(errors()).isEmpty();
    }

    @Test
    @Tag("SES-33")
    void whatTheOwnerAgreedToInOneAnswerDoesNotHoldInTheNext() throws Exception {
        open("/no/work");
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ApprovalRequest("m1", "r1", null, ToolKind.OTHER, "Go on", "", List.of(
                    new AgentEvent.Option("go", "Go on in Sandbox", OptionKind.ALLOW_ONCE, "sandbox"))));
            answer((AgentApprovalRequest) sent.stream().filter(AgentApprovalRequest.class::isInstance).findFirst()
                    .orElseThrow(), "go");
        };
        say("hi", "ask");
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m2"));
            listener.accept(new AgentEvent.ModeChanged("m2", "r1", "sandbox"));
        };

        say("again", "sandbox");

        assertThat(agent.stopped.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @Tag("SES-33")
    void anAgentThatCannotStopLosesItsSessionWhenItChangesItsModeByItself() throws Exception {
        agent.canStop = false;
        open("/no/work");
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ModeChanged("m1", "r1", "sandbox"));
        };

        say("hi", "ask");

        assertThat(agent.ended.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(agent.stopped.getCount()).isEqualTo(1);
    }

    @Test
    @Tag("SES-33")
    void keepingTheModeChangesNothing() throws Exception {
        open("/no/work");
        CompletableFuture<Void> turn = CompletableFuture.runAsync(() -> say("plan: go", "ask"));

        answer(await(AgentApprovalRequest.class), "keep");
        turn.get(5, TimeUnit.SECONDS);

        assertThat(modesTold()).isEmpty();
        assertThat(sent).anyMatch(AgentMessageEnd.class::isInstance);
    }

    @Test
    @Tag("SES-33")
    void anOptionOfAModeThatIsNotAvailableIsNotOffered() throws Exception {
        open("/no");
        CompletableFuture<Void> turn = CompletableFuture.runAsync(() -> say("plan: go", "ask"));

        AgentApprovalRequest request = await(AgentApprovalRequest.class);
        assertThat(request.options()).extracting(ApprovalOption::id).containsExactly("keep");
        answer(request, "sandbox");
        assertThat(errors()).containsExactly("Unknown option: sandbox");

        answer(request, "keep");
        turn.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Tag("SES-33")
    void anOptionChosenPastTheLimitIsNotPassedToTheAgent() throws Exception {
        open("/no/work");
        CompletableFuture<Void> turn = CompletableFuture.runAsync(() -> say("plan: go", "ask"));
        AgentApprovalRequest request = await(AgentApprovalRequest.class);
        for (int change = 0; change < 6; change++) {
            setMode(change % 2 == 0 ? "sandbox" : "ask");
        }

        answer(request, "sandbox");

        assertThat(errors()).containsExactly("The mode of the chat changes too often; try again in a minute");
        assertThat(agent.calls).containsExactly("turn");
        // The request is still open for the other option.
        answer(request, "keep");
        turn.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Tag("SES-33")
    @Tag("ADAPTER-37")
    void anAgentThatChangesItsModeByItselfIsStopped() throws Exception {
        open("/no/work");
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ModeChanged("m1", "r1", "sandbox"));
        };

        say("hi", "ask");

        assertThat(agent.stopped.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(modesTold()).isEmpty();
    }

    @Test
    @Tag("SES-33")
    void aRequestWithNoOptionTheOwnerMayChooseStopsTheAnswer() throws Exception {
        open("/no");
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ApprovalRequest("m1", "r1", null, ToolKind.OTHER, "Go on", "", List.of(
                    new AgentEvent.Option("sandbox", "Go on in Sandbox", OptionKind.ALLOW_ONCE, "sandbox"))));
        };

        say("hi", "ask");

        assertThat(agent.stopped.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(sent).noneMatch(AgentApprovalRequest.class::isInstance);
    }

    @Test
    @Tag("SES-27")
    void aChatStartsInTheModeOfANewChat() throws Exception {
        create("/no/work");
        // Nothing to tell before the connection has read the setting.
        connection.settingsChanged("sandbox", "r2");
        assertThat(sent).isEmpty();
        newChats.set("sandbox", "d1");

        connection.open();
        connection.receive(ProtocolCodec.write(new UserMessage(null, "draft", "hi", "ask")));
        assertThat(sent.getLast()).isEqualTo(new ProtocolMessage.Error(null, "draft",
                ErrorCode.NEW_CHAT_MODE_CHANGED,
                        "The mode of new chats has changed; check it and send the text again"));
        connection.receive(ProtocolCodec.write(new UserMessage(null, "draft", "hi", "sandbox")));

        assertThat(((ServiceReady) sent.getFirst()).newChatMode()).isEqualTo("sandbox");
        assertThat(agent.startModes).containsExactly("sandbox");
        assertThat(agent.turnModes).containsExactly("sandbox");
        assertThat(agent.calls).containsExactly("turn");
    }

    @Test
    @Tag("SES-34")
    void theModeOfANewChatIsSetWithoutTouchingTheChat() {
        open("/no/work");
        sent.clear();

        connection.receive(ProtocolCodec.write(new SettingsNewChatModeSet("sandbox")));
        assertThat(asked).containsExactly("sandbox");
        assertThat(sent).isEmpty();
        refusal = new ProtocolMessage.Error(null, ErrorCode.MODE_UNAVAILABLE, "no");
        connection.receive(ProtocolCodec.write(new SettingsNewChatModeSet("sandbox")));
        connection.settingsChanged("sandbox", "r2");

        assertThat(sent).containsExactly(refusal, new SettingsChanged("sandbox", "r2"));
        say("hi", "ask");
        assertThat(agent.turnModes).containsExactly("ask");
    }

    @Test
    @Tag("SES-35")
    void aResetTakesTheFreeModeBackAndStopsTheAnswer() throws Exception {
        open("/no/work");
        assertThat(reset()).isFalse();
        setMode("sandbox");
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            assertThat(reset()).isTrue();
        };

        say("hi", "sandbox");

        assertThat(agent.stopped.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(modesTold()).containsExactly("sandbox", "ask");
        // A text that was on its way in the free mode does not run.
        say("again", "sandbox");
        assertThat(errors()).containsExactly("The mode of the chat has changed; check it and send the text again");
        assertThat(agent.turnModes).containsExactly("sandbox");
    }

    @Test
    @Tag("SES-35")
    void aResetBeforeTheAgentHasAnAnswerToStopStopsItOnceItStarts() throws Exception {
        open("/no/work");
        setMode("sandbox");
        agent.script = listener -> {
            reset();
            awaitStops(1);
            listener.accept(new AgentEvent.Start("m1"));
        };
        say("hi", "sandbox");
        awaitStops(2);

        agent.script = listener -> listener.accept(new AgentEvent.Start("m2"));
        say("again", "ask");
        Thread.sleep(100);
        assertThat(agent.stops).hasValue(2);
    }

    @Test
    @Tag("SES-35")
    void aResetWithNoAnswerUnderWayStopsNothing() throws Exception {
        open("/no/work");
        setMode("sandbox");

        assertThat(reset()).isTrue();
        assertThat(agent.stopped.await(100, TimeUnit.MILLISECONDS)).isFalse();

        setMode("sandbox");
        connection.end();
        sent.clear();
        assertThat(reset()).isTrue();
        connection.settingsChanged("ask", "r2");
        assertThat(sent).isEmpty();
    }

    @Test
    @Tag("SES-35")
    @Tag("SES-30")
    void aResetWhileTheSessionStartsKeepsTheTextFromTheAgent() {
        open("/no/work");
        setMode("sandbox");
        agent.whileStarting = this::reset;

        say("hi", "sandbox");

        assertThat(modesTold()).containsExactly("sandbox", "ask");
        assertThat(errors()).containsExactly("The mode of the chat has changed; check it and send the text again");
        assertThat(agent.turnModes).isEmpty();
    }

    private void awaitStops(int count) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (agent.stops.get() < count) {
            assertThat(System.nanoTime()).as("waiting for stop " + count).isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private void setMode(String modeId) {
        connection.receive(ProtocolCodec.write(new SessionModeSet(session, modeId)));
    }

    private void say(String text, String modeId) {
        connection.receive(ProtocolCodec.write(new UserMessage(session, null, text, modeId)));
    }

    private void answer(AgentApprovalRequest request, String option) {
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(session, request.requestId(), option)));
    }

    private List<String> errors() {
        return sent.stream().filter(ProtocolMessage.Error.class::isInstance)
                .map(message -> ((ProtocolMessage.Error) message).message()).toList();
    }

    private <T extends ProtocolMessage> T await(Class<T> type) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            for (ProtocolMessage message : sent) {
                if (type.isInstance(message)) {
                    return type.cast(message);
                }
            }
            assertThat(System.nanoTime()).as("waiting for " + type.getSimpleName()).isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private static List<String> logged(Runnable action) {
        List<String> lines = new CopyOnWriteArrayList<>();
        Handler collect = new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(new SimpleFormatter().formatMessage(record));
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger log = Logger.getLogger("io.github.artemdbondarenko.crawdad.service.session.Chat");
        log.addHandler(collect);
        try {
            action.run();
        } finally {
            log.removeHandler(collect);
        }
        return lines;
    }

    /** The fake agent, or {@link #script} in its place; remembers the turns, the drops and the stops. */
    private static final class RecordingAgent implements AgentAdapter {

        private final FakeAgentAdapter fake = new FakeAgentAdapter();
        final List<String> calls = new CopyOnWriteArrayList<>();
        final List<String> turnModes = new CopyOnWriteArrayList<>();
        final CountDownLatch stopped = new CountDownLatch(1);
        volatile Consumer<Consumer<AgentEvent>> script;
        final List<String> startModes = new CopyOnWriteArrayList<>();
        final AtomicInteger stops = new AtomicInteger();
        volatile Runnable whileStarting = () -> {};
        volatile boolean dropFails;
        volatile boolean canStop = true;
        final CountDownLatch ended = new CountDownLatch(1);

        @Override
        public List<Mode> modes() {
            return fake.modes();
        }

        @Override
        public SessionStart startSession(String modeId) {
            startModes.add(modeId);
            whileStarting.run();
            return fake.startSession(modeId);
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            calls.add("turn");
            turnModes.add(modeId);
            if (script != null) {
                script.accept(listener);
                return;
            }
            fake.sendMessage(sessionId, text, modeId, listener);
        }

        @Override
        public void dropSessionGrants(String sessionId) {
            if (dropFails) {
                throw new IllegalStateException("cannot drop");
            }
            calls.add("drop");
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            calls.add("answer " + optionId);
            fake.answer(sessionId, requestId, optionId);
        }

        @Override
        public boolean canStop() {
            return canStop;
        }

        @Override
        public void stop(String sessionId) {
            stops.incrementAndGet();
            stopped.countDown();
            fake.stop(sessionId);
        }

        @Override
        public void endSession(String sessionId) {
            ended.countDown();
            fake.endSession(sessionId);
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }
    }
}
