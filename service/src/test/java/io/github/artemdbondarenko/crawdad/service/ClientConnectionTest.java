package io.github.artemdbondarenko.crawdad.service;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolStatus;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalClosed;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageDelta;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStopped;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentTool;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TurnStop;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.changes.Changes;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ClientConnectionTest {

    private static final String SESSION = Endpoints.CHAT;
    /** The id of the live session of the agent, which no client may see. */
    private static final String LIVE = "live-1";

    private static final int MAX_FRAME_BYTES = 64 * 1024;
    private static final String CUT_NOTICE = "\n[The rest of the details was cut.]";

    private static final List<AgentEvent.Option> ALLOW_OR_DECLINE = List.of(
            new AgentEvent.Option("allow", "Allow", OptionKind.ALLOW_ONCE),
            new AgentEvent.Option("decline", "Decline", OptionKind.REJECT_ONCE));

    private static final String CHAT_LOG = "io.github.artemdbondarenko.crawdad.service.session.Chat";

    private final StubAdapter adapter = new StubAdapter();
    private final List<String> sent = new CopyOnWriteArrayList<>();
    private ClientConnection connection;

    /** Opens the connection; {@code canStop} is what the adapter says about stopping. */
    private void open(boolean canStop) {
        adapter.canStop = canStop;
        NewChatMode newChats = Endpoints.safeModes(adapter);
        FolderGate folder = Endpoints.trustedFolder();
        connection = new ClientConnection(Endpoints.chats(adapter, newChats, folder, InstantSource.system(),
                Runnable::run, SESSION), newChats, modeId -> Optional.empty(), folder,
                Endpoints.device("d1", "laptop"), sent::add);
        connection.open();
        connection.receive(ProtocolCodec.write(new ProtocolMessage.SessionOpen(SESSION)));
    }

    @Test
    @Tag("MSG-3")
    void isToldWhatTheServiceCanAndStartsNoSession() {
        open(false);

        assertThat(adapter.sessionsStarted).isZero();
        ProtocolMessage.Mode asSetUp = new ProtocolMessage.Mode("default", "As the agent is set up",
                "Crawdad does not know what the agent does without asking.", null, null, null, false, false, true, null);
        ServiceReady ready = (ServiceReady) received().getFirst();
        assertThat(ready).isEqualTo(
                new ServiceReady(false, "1.0", List.of(asSetUp), "default", ready.modeResetId(), true));
    }

    @Test
    @Tag("MSG-3")
    @Tag("ADAPTER-46")
    void whetherAModeHidesTheDeviceKeysIsTold() {
        Mode sandbox = new Mode("sandbox", "Sandbox", "d", Set.of(Mode.Unasked.CHANGE_COMMAND), Mode.Decider.OWNER,
                Mode.Bound.OS_SANDBOX, false);
        adapter.modes = List.of(new Mode("ask", "Ask", "d", Set.of(), Mode.Decider.OWNER, Mode.Bound.OS_SANDBOX, true),
                sandbox);
        open(false);

        ServiceReady ready = (ServiceReady) received().getFirst();
        assertThat(ready.modes()).extracting(ProtocolMessage.Mode::hidesPaths).containsExactly(false, false);
        assertThat(ready.modes().get(0).available()).isTrue();
    }

    @Test
    @Tag("ADAPTER-35")
    void theSessionAndEveryTextGetTheSafeMode() {
        adapter.modes = List.of(
                new Mode("free", "Free", "d", Set.of(Mode.Unasked.EDIT), Mode.Decider.OWNER, Mode.Bound.NONE, false),
                new Mode("ask", "Ask", "d", Set.of(), Mode.Decider.OWNER, Mode.Bound.OS_SANDBOX, true));
        open(false);
        say("one");
        say("two");

        assertThat(adapter.modesGiven).containsExactly("ask", "ask", "ask");
    }

    @Test
    @Tag("ADAPTER-38")
    void anAdapterWithoutModesGetsTheOneOfItsSetUp() {
        open(false);
        say("one");

        assertThat(adapter.modesGiven).containsExactly("default", "default");
    }

    @Test
    @Tag("MSG-3")
    @Tag("MSG-18")
    void tellsTheClientThatTheAgentCanStop() {
        open(true);

        assertThat(((ServiceReady) received().getFirst()).canStop()).isTrue();
    }

    @Test
    @Tag("MSG-3")
    @Tag("MSG-4")
    @Tag("MSG-6")
    void forwardsTheAgentAnswerInOrder() {
        open(false);
        sent.clear();

        say("hi there");

        assertThat(adapter.texts).containsExactly("hi there");
        assertThat(received()).containsExactly(
                new AgentMessageStart(SESSION, "m1"),
                new AgentMessageDelta(SESSION, "m1", "part one"),
                new AgentMessageDelta(SESSION, "m1", " part two"),
                new AgentMessageEnd(SESSION, "m1"));
    }

    @Test
    @Tag("MSG-15")
    @Tag("MSG-16")
    @Tag("MSG-17")
    @Tag("MSG-20")
    void passesTheOwnersChoiceToTheAgentWhileItWaits() throws Exception {
        // S-MSG-5: the agent asks, waits for the owner, and goes on once allowed.
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m2"));
            listener.accept(new AgentEvent.ToolCall("m2", "t1", ToolKind.EXECUTE, "echo hello", ToolStatus.RUNNING));
            listener.accept(new AgentEvent.ApprovalRequest("m2", "r1", "t1", ToolKind.EXECUTE, "Run echo hello",
                    "The fake agent asks to run: echo hello", ALLOW_OR_DECLINE));
            String call = calls.poll(5, SECONDS);
            boolean allowed = call.equals("answer r1 allow");
            listener.accept(new AgentEvent.ToolCall("m2", "t1", ToolKind.EXECUTE, "echo hello",
                    allowed ? ToolStatus.DONE : ToolStatus.DECLINED));
            listener.accept(new AgentEvent.Delta("m2", allowed ? "You said: hello" : "Declined: hello"));
            listener.accept(new AgentEvent.End("m2"));
        };
        sent.clear();

        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalRequest.class);
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        turn.get(5, SECONDS);

        assertThat(adapter.answers).containsExactly("answer r1 allow");
        assertThat(received()).containsExactly(
                new AgentMessageStart(SESSION, "m2"),
                new AgentTool(SESSION, "m2", "t1", "execute", "echo hello", "running"),
                new AgentApprovalRequest(SESSION, "m2", "r1", "t1", "execute", "Run echo hello",
                        "The fake agent asks to run: echo hello", List.of(
                                new ApprovalOption("allow", "Allow", "allow_once"),
                                new ApprovalOption("decline", "Decline", "reject_once"))),
                new AgentTool(SESSION, "m2", "t1", "execute", "echo hello", "done"),
                new AgentMessageDelta(SESSION, "m2", "You said: hello"),
                new AgentMessageEnd(SESSION, "m2"));
        // The frame on the wire is the one of the contract, option order included.
        assertThat(frames().get(2)).isEqualTo("{\"type\":\"agent.approval.request\",\"session_id\":\"" + SESSION + "\","
                + "\"message_id\":\"m2\",\"request_id\":\"r1\",\"tool_id\":\"t1\",\"kind\":\"execute\","
                + "\"title\":\"Run echo hello\",\"details\":\"The fake agent asks to run: echo hello\","
                + "\"options\":[{\"id\":\"allow\",\"label\":\"Allow\",\"kind\":\"allow_once\"},"
                + "{\"id\":\"decline\",\"label\":\"Decline\",\"kind\":\"reject_once\"}]}");
    }

    @Test
    @Tag("MSG-17")
    void passesADeclineToTheAgent() throws Exception {
        // S-MSG-6.
        open(false);
        adapter.script = waitingRequest(ALLOW_OR_DECLINE);
        CompletableFuture<Void> turn = sayInBackground("approve: rm -rf build");
        awaitSent(AgentApprovalRequest.class);

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "decline")));
        turn.get(5, SECONDS);

        assertThat(adapter.answers).containsExactly("answer r1 decline");
    }

    @Test
    @Tag("MSG-17")
    void ignoresASecondAnswerToTheSameRequest() throws Exception {
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", ALLOW_OR_DECLINE));
            calls.poll(5, SECONDS);
            // The answer is under way when the owner presses again.
            calls.poll(200, MILLISECONDS);
            listener.accept(new AgentEvent.End("m1"));
        };
        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalRequest.class);

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "decline")));
        turn.get(5, SECONDS);

        assertThat(adapter.answers).containsExactly("answer r1 allow");
        assertThat(errorsAmong(received())).isEmpty();
    }

    @Test
    @Tag("MSG-8")
    @Tag("MSG-17")
    void ignoresAnAnswerAfterTheAnswerEndedAndRejectsAnUnknownRequest() {
        // S-MSG-9: r1 was shown and its answer ended without the owner's choice.
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", ALLOW_OR_DECLINE));
            listener.accept(new AgentEvent.End("m1"));
        };
        say("approve: hello");
        sent.clear();

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));

        assertThat(received()).isEmpty();
        assertThat(adapter.answers).isEmpty();

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r9", "allow")));

        assertThat(errors()).containsExactly("Unknown request: r9");
        assertThat(adapter.answers).isEmpty();
        adapter.script = null;
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-17")
    void ignoresAnAnswerToARequestTheAgentClosed() throws Exception {
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", ALLOW_OR_DECLINE));
            listener.accept(new AgentEvent.ApprovalClosed("m1", "r1"));
            // The answer goes on: the request is closed, not the answer.
            calls.poll(200, MILLISECONDS);
            listener.accept(new AgentEvent.End("m1"));
        };
        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalClosed.class);

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        turn.get(5, SECONDS);

        assertThat(adapter.answers).isEmpty();
        assertThat(received()).contains(new AgentApprovalClosed(SESSION, "m1", "r1"));
        assertThat(errorsAmong(received())).isEmpty();
    }

    @Test
    @Tag("MSG-8")
    @Tag("MSG-17")
    void rejectsAnOptionTheRequestDoesNotHave() throws Exception {
        open(false);
        adapter.script = waitingRequest(ALLOW_OR_DECLINE);
        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalRequest.class);
        sent.clear();

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow_always")));

        assertThat(errors()).containsExactly("Unknown option: allow_always");
        assertThat(adapter.answers).isEmpty();

        // The request is still open: a right option still gets through.
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        turn.get(5, SECONDS);
        assertThat(adapter.answers).containsExactly("answer r1 allow");
    }

    @Test
    @Tag("MSG-3")
    @Tag("MSG-8")
    void doesNotLetAnotherSessionAnswer() throws Exception {
        open(false);
        adapter.script = waitingRequest(ALLOW_OR_DECLINE);
        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalRequest.class);
        sent.clear();

        connection.receive(ProtocolCodec.write(new ApprovalAnswer("session-2", "r1", "allow")));

        assertThat(received()).containsExactly(new ProtocolMessage.Error("session-2", ErrorCode.UNKNOWN_CHAT,
                "Unknown session: session-2"));
        assertThat(adapter.answers).isEmpty();
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        turn.get(5, SECONDS);
    }

    @Test
    @Tag("MSG-18")
    @Tag("MSG-20")
    void stopsTheAnswerUnderWay() throws Exception {
        // S-MSG-7: the adapter closes the request, declines the call and ends the answer as stopped.
        open(true);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m2"));
            listener.accept(new AgentEvent.ToolCall("m2", "t1", ToolKind.EXECUTE, "echo hello", ToolStatus.RUNNING));
            listener.accept(request("r1", ALLOW_OR_DECLINE));
            assertThat(calls.poll(5, SECONDS)).isEqualTo("stop");
            listener.accept(new AgentEvent.ApprovalClosed("m2", "r1"));
            listener.accept(new AgentEvent.ToolCall("m2", "t1", ToolKind.EXECUTE, "echo hello", ToolStatus.DECLINED));
            listener.accept(new AgentEvent.Stopped("m2"));
        };
        sent.clear();
        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalRequest.class);

        connection.receive(ProtocolCodec.write(new TurnStop(SESSION)));
        turn.get(5, SECONDS);

        assertThat(adapter.stops).isEqualTo(1);
        assertThat(received()).endsWith(
                new AgentApprovalClosed(SESSION, "m2", "r1"),
                new AgentTool(SESSION, "m2", "t1", "execute", "echo hello", "declined"),
                new AgentMessageStopped(SESSION, "m2"));
        assertThat(errorsAmong(received())).isEmpty();

        // The stopped answer closed its request; the next text gets an answer.
        sent.clear();
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        assertThat(received()).isEmpty();
        adapter.script = null;
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-18")
    void ignoresAStopWhenNoAnswerIsUnderWay() {
        open(true);
        say("hi");
        sent.clear();

        connection.receive(ProtocolCodec.write(new TurnStop(SESSION)));

        assertThat(received()).isEmpty();
        assertThat(adapter.stops).isZero();
    }

    @Test
    @Tag("MSG-18")
    void rejectsAStopWhenTheAgentCannotStop() {
        open(false);
        sent.clear();

        connection.receive(ProtocolCodec.write(new TurnStop(SESSION)));

        assertThat(errors()).containsExactly("The agent cannot stop an answer");
        assertThat(adapter.stops).isZero();
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-1")
    @Tag("MSG-16")
    void cutsDetailsThatDoNotFitOneFrame() {
        open(false);
        // 100 KiB of details, with characters of two, three and four bytes in UTF-8 and one escaped in JSON.
        String unit = "ab\"я€😀\n";
        String details = unit.repeat(100 * 1024 / unit.getBytes(StandardCharsets.UTF_8).length + 1);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ApprovalRequest("m1", "r1", null, ToolKind.EDIT, "Change a file",
                    details, ALLOW_OR_DECLINE));
            listener.accept(new AgentEvent.End("m1"));
        };
        sent.clear();

        say("approve: big");

        String frame = frames().get(1);
        assertThat(frame.getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(MAX_FRAME_BYTES)
                // Cut as little as it takes: one more character would not fit.
                .isGreaterThan(MAX_FRAME_BYTES - 8);
        AgentApprovalRequest request = (AgentApprovalRequest) ProtocolCodec.read(frame);
        assertThat(request.details()).endsWith(CUT_NOTICE);
        String kept = request.details().substring(0, request.details().length() - CUT_NOTICE.length());
        assertThat(details).startsWith(kept);
        assertThat(kept).isNotEmpty();
        // Not cut inside a character: the last kept char is not half of a pair.
        assertThat(Character.isHighSurrogate(kept.charAt(kept.length() - 1))).isFalse();
        assertThat(request.toolId()).isNull();
        assertThat(request.options()).hasSize(2);
    }

    @Test
    @Tag("MSG-16")
    void leavesDetailsThatFitAsTheyAre() {
        open(false);
        String details = "x".repeat(60 * 1024);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", details, ALLOW_OR_DECLINE));
            listener.accept(new AgentEvent.End("m1"));
        };
        sent.clear();

        say("approve: fits");

        assertThat(((AgentApprovalRequest) received().get(1)).details()).isEqualTo(details);
    }

    @Test
    @Tag("MSG-16")
    void passesEveryOptionInTheAgentsOrder() {
        open(false);
        List<AgentEvent.Option> options = List.of(
                new AgentEvent.Option("decline", "No", OptionKind.REJECT_ONCE),
                new AgentEvent.Option("session", "Yes, for this session", OptionKind.ALLOW_ALWAYS),
                new AgentEvent.Option("accept", "Yes", OptionKind.ALLOW_ONCE),
                new AgentEvent.Option("cancel", "No, and stop", OptionKind.REJECT_ALWAYS));
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", options));
            listener.accept(new AgentEvent.End("m1"));
        };
        sent.clear();

        say("approve: hello");

        assertThat(((AgentApprovalRequest) received().get(1)).options()).containsExactly(
                new ApprovalOption("decline", "No", "reject_once"),
                new ApprovalOption("session", "Yes, for this session", "allow_always"),
                new ApprovalOption("accept", "Yes", "allow_once"),
                new ApprovalOption("cancel", "No, and stop", "reject_always"));
    }

    @Test
    @Tag("MSG-15")
    @Tag("MSG-21")
    void reportsEveryToolKindAndStatus() {
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            for (ToolKind kind : ToolKind.values()) {
                listener.accept(new AgentEvent.ToolCall("m1", kind.name(), kind, "title", ToolStatus.RUNNING));
            }
            for (ToolStatus status : ToolStatus.values()) {
                listener.accept(new AgentEvent.ToolCall("m1", "t", ToolKind.OTHER, "title", status));
            }
            listener.accept(new AgentEvent.End("m1"));
        };
        sent.clear();

        say("tools");

        List<AgentTool> tools = received().stream()
                .filter(AgentTool.class::isInstance).map(AgentTool.class::cast).toList();
        assertThat(tools).extracting(AgentTool::kind).startsWith(
                "read", "edit", "delete", "move", "search", "execute", "think", "fetch", "other");
        assertThat(tools).extracting(AgentTool::status).endsWith("running", "done", "failed", "declined");
    }

    @Test
    @Tag("MSG-8")
    void reportsBrokenJsonAndKeepsWorking() {
        open(false);
        sent.clear();

        connection.receive("{not json");

        assertThat(received()).containsExactly(new ProtocolMessage.Error(null, ErrorCode.INVALID_MESSAGE,
                "Not a protocol message"));
        assertThat(adapter.texts).isEmpty();
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-7")
    @Tag("MSG-8")
    void reportsAnUnknownTypeAndKeepsWorking() {
        open(false);
        sent.clear();

        connection.receive("{\"type\":\"user.shout\",\"session_id\":\"" + SESSION + "\"}");

        assertThat(errors()).containsExactly("Unknown message type: user.shout");
        assertThat(adapter.texts).isEmpty();
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("PIC-13")
    @Tag("MSG-8")
    void aPictureThatIsNotThereStartsNoTurnAndNoChat() {
        open(false);
        sent.clear();
        List<String> pictures = List.of("8f1c0a7be2d94c35a6107f3e5b2c9de2");

        connection.receive(ProtocolCodec.write(new UserMessage(SESSION, null, "look", "default", pictures)));
        connection.receive(ProtocolCodec.write(new UserMessage(null, "d1", "", "default", pictures)));

        assertThat(received()).containsExactly(
                new ProtocolMessage.Error(SESSION, null, ErrorCode.PICTURE_GONE, "A picture of the message is not there"),
                new ProtocolMessage.Error(null, "d1", ErrorCode.PICTURE_GONE, "A picture of the message is not there"));
        assertThat(adapter.texts).isEmpty();
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-8")
    void reportsAMessageOfAnotherSessionAndKeepsWorking() {
        open(false);
        sent.clear();

        connection.receive(ProtocolCodec.write(new UserMessage("session-2", "hi", "default")));

        assertThat(received()).containsExactly(new ProtocolMessage.Error("session-2", ErrorCode.UNKNOWN_CHAT,
                "Unknown session: session-2"));
        assertThat(adapter.texts).isEmpty();
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-23")
    void anAnswerToConfirmCountsOnlyForARequestThisConnectionWasSent() {
        List<String> answers = new CopyOnWriteArrayList<>();
        NewChatMode newChats = Endpoints.safeModes(adapter);
        FolderGate folder = Endpoints.trustedFolder();
        connection = new ClientConnection(Endpoints.chats(adapter, newChats, folder, InstantSource.system(),
                Runnable::run, SESSION), newChats, modeId -> Optional.empty(), folder,
                Endpoints.device("d1", "laptop"), sent::add, (device, requestId, confirm) -> {
                    answers.add(device.name() + " " + requestId + " " + confirm);
                    return !requestId.equals("closed");
                }, Changes.none());
        connection.open();
        connection.send(new ProtocolMessage.PairingRequest("p1", "phone", "100.64.0.7", null, "KXRT", 281));
        connection.send(new ProtocolMessage.PairingRequest("closed", "tablet", "100.64.0.8", null, "QWPZ", 100));
        sent.clear();

        connection.receive(ProtocolCodec.write(new ProtocolMessage.PairingAnswer("p2", true)));
        connection.receive(ProtocolCodec.write(new ProtocolMessage.PairingAnswer("closed", false)));
        connection.receive(ProtocolCodec.write(new ProtocolMessage.PairingAnswer("p1", true)));

        // A request it was never sent goes no further; one that is closed is told so.
        assertThat(answers).containsExactly("laptop closed false", "laptop p1 true");
        assertThat(received()).containsExactly(
                new ProtocolMessage.Error(null, ErrorCode.PAIRING_REQUEST_CLOSED,
                        "The request to confirm a new device is closed"),
                new ProtocolMessage.Error(null, ErrorCode.PAIRING_REQUEST_CLOSED,
                        "The request to confirm a new device is closed"));
    }

    @Test
    @Tag("MSG-8")
    void reportsAMessageOnlyTheServiceMaySend() {
        open(true);
        sent.clear();

        connection.receive(ProtocolCodec.write(new AgentMessageEnd(SESSION, "m1")));
        connection.receive(ProtocolCodec.write(new AgentApprovalClosed(SESSION, "m1", "r1")));

        assertThat(errors()).containsExactly("Only the service sends this message",
                "Only the service sends this message");
        assertThat(adapter.texts).isEmpty();
    }

    @Test
    @Tag("MSG-9")
    @Tag("LOG-2")
    void reportsAFailingAgentWithoutItsDetailsAndKeepsWorking() {
        open(false);
        IllegalStateException failure = new IllegalStateException("internal detail");
        adapter.failure = failure;
        sent.clear();
        List<LogRecord> logged = new CopyOnWriteArrayList<>();
        Handler collect = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger log = Logger.getLogger(CHAT_LOG);
        log.addHandler(collect);
        try {
            say("hi");
        } finally {
            log.removeHandler(collect);
        }

        // The client learns only that the agent failed; the cause goes to the service log.
        assertThat(errors()).containsExactly("The agent could not answer");
        assertThat(sent).noneMatch(frame -> frame.contains("internal detail"));
        assertThat(logged).anySatisfy(record -> assertThat(record.getThrown()).isSameAs(failure));
        adapter.failure = null;
        assertNextMessageIsHandled();
    }

    @Test
    @Tag("MSG-17")
    void closesTheRequestsOfAFailedAnswer() {
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", ALLOW_OR_DECLINE));
            throw new IllegalStateException("gone");
        };
        say("approve: hello");
        sent.clear();

        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));

        assertThat(received()).isEmpty();
        assertThat(adapter.answers).isEmpty();
    }

    @Test
    @Tag("LOG-8")
    @Tag("MSG-17")
    void logsTheOwnersAnswerWithoutTheContentOfTheRequest() throws Exception {
        // S-MSG-5; the title, details, labels and tool title are unique strings that must not reach the log.
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.EXECUTE, "secret-tool-title",
                    ToolStatus.RUNNING));
            listener.accept(new AgentEvent.ApprovalRequest("m1", "r1", "t1", ToolKind.EXECUTE, "secret-title",
                    "secret-details", List.of(
                            new AgentEvent.Option("allow", "secret-label-allow", OptionKind.ALLOW_ONCE),
                            new AgentEvent.Option("decline", "secret-label-decline", OptionKind.REJECT_ONCE))));
            calls.poll(5, SECONDS);
            // Declined after the owner's answer: that decline was asked, so it is not logged again.
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.EXECUTE, "secret-tool-title",
                    ToolStatus.DECLINED));
            listener.accept(new AgentEvent.End("m1"));
        };

        List<String> logged = logged(() -> {
            CompletableFuture<Void> turn = sayInBackground("approve: hello");
            try {
                awaitSent(AgentApprovalRequest.class);
                connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "decline")));
                turn.get(5, SECONDS);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });

        assertThat(logged).containsExactly(
                "The owner answered a request in session " + SESSION + ": kind execute, option decline (reject_once)");
    }

    @Test
    @Tag("LOG-8")
    @Tag("MSG-21")
    void logsAToolCallDeclinedWithoutAsking() {
        // S-MSG-8.
        open(false);
        adapter.script = (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.FETCH, "curl secret.example.com",
                    ToolStatus.DECLINED));
            listener.accept(new AgentEvent.ToolCall("m1", "t2", ToolKind.READ, "secret-path", ToolStatus.DONE));
            listener.accept(new AgentEvent.End("m1"));
        };

        List<String> logged = logged(() -> say("refuse: curl secret.example.com"));

        assertThat(logged).containsExactly(
                "The agent declined a tool call without asking in session " + SESSION + ": kind fetch");
        assertThat(received()).contains(
                new AgentTool(SESSION, "m1", "t1", "fetch", "curl secret.example.com", "declined"));
    }

    @Test
    @Tag("LOG-8")
    void logsNothingForARejectedAnswer() throws Exception {
        open(false);
        adapter.script = waitingRequest(ALLOW_OR_DECLINE);
        CompletableFuture<Void> turn = sayInBackground("approve: hello");
        awaitSent(AgentApprovalRequest.class);

        List<String> logged = logged(() -> {
            connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "nope")));
            connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r9", "allow")));
        });

        assertThat(logged).isEmpty();
        connection.receive(ProtocolCodec.write(new ApprovalAnswer(SESSION, "r1", "allow")));
        turn.get(5, SECONDS);
    }

    /**
     * The INFO and higher lines {@code action} writes to the log of the chat, as formatted for the log, without those
     * of its live session, which {@code ChatsTest} checks.
     */
    private static List<String> logged(Runnable action) {
        List<String> lines = new CopyOnWriteArrayList<>();
        java.util.logging.Formatter format = new java.util.logging.SimpleFormatter();
        Handler collect = new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(format.formatMessage(record));
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger log = Logger.getLogger(CHAT_LOG);
        log.addHandler(collect);
        try {
            action.run();
        } finally {
            log.removeHandler(collect);
        }
        return lines.stream().filter(line -> !line.startsWith("A new session is started for chat ")
                && !line.startsWith("The agent does not remember chat ")).toList();
    }

    private void say(String text) {
        String mode = adapter.modes.isEmpty() ? "default" : "ask";
        connection.receive(ProtocolCodec.write(new UserMessage(SESSION, text, mode)));
    }

    /** Sends a text on another thread, as the conversation thread of the server does. */
    private CompletableFuture<Void> sayInBackground(String text) {
        return CompletableFuture.runAsync(() -> say(text));
    }

    /** Waits until a message of {@code type} has been sent. */
    private void awaitSent(Class<? extends ProtocolMessage> type) throws InterruptedException {
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (received().stream().noneMatch(type::isInstance)) {
            assertThat(System.nanoTime()).as("waiting for " + type.getSimpleName()).isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private void assertNextMessageIsHandled() {
        sent.clear();
        adapter.texts.clear();
        say("again");
        assertThat(adapter.texts).containsExactly("again");
        assertThat(received()).first().isEqualTo(new AgentMessageStart(SESSION, "m1"));
    }

    private List<ProtocolMessage> received() {
        return frames().stream().map(ProtocolCodec::read).toList();
    }

    /** What the client got, without the changes of the summary, which come with every step of an answer. */
    private List<String> frames() {
        return sent.stream().filter(frame -> !frame.startsWith("{\"type\":\"session.changed\"")).toList();
    }

    private static List<String> errorsAmong(List<ProtocolMessage> messages) {
        return messages.stream()
                .filter(ProtocolMessage.Error.class::isInstance)
                .map(message -> ((ProtocolMessage.Error) message).message())
                .toList();
    }

    /** The texts of the error messages sent; every message sent must be an error of this session. */
    private List<String> errors() {
        return received().stream().map(message -> {
            assertThat(message).isInstanceOf(ProtocolMessage.Error.class);
            assertThat(message.sessionId()).isEqualTo(SESSION);
            return ((ProtocolMessage.Error) message).message();
        }).toList();
    }

    private static AgentEvent.ApprovalRequest request(String requestId, List<AgentEvent.Option> options) {
        return request(requestId, "details", options);
    }

    private static AgentEvent.ApprovalRequest request(
            String requestId, String details, List<AgentEvent.Option> options) {
        return new AgentEvent.ApprovalRequest("m1", requestId, null, ToolKind.EXECUTE, "title", details, options);
    }

    /** An answer that asks r1 and ends once the owner has answered or stopped. */
    private static Script waitingRequest(List<AgentEvent.Option> options) {
        return (listener, calls) -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(request("r1", options));
            calls.poll(5, SECONDS);
            listener.accept(new AgentEvent.End("m1"));
        };
    }

    /** What the stub agent does with one text; {@code calls} gets the owner's answers and stops as they come. */
    @FunctionalInterface
    private interface Script {
        void run(Consumer<AgentEvent> listener, BlockingQueue<String> calls) throws InterruptedException;
    }

    /**
     * Answers every text with the same two parts, or runs {@link #script}, or throws {@link #failure};
     * remembers what it was asked.
     */
    private static final class StubAdapter implements AgentAdapter {

        int sessionsStarted;
        volatile boolean canStop;
        final List<String> texts = new CopyOnWriteArrayList<>();
        final List<String> answers = new CopyOnWriteArrayList<>();
        volatile int stops;
        final BlockingQueue<String> calls = new LinkedBlockingQueue<>();
        volatile Script script;
        volatile RuntimeException failure;
        volatile List<Mode> modes = List.of();
        /** The modes given with the session and with each text. */
        final List<String> modesGiven = new CopyOnWriteArrayList<>();

        @Override
        public List<Mode> modes() {
            return modes;
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }

        @Override
        public SessionStart startSession(String modeId) {
            sessionsStarted++;
            modesGiven.add(modeId);
            return SessionStart.withoutExternalId(LIVE);
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            assertThat(sessionId).isEqualTo(LIVE);
            if (failure != null) {
                throw failure;
            }
            texts.add(text);
            modesGiven.add(modeId);
            if (script != null) {
                try {
                    script.run(listener, calls);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return;
            }
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "part one"));
            listener.accept(new AgentEvent.Delta("m1", " part two"));
            listener.accept(new AgentEvent.End("m1"));
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            assertThat(sessionId).isEqualTo(LIVE);
            String call = "answer " + requestId + " " + optionId;
            answers.add(call);
            calls.add(call);
        }

        @Override
        public boolean canStop() {
            return canStop;
        }

        @Override
        public void stop(String sessionId) {
            assertThat(sessionId).isEqualTo(LIVE);
            stops++;
            calls.add("stop");
        }

        @Override
        public void endSession(String sessionId) {}
    }
}
