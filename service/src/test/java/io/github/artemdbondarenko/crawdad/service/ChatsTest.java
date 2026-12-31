package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ChangeOutcome;
import io.github.artemdbondarenko.crawdad.adapter.DeleteOutcome;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.PicturesOutcome;
import io.github.artemdbondarenko.crawdad.adapter.SessionBusyException;
import io.github.artemdbondarenko.crawdad.adapter.SessionForkException;
import io.github.artemdbondarenko.crawdad.adapter.SessionGoneException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalClosed;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStopped;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentPicture;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionArchiveSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionBusy;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionClose;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionDelete;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionDeleted;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistory;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistoryPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionList;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionListPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpen;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpened;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionPinSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionRename;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionSummary;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ShownChat;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TimelineEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TurnStop;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserPicturesUnseen;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatModeStore;
import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.session.Chats;
import io.github.artemdbondarenko.crawdad.service.session.JsonSessionStore;
import io.github.artemdbondarenko.crawdad.service.session.JsonlTimelineStore;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies;
import io.github.artemdbondarenko.crawdad.service.session.SessionEntry;
import io.github.artemdbondarenko.crawdad.service.session.SessionRegistry;
import io.github.artemdbondarenko.crawdad.service.session.SessionState;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The chats of a service over the messages of its connections ({@code S-SES-1} to 8, 9, 13), with the files of the chats
 * on disk and without a socket. A restart of the service is another {@link Chats} over the same files.
 */
class ChatsTest {

    private static final String A = "/no/a";
    private static final String B = "/no/b";

    @TempDir
    Path temp;

    private final ResumingAgent agent = new ResumingAgent();
    private final FolderGate folder = Endpoints.trustedFolder();
    private DataDirectory data;
    private NewChatMode newChats;
    private PictureStore pictures;
    private Chats chats;
    /** The chats of every start of the service, also of those that a test left as killed. */
    private final List<Chats> runs = new ArrayList<>();
    /** The time for the chats, or null for the real one. */
    private volatile Instant now;
    /** Reads the files that an answer names. */
    private volatile PictureCopies.Files agentFiles = new AgentPictureFile(List.of())::read;
    /** What waits for its time, which only a test lets pass. */
    private final BlockingQueue<Timeout> timeouts = new LinkedBlockingQueue<>();
    /** Every thread the chats have started. */
    private final List<Thread> threads = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws Exception {
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        start(A, Optional.empty());
    }

    /** Nothing goes on after the test: a chat left as killed would write to the log while another test reads it. */
    @AfterEach
    void stop() throws Exception {
        runs.forEach(Chats::shutDown);
        everyThreadEnds();
    }

    private void start(String workdir, Optional<Instant> lastRevocation) throws Exception {
        newChats = new NewChatMode(new ModePolicy(agent.modes(), Path.of(workdir), data.data(), Path.of("/no/home")),
                NewChatModeStore.inMemory(), "fake", Path.of(workdir), InstantSource.system());
        SessionRegistry registry = SessionRegistry.open(JsonSessionStore.in(data));
        pictures = PictureStore.in(data, registry.snapshot().stream().map(SessionEntry::sessionId)
                .collect(Collectors.toSet()));
        chats = new Chats(agent, registry, JsonlTimelineStore.in(data), pictures,
                new PictureCopies((path, from) -> agentFiles.read(path, from), pictures,
                        (delay, task) -> timeouts.add(new Timeout(delay, task))),
                newChats, folder, lastRevocation, () -> now != null ? now : Instant.now(),
                task -> threads.add(Thread.ofVirtual().start(task)));
        runs.add(chats);
    }

    private record Timeout(Duration delay, Runnable task) {}

    /** The owner stops the service and starts it again. */
    private void restart(String workdir) throws Exception {
        chats.shutDown();
        start(workdir, Optional.empty());
    }

    private Client connect(String device) {
        Client client = new Client(device);
        client.connection.open();
        assertThat(client.received.poll()).isInstanceOf(ProtocolMessage.ServiceReady.class);
        return client;
    }

    /** {@code S-SES-1}. */
    @Test
    @Tag("SES-1")
    @Tag("SES-2")
    @Tag("SES-7")
    @Tag("SES-8")
    @Tag("SES-19")
    @Tag("SES-20")
    @Tag("MSG-3")
    void theFirstMessageCreatesAChatAndEveryoneHearsOfIt() throws Exception {
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        assertThat(laptop.list()).isEmpty();

        laptop.send(new UserMessage(null, "draft-1", "hello world", "ask"));

        SessionOpened opened = (SessionOpened) laptop.received.poll(5, TimeUnit.SECONDS);
        assertThat(opened.draftId()).isEqualTo("draft-1");
        assertThat(opened.summary()).returns("hello world", SessionSummary::title)
                .returns("answering", SessionSummary::state).returns("ask", SessionSummary::modeId);
        assertThat(opened.summary().lastTurnAt()).isEqualTo(opened.summary().createdAt());
        assertThat(laptop.received.poll(5, TimeUnit.SECONDS)).isEqualTo(new SessionChanged(opened.summary()));
        laptop.next(AgentMessageEnd.class);
        SessionSummary after = laptop.next(SessionChanged.class).summary();
        assertThat(after).returns("idle", SessionSummary::state);
        assertThat(Instant.parse(after.lastTurnAt())).isAfterOrEqualTo(Instant.parse(opened.summary().lastTurnAt()));
        // The phone does not have the chat open: it hears of the chat, not of the answer.
        assertThat(phone.next(SessionChanged.class).summary()).isEqualTo(opened.summary());
        assertThat(phone.next(SessionChanged.class).summary()).isEqualTo(after);
        assertThat(phone.all).hasOnlyElementsOfTypes(ProtocolMessage.ServiceReady.class, SessionChanged.class);
        assertThat(phone.list()).containsExactly(after);

        // The same draft again is another chat.
        laptop.send(UserMessage.ofDraft("draft-1", "hello world", "ask"));
        String again = laptop.next(SessionOpened.class).sessionId();
        assertThat(again).isNotEqualTo(opened.sessionId());
        laptop.idle(again);
    }

    /** {@code S-SES-2}. */
    @Test
    @Tag("SES-1")
    @Tag("SES-3")
    @Tag("SES-9")
    @Tag("SES-16")
    @Tag("SES-17")
    void theListAndTheTimelinesOutliveARestart() throws Exception {
        Client laptop = connect("laptop");
        String hello = laptop.newChat("hello world");
        laptop.idle(hello);
        String approve = laptop.newChat("approve: hello");
        laptop.answer(approve, laptop.next(AgentApprovalRequest.class), "allow");
        laptop.idle(approve);
        List<SessionSummary> before = laptop.list();
        assertThat(before).extracting(SessionSummary::title).containsExactly("hello world", "approve: hello");
        List<TimelineEntry> shown = laptop.history(approve);
        assertThat(kinds(shown)).containsExactly("User approve: hello", "Tool done", "Approval allow",
                "Agent You said: hello end");

        restart(A);
        laptop = connect("laptop");

        assertThat(laptop.list()).isEqualTo(before);
        laptop.open(hello);
        assertThat(kinds(laptop.history(hello))).containsExactly("User hello world", "Agent You said: hello world end");
        laptop.send(new UserMessage(hello, "again", "ask"));
        laptop.idle(hello);
        assertThat(kinds(laptop.history(hello))).containsExactly("User hello world", "Agent You said: hello world end",
                "Note context_lost", "User again", "Agent You said: again end");
        laptop.open(approve);
        assertThat(laptop.history(approve)).isEqualTo(shown);
    }

    /** {@code S-SES-3}. */
    @Test
    @Tag("SES-3")
    @Tag("SES-4")
    @Tag("SES-24")
    void aChatOfAnotherFolderIsKeptAndNotShown() throws Exception {
        Client laptop = connect("laptop");
        String chat = laptop.newChat("hello");
        laptop.idle(chat);

        restart(B);
        laptop = connect("laptop");

        assertThat(laptop.list()).isEmpty();
        String unknown = "00000000-0000-4000-8000-00000000000f";
        for (String id : List.of(chat, unknown)) {
            for (ProtocolMessage message : List.of(new SessionOpen(id), new SessionClose(id),
                    new SessionHistory(id, null), new UserMessage(id, "hi", "ask"), new TurnStop(id),
                    new ApprovalAnswer(id, "r", "o"), new SessionModeSet(id, "sandbox"))) {
                laptop.send(message);
                assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(
                        new ProtocolMessage.Error(id, ErrorCode.UNKNOWN_CHAT, "Unknown session: " + id));
            }
        }

        restart(A);
        assertThat(connect("laptop").list()).extracting(SessionSummary::sessionId).containsExactly(chat);
    }

    /** {@code S-SES-4}. */
    @Test
    @Tag("SES-8")
    @Tag("SES-12")
    @Tag("SES-17")
    @Tag("SES-22")
    void leavingAChatStopsNothingAndItsRequestWaits() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        laptop.send(new SessionClose(one));
        String two = laptop.newChat("two");
        laptop.idle(two);
        assertThat(laptop.list()).extracting(SessionSummary::state).containsExactly("waiting", "idle");

        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User approve: hello", "Tool running", "Approval null",
                "Agent  null");
        laptop.answer(one, request, "allow");

        assertThat(laptop.next(AgentMessageEnd.class).sessionId()).isEqualTo(one);
        laptop.idle(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User approve: hello", "Tool done", "Approval allow",
                "Agent You said: hello end");
    }

    @Test
    @Tag("SES-15")
    void aLiveSessionEndsOnceNobodyHasItsChatOpenAndItsAnswerIsOver() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        Client phone = connect("phone");
        phone.open(one);
        phone.history(one);
        laptop.send(new SessionClose(one));
        phone.answer(one, request, "allow");
        phone.idle(one);
        Thread.sleep(50);
        assertThat(agent.ended).isEmpty();

        phone.send(new SessionClose(one));

        await(() -> agent.ended.size() == 1);
        // Closing a chat that is not open is ignored.
        phone.send(new SessionClose(one));
        assertThat(phone.list()).hasSize(1);
    }

    /** {@code S-SES-5}. */
    @Test
    @Tag("SES-11")
    @Tag("SES-17")
    @Tag("SES-21")
    @Tag("SES-23")
    @Tag("MSG-17")
    void onlyWhoWasShownARequestAnswersIt() throws Exception {
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);

        // Without the chat open nothing of it works.
        for (ProtocolMessage message : List.of(new ApprovalAnswer(one, request.requestId(), "allow"),
                new TurnStop(one), new UserMessage(one, "hi", "ask"), new SessionHistory(one, null),
                new SessionModeSet(one, "sandbox"))) {
            phone.send(message);
            assertThat(phone.next(ProtocolMessage.Error.class)).isEqualTo(
                    new ProtocolMessage.Error(one, ErrorCode.CHAT_NOT_OPEN, "The chat is not open: " + one));
        }
        // Open, but not shown the request yet.
        phone.open(one);
        phone.answer(one, request, "allow");
        assertThat(phone.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.UNKNOWN_REQUEST);
        assertThat(agent.answers).isEmpty();

        assertThat(kinds(phone.history(one))).contains("Approval null");
        phone.answer(one, request, "allow");

        phone.next(AgentMessageEnd.class);
        laptop.next(AgentMessageEnd.class);
        laptop.answer(one, request, "decline");
        assertThat(agent.answers).containsExactly("allow");
        assertThat(laptop.all).noneMatch(ProtocolMessage.Error.class::isInstance);
    }

    @Test
    @Tag("SES-8")
    @Tag("SES-20")
    @Tag("SES-16")
    @Tag("SES-33")
    @Tag("MSG-18")
    void everyoneHearsOfEachStateAndTheTimelineKeepsTheOrder() throws Exception {
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("plan: go");
        laptop.answer(one, laptop.next(AgentApprovalRequest.class), "sandbox");
        laptop.idle(one);
        laptop.send(new UserMessage(one, "approve: hello", "sandbox"));
        laptop.next(AgentApprovalRequest.class);
        laptop.send(new TurnStop(one));
        laptop.idle(one);

        phone.idle(one);
        phone.idle(one);
        assertThat(phone.all.stream().filter(SessionChanged.class::isInstance)
                .map(message -> ((SessionChanged) message).summary())
                .map(summary -> summary.state() + " " + summary.modeId())).containsExactly(
                        "answering ask", "waiting ask", "waiting sandbox", "answering sandbox", "idle sandbox",
                        "answering sandbox", "waiting sandbox", "answering sandbox", "idle sandbox");
        assertThat(kinds(laptop.history(one))).containsExactly("User plan: go", "Approval sandbox",
                "Mode sandbox agent laptop", "Agent You said: go end", "User approve: hello", "Tool declined",
                "Approval closed", "Agent  stopped");
    }

    @Test
    @Tag("SES-15")
    void aConnectionThatClosesClosesItsChats() throws Exception {
        connect("phone");
        Client laptop = connect("laptop");
        laptop.idle(laptop.newChat("hello"));

        laptop.connection.end();

        await(() -> agent.ended.size() == 1);
    }

    @Test
    @Tag("SES-10")
    @Tag("SES-32")
    void theRegistryHasTheStateAndTheModeInForceWhileAnAnswerIsUnderWay() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.send(new SessionModeSet(one, "sandbox"));
        laptop.next(SessionChanged.class);
        Path registry = data.data().resolve("sessions.json");
        assertThat(Files.readString(registry)).contains("\"idle\"", "sandbox");
        // The same folder, but the mode is not available there any more.
        chats.shutDown();
        agent.modes = agent.modes().stream().filter(Mode::safe).toList();
        start(A, Optional.empty());
        laptop = connect("laptop");
        laptop.open(one);
        assertThat(laptop.list()).extracting(SessionSummary::modeId).containsExactly("ask");

        laptop.send(new UserMessage(one, "approve: hello", "ask"));
        // The registry has the state before anyone is told of it.
        while (!laptop.next(SessionChanged.class).summary().state().equals("waiting")) {
            // The answer has only started.
        }

        assertThat(Files.readString(registry)).contains("\"waiting\"", "\"ask\"").doesNotContain("sandbox");
    }

    /** {@code S-SES-6}. */
    @Test
    @Tag("SES-13")
    @Tag("SES-16")
    void whenTheLastClientLeavesNothingGoesOn() throws Exception {
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("approve: hello");
        laptop.next(AgentApprovalRequest.class);

        laptop.connection.end();
        // The phone is still there, though it does not have the chat open.
        Thread.sleep(50);
        assertThat(agent.ended).isEmpty();
        assertThat(phone.list()).extracting(SessionSummary::state).containsExactly("waiting");
        phone.connection.end();

        await(() -> agent.ended.size() == 1);
        laptop = connect("laptop");
        assertThat(laptop.list()).extracting(SessionSummary::state).containsExactly("idle");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User approve: hello", "Tool running",
                "Approval declined", "Agent  stopped", "Note no_client");
        // The chat goes on later, once the agent is done with the old answer.
        laptop.sendOnceLetGo(one, "again");
    }

    @Test
    @Tag("SES-36")
    void aTextIsRefusedAtOnceWhileTheAgentHasNotLetGoOfAStoppedAnswer() throws Exception {
        CountDownLatch letGo = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            try {
                letGo.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("long");
        laptop.next(ProtocolMessage.AgentMessageStart.class);
        laptop.connection.end();
        Client again = connect("laptop");
        again.open(one);

        again.send(new UserMessage(one, "are you there?", "ask"));

        assertThat(again.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(one,
                ErrorCode.AGENT_NOT_RELEASED,
                        "The agent has not let go of the answer that was stopped; send the text again in a moment"));
        assertThat(kinds(again.history(one))).containsExactly("User long", "Agent  stopped", "Note no_client");
        assertThat(again.list()).extracting(SessionSummary::state).containsExactly("idle");
        agent.script = null;
        letGo.countDown();
        again.sendOnceLetGo(one, "now");
        assertThat(kinds(again.history(one))).endsWith("User now", "Agent You said: now end");
        // It is sent once and answered once: nothing of the refused text was kept back.
        assertThat(agent.texts).containsExactly("long", "now");
    }

    /** {@code S-SES-7}. */
    @Test
    @Tag("SES-10")
    @Tag("SES-17")
    void anAnswerUnderWayWhenTheServiceStopsIsKeptAsInterrupted() throws Exception {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "as far as"));
            agent.waitForAWord();
            listener.accept(new AgentEvent.Delta("m1", " too late"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("long");
        laptop.next(ProtocolMessage.AgentMessageDelta.class);

        restart(A);
        agent.script = null;
        laptop = connect("laptop");

        assertThat(laptop.list()).extracting(SessionSummary::state).containsExactly("interrupted");
        assertThat(agent.started).hasValue(1);
        laptop.open(one);
        List<String> cut = List.of("User long", "Agent as far as interrupted", "Note interrupted");
        assertThat(kinds(laptop.history(one))).isEqualTo(cut);
        // Another start adds no second note.
        restart(A);
        laptop = connect("laptop");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).isEqualTo(cut);
        laptop.send(new UserMessage(one, "again", "ask"));
        laptop.idle(one);
    }

    @Test
    @Tag("CHG-4")
    void theEndOfEveryToolCallAndOfEveryAnswerIsTold() throws Exception {
        AtomicInteger ends = new AtomicInteger();
        chats.whenWorkEnds(ends::incrementAndGet);
        List<Integer> seen = new CopyOnWriteArrayList<>();
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            for (AgentEvent.ToolStatus status : AgentEvent.ToolStatus.values()) {
                listener.accept(new AgentEvent.ToolCall("m1", "t " + status, ToolKind.EDIT, "a", status));
                seen.add(ends.get());
            }
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        laptop.idle(laptop.newChat("hello"));

        int calls = AgentEvent.ToolStatus.values().length;
        assertThat(AgentEvent.ToolStatus.values()[0]).isEqualTo(AgentEvent.ToolStatus.RUNNING);
        assertThat(seen).isEqualTo(IntStream.range(0, calls).boxed().toList());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (ends.get() < calls) {
            assertThat(System.nanoTime()).as("the end of the answer within 5 s").isLessThan(deadline);
            Thread.sleep(5);
        }

        // An answer that is cut has ended too.
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m2"));
            listener.accept(request("r1"));
        };
        laptop.newChat("again");
        laptop.next(AgentApprovalRequest.class);
        chats.shutDown();
        assertThat(ends).hasValue(calls + 1);
    }

    @Test
    @Tag("SES-10")
    @Tag("SES-16")
    void aKilledServiceFindsTheAnswerAtTheNextStart() throws Exception {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "as far "));
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.READ, "a", AgentEvent.ToolStatus.RUNNING));
            listener.accept(request("r1"));
            agent.waitForAWord();
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.READ, "a", AgentEvent.ToolStatus.DONE));
            listener.accept(new AgentEvent.Delta("m1", "as \"this\"\n"));
            listener.accept(request("r2"));
            agent.waitForAWord();
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.answer(one, laptop.next(AgentApprovalRequest.class), "allow");
        laptop.next(AgentApprovalRequest.class);
        laptop.send(new SessionModeSet(one, "sandbox"));

        // No shutDown(): the service was killed.
        start(A, Optional.empty());
        laptop = connect("laptop");

        assertThat(laptop.list()).extracting(SessionSummary::state).containsExactly("interrupted");
        laptop.open(one);
        List<TimelineEntry> found = laptop.history(one);
        assertThat(kinds(found)).containsExactly("User hello", "Agent as far  interrupted", "Tool done",
                "Approval allow", "Agent as \"this\"\n interrupted", "Approval closed", "Mode sandbox owner laptop",
                "Note interrupted");
        // It is there once, whatever number of starts there is.
        start(A, Optional.empty());
        laptop = connect("laptop");
        laptop.open(one);
        assertThat(laptop.history(one)).isEqualTo(found);
        assertThat(drafts()).isEmpty();
    }

    @Test
    @Tag("SES-10")
    void aStartThatWasKilledWhileItPutAnAnswerBackIsGoneOnWith() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        laptop.next(AgentApprovalRequest.class);
        Path draft = drafts().getFirst();
        byte[] content = Files.readAllBytes(draft);
        start(A, Optional.empty());
        Path timeline = data.data().resolve("timelines").resolve(one + ".jsonl");
        List<String> whole = Files.readAllLines(timeline);
        assertThat(whole).hasSize(5);

        // Killed after each entry in turn, the note included.
        for (int kept = 1; kept <= whole.size(); kept++) {
            Files.write(timeline, whole.subList(0, kept));
            Files.write(draft, content);

            start(A, Optional.empty());

            laptop = connect("laptop");
            laptop.open(one);
            assertThat(kinds(laptop.history(one))).as("killed after " + kept).containsExactly("User approve: hello",
                    "Tool running", "Approval closed", "Agent  interrupted", "Note interrupted");
        }
    }

    @Test
    @Tag("SES-10")
    @Tag("SES-16")
    void recoveryKeepsRepeatedTextOnBothSidesOfAnAction() throws Exception {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "same"));
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.READ, "a", AgentEvent.ToolStatus.DONE));
            listener.accept(new AgentEvent.Delta("m1", "same"));
            listener.accept(request("r1"));
            agent.waitForAWord();
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("repeat");
        laptop.next(AgentApprovalRequest.class);
        Path draft = drafts().getFirst();
        byte[] content = Files.readAllBytes(draft);
        start(A, Optional.empty());
        Path timeline = data.data().resolve("timelines").resolve(one + ".jsonl");
        List<String> whole = Files.readAllLines(timeline);
        assertThat(whole).hasSize(6);

        for (int kept = 1; kept <= whole.size(); kept++) {
            Files.write(timeline, whole.subList(0, kept));
            Files.write(draft, content);
            start(A, Optional.empty());
            laptop = connect("laptop");
            laptop.open(one);
            assertThat(kinds(laptop.history(one))).as("killed after " + kept).containsExactly("User repeat",
                    "Agent same interrupted", "Tool done", "Agent same interrupted", "Approval closed", "Note interrupted");
        }
    }

    @Test
    @Tag("SES-10")
    void aServiceKilledJustAfterTheAnswerEndedInterruptsNothing() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        Path draft = drafts().getFirst();
        byte[] content = Files.readAllBytes(draft);
        laptop.answer(one, request, "allow");
        laptop.idle(one);
        await(() -> !Files.exists(draft));
        chats.shutDown();
        Files.write(draft, content);

        start(A, Optional.empty());

        laptop = connect("laptop");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User approve: hello", "Tool done", "Approval allow",
                "Agent You said: hello end");
        assertThat(drafts()).isEmpty();
    }

    @Test
    @Tag("SES-10")
    @Tag("SES-18")
    void aDraftThatIsCutOrBrokenGivesWhatCanBeRead() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        laptop.next(AgentApprovalRequest.class);
        Files.writeString(drafts().getFirst(), "\"so far\"\nnot json\n\"cut by the cra", StandardOpenOption.APPEND);

        start(A, Optional.empty());

        laptop = connect("laptop");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User approve: hello", "Tool running",
                "Approval closed", "Agent so far interrupted", "Note interrupted");
    }

    @Test
    @Tag("SES-10")
    void aDraftLastsAsLongAsTheAnswerAndIsForTheOwnerOnly() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        laptop.next(AgentApprovalRequest.class);
        assertThat(drafts()).hasSize(1).allSatisfy(draft -> assertThat(PosixFilePermissions.toString(
                Files.getPosixFilePermissions(draft))).isEqualTo("rw-------"));

        laptop.send(new TurnStop(one));
        laptop.next(AgentMessageStopped.class);

        await(() -> drafts().isEmpty());
    }

    private List<Path> drafts() {
        try (Stream<Path> files = Files.list(data.data().resolve("timelines"))) {
            return files.filter(file -> file.toString().endsWith(".draft")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static AgentEvent.ApprovalRequest request(String id) {
        return new AgentEvent.ApprovalRequest("m1", id, null, ToolKind.EDIT, "Change", "",
                List.of(new AgentEvent.Option("allow", "Allow", OptionKind.ALLOW_ONCE)));
    }

    /** {@code S-SES-8}. */
    @Test
    @Tag("SES-9")
    @Tag("SES-4")
    @Tag("SES-5")
    @Tag("TRUST-5")
    void theSessionOfAChatIsResumedByItsExternalId() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.connection.end();
        laptop = connect("laptop");
        laptop.open(one);

        agent.busy = true;
        laptop.send(new UserMessage(one, "busy", "ask"));
        assertThat(laptop.next(SessionBusy.class)).isEqualTo(new SessionBusy(one));
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");

        agent.busy = false;
        laptop.send(new UserMessage(one, "again", "ask"));
        laptop.idle(one);
        assertThat(agent.resumed).containsExactly("external-1", "external-1");
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end",
                "User again", "Agent You said: again end");

        // The agent lost it: a new session takes its place, and its id the place of the old one.
        laptop.connection.end();
        laptop = connect("laptop");
        laptop.open(one);
        agent.gone = true;
        laptop.send(new UserMessage(one, "gone", "ask"));
        laptop.idle(one);
        assertThat(kinds(laptop.history(one))).endsWith("Note context_lost", "User gone", "Agent You said: gone end");
        assertThat(Files.readString(data.data().resolve("sessions.json"))).contains("external-2")
                .doesNotContain("external-1");
        assertThat(laptop.frames).noneMatch(frame -> frame.contains("external"));
    }

    @Test
    @Tag("SES-6")
    void theTitleIsTheBeginningOfTheFirstMessageOnOneLine() throws Exception {
        Client laptop = connect("laptop");

        laptop.newChat("a\nb\tc\r\nd");
        String crab = "\ud83e\udd80";
        laptop.newChat(crab.repeat(40));
        laptop.newChat(crab.repeat(41));

        assertThat(laptop.list()).extracting(SessionSummary::title)
                .containsExactly("a b c d", crab.repeat(40), crab.repeat(40) + "\u2026");
    }

    @Test
    @Tag("SES-46")
    @Tag("SES-19")
    void theListNamesTheMainChatOfASubchatAlsoAfterARestart() throws Exception {
        chats.shutDown();
        JsonSessionStore.in(data).save(List.of(linked("main", null, null), linked("forked", "main", null),
                linked("fresh", "main", true)));
        for (int run = 0; run < 2; run++) {
            start(A, Optional.empty());
            Client laptop = connect("laptop");
            assertThat(laptop.list()).extracting(SessionSummary::title, SessionSummary::mainSessionId,
                    SessionSummary::withoutFork).containsExactlyInAnyOrder(tuple("main", null, null),
                            tuple("forked", "main", false), tuple("fresh", "main", true));
            // The next run reads what this one has written.
            laptop.send(new SessionPinSet("main", run == 0));
            laptop.next(SessionChanged.class);
            chats.shutDown();
        }
    }

    private static SessionEntry linked(String id, String mainId, Boolean withoutFork) {
        return new SessionEntry(id, "fake", A, null, id, Instant.EPOCH, Instant.EPOCH, SessionState.IDLE, null, null,
                null, null, mainId, withoutFork);
    }

    @Test
    @Tag("SES-19")
    @Tag("MSG-1")
    void aLongListComesInPagesThatFitAFrame() throws Exception {
        chats.shutDown();
        List<SessionEntry> entries = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            entries.add(new SessionEntry(UUID.randomUUID().toString(), "fake", A, null, "\ud83e\udd80".repeat(40),
                    Instant.EPOCH, Instant.EPOCH, SessionState.IDLE, null));
        }
        JsonSessionStore.in(data).save(entries);
        List<String> created = entries.stream().map(SessionEntry::sessionId).toList();
        start(A, Optional.empty());
        Client laptop = connect("laptop");

        List<String> listed = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            laptop.send(new SessionList(cursor));
            SessionListPage page = laptop.next(SessionListPage.class);
            page.sessions().forEach(summary -> listed.add(summary.sessionId()));
            cursor = page.nextCursor();
            pages++;
        } while (cursor != null);

        assertThat(listed).isEqualTo(created);
        assertThat(pages).isEqualTo(2);
        assertThat(laptop.frames).allMatch(frame -> frame.getBytes(StandardCharsets.UTF_8).length <= 64 * 1024);
        for (String wrong : List.of("0", "301", "x", "-1")) {
            laptop.send(new SessionList(wrong));
            assertThat(laptop.next(ProtocolMessage.Error.class))
                    .isEqualTo(new ProtocolMessage.Error(null, ErrorCode.UNKNOWN_CURSOR, "Unknown cursor"));
        }
    }

    @Test
    @Tag("SES-17")
    @Tag("MSG-1")
    void anAnswerUnderWayTooLongForAPageIsPagedAndItsCursorsStayGood() throws Exception {
        String part = "0123456789".repeat(5000);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", part));
            listener.accept(new AgentEvent.Delta("m1", part));
            agent.waitForAWord();
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("long");
        laptop.next(ProtocolMessage.AgentMessageDelta.class);
        laptop.next(ProtocolMessage.AgentMessageDelta.class);

        laptop.send(new SessionHistory(one, null));
        SessionHistoryPage last = laptop.next(SessionHistoryPage.class);
        assertThat(last.before()).isNotNull();
        // The answer ends between the two pages.
        agent.wake.add("go");
        laptop.idle(one);
        String whole = text(last);
        for (String before = last.before(); before != null; ) {
            laptop.send(new SessionHistory(one, before));
            SessionHistoryPage page = laptop.next(SessionHistoryPage.class);
            whole = text(page) + whole;
            before = page.before();
        }

        assertThat(whole).isEqualTo(part + part);
        assertThat(laptop.frames).allMatch(frame -> frame.getBytes(StandardCharsets.UTF_8).length <= 64 * 1024);
        laptop.send(new SessionHistory(one, "99:0"));
        assertThat(laptop.next(ProtocolMessage.Error.class))
                .isEqualTo(new ProtocolMessage.Error(one, ErrorCode.UNKNOWN_CURSOR, "Unknown cursor"));
    }

    @Test
    @Tag("SES-17")
    @Tag("MSG-16")
    void aRequestWithLongDetailsStillFitsAPageOfTheTimeline() throws Exception {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ApprovalRequest("m1", "r1", null, ToolKind.EDIT, "Change", "x".repeat(70_000),
                    List.of(new AgentEvent.Option("allow", "Allow", OptionKind.ALLOW_ONCE))));
            agent.waitForAWord();
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("long");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);

        List<TimelineEntry> whole = laptop.wholeHistory(one);

        assertThat(kinds(whole)).containsExactly("User long", "Approval null", "Agent  null");
        assertThat(((TimelineEntry.Approval) whole.get(1)).details()).endsWith("[The rest of the details was cut.]");
        laptop.answer(one, request, "allow");
        laptop.idle(one);
    }

    @Test
    @Tag("SES-14")
    @Tag("SES-21")
    void revokingADeviceStopsTheAnswersToItsTextsOnly() throws Exception {
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String mine = laptop.newChat("approve: mine");
        laptop.next(AgentApprovalRequest.class);
        String theirs = phone.newChat("approve: theirs");
        AgentApprovalRequest request = phone.next(AgentApprovalRequest.class);
        laptop.open(theirs);

        phone.connection.revoke();
        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());

        assertThat(laptop.next(AgentApprovalClosed.class).requestId()).isEqualTo(request.requestId());
        assertThat(laptop.next(AgentMessageStopped.class).sessionId()).isEqualTo(theirs);
        assertThat(kinds(laptop.history(theirs))).containsExactly("User approve: theirs", "Tool running",
                "Approval declined", "Agent  stopped", "Note device_revoked");
        assertThat(laptop.list()).extracting(SessionSummary::state).containsExactly("waiting", "idle");
        // Nothing the revoked device still sends is done.
        phone.received.clear();
        phone.send(new UserMessage(theirs, "hi", "ask"));
        phone.send(UserMessage.ofDraft("draft", "hi", "ask"));
        phone.send(new SessionModeSet(theirs, "sandbox"));
        phone.send(new SessionOpen(mine));
        Thread.sleep(50);
        assertThat(phone.received).isEmpty();
        assertThat(laptop.list()).hasSize(2).extracting(SessionSummary::modeId).containsOnly("ask");
    }

    /** {@code S-SES-14}. */
    @Test
    @Tag("SES-20")
    @Tag("SES-23")
    @Tag("SES-37")
    @Tag("SES-38")
    void aNameAndAPinReachEveryoneAndOutliveARestart() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello world");
        laptop.idle(one);
        Client phone = connect("phone");

        // The phone does not have the chat open.
        phone.send(new SessionRename(one, "Release notes"));
        phone.send(new SessionPinSet(one, true));

        for (Client client : List.of(laptop, phone)) {
            assertThat(client.next(SessionChanged.class).summary()).returns("Release notes", SessionSummary::title)
                    .returns(false, SessionSummary::pinned);
            assertThat(client.next(SessionChanged.class).summary()).returns("Release notes", SessionSummary::title)
                    .returns(true, SessionSummary::pinned);
        }
        restart(A);
        laptop = connect("laptop");
        assertThat(laptop.list()).singleElement().returns("Release notes", SessionSummary::title)
                .returns(true, SessionSummary::pinned);
        laptop.send(new SessionPinSet(one, false));
        assertThat(laptop.next(SessionChanged.class).summary().pinned()).isFalse();
    }

    @Test
    @Tag("SES-37")
    @Tag("SES-38")
    void aChatIsRenamedAndPinnedWhileItIsWaiting() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);

        laptop.send(new SessionRename(one, "Release notes"));
        laptop.send(new SessionPinSet(one, true));
        laptop.answer(one, request, "allow");
        laptop.idle(one);

        assertThat(laptop.list()).singleElement().returns("Release notes", SessionSummary::title)
                .returns(true, SessionSummary::pinned).returns("idle", SessionSummary::state);
    }

    @Test
    @Tag("SES-45")
    @Tag("SES-24")
    void whatIsSoAlreadyIsNeitherWrittenNorSent() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        // Every write of the registry would fail.
        Files.move(data.data(), temp.resolve("moved"));

        laptop.send(new SessionRename(one, "hello"));
        laptop.send(new SessionPinSet(one, false));
        laptop.send(new SessionArchiveSet(one, false));

        assertThat(laptop.received).isEmpty();
        assertThat(agent.renamed).isEmpty();
        laptop.send(new SessionRename("nowhere", "x"));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.UNKNOWN_CHAT);
    }

    @Test
    @Tag("SES-45")
    void aChangeThatCannotBeSavedLeavesTheChatAsItWas() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        Files.move(data.data(), temp.resolve("moved"));

        laptop.send(new SessionRename(one, "Release notes"));
        laptop.send(new SessionPinSet(one, true));
        laptop.send(new SessionArchiveSet(one, true));

        ProtocolMessage.Error refused = new ProtocolMessage.Error(one, ErrorCode.CHAT_NOT_SAVED,
                "The change of the chat could not be saved");
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(refused);
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(refused);
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(refused);
        assertThat(laptop.list()).singleElement().returns("hello", SessionSummary::title)
                .returns(false, SessionSummary::pinned).returns(false, SessionSummary::archived);
        assertThat(agent.renamed).isEmpty();
        assertThat(agent.moved).isEmpty();
        assertThat(agent.ended).isEmpty();
    }

    @Test
    @Tag("SES-45")
    void aRevokedDeviceChangesNothing() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        Client phone = connect("phone");
        phone.connection.revoke();

        phone.send(new SessionRename(one, "mine now"));
        phone.send(new SessionPinSet(one, true));
        phone.send(new SessionArchiveSet(one, true));

        assertThat(laptop.received).isEmpty();
        assertThat(laptop.list()).singleElement().returns("hello", SessionSummary::title)
                .returns(false, SessionSummary::pinned).returns(false, SessionSummary::archived);
    }

    @Test
    @Tag("SES-40")
    void theAgentIsToldTheNameAndToldAgainWhenItsSessionIsAnotherOne() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);

        laptop.send(new SessionRename(one, "Release notes"));
        await(() -> agent.renamed.size() == 1);
        laptop.send(new SessionPinSet(one, true));
        laptop.connection.end();
        laptop = connect("laptop");
        laptop.open(one);
        // Resumed: the agent has the name already.
        laptop.send(new UserMessage(one, "again", "ask"));
        laptop.idle(one);
        laptop.connection.end();
        laptop = connect("laptop");
        laptop.open(one);
        agent.gone = true;
        laptop.send(new UserMessage(one, "once more", "ask"));
        laptop.idle(one);
        await(() -> agent.renamed.size() == 2);

        assertThat(agent.renamed).containsExactly("external-1 Release notes", "external-2 Release notes");
    }

    @Test
    @Tag("SES-40")
    void aNameGivenBeforeTheAgentHasASessionIsPassedOnThen() throws Exception {
        agent.resumes = true;
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileStarting = () -> {
            starting.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        assertThat(starting.await(5, TimeUnit.SECONDS)).isTrue();

        laptop.send(new SessionRename(one, "Release notes"));
        assertThat(agent.renamed).isEmpty();
        release.countDown();
        laptop.idle(one);

        await(() -> agent.renamed.size() == 1);
        assertThat(agent.renamed).containsExactly("external-1 Release notes");
    }

    @Test
    @Tag("SES-40")
    @Tag("SES-26")
    @Tag("LOG-2")
    void whatTheAgentSaysOfANameChangesNothingAndTheLogHoldsNoName() throws Exception {
        agent.resumes = true;
        String[] chat = new String[1];
        List<String> logged = logged(() -> {
            Client laptop = connect("laptop");
            chat[0] = laptop.newChat("hello");
            laptop.idle(chat[0]);
            agent.renaming = () -> ChangeOutcome.FAILED;
            laptop.send(new SessionRename(chat[0], "secret one"));
            await(() -> agent.renamed.size() == 1);
            agent.renaming = () -> {
                throw new IllegalStateException("secret external-1");
            };
            laptop.send(new SessionRename(chat[0], "secret two"));
            await(() -> agent.renamed.size() == 2);
            agent.renaming = () -> ChangeOutcome.UNSUPPORTED;
            laptop.send(new SessionRename(chat[0], "secret three"));
            await(() -> agent.renamed.size() == 3);
            laptop.send(new SessionPinSet(chat[0], true));
            laptop.send(new SessionPinSet(chat[0], false));
            everyThreadEnds();
            assertThat(laptop.list()).extracting(SessionSummary::title).containsExactly("secret three");
            assertThat(laptop.all).noneMatch(ProtocolMessage.Error.class::isInstance);
        });

        String renamed = "Chat " + chat[0] + " is renamed on laptop";
        String failed = "The agent could not rename its record of chat " + chat[0];
        assertThat(logged).containsExactlyInAnyOrder("A chat is created: " + chat[0],
                "A new session is started for chat " + chat[0], renamed, failed, renamed, failed, renamed,
                "Chat " + chat[0] + " is pinned on laptop", "Chat " + chat[0] + " is unpinned on laptop");
    }

    /** {@code S-SES-15}. */
    @Test
    @Tag("SES-39")
    @Tag("SES-40")
    void anArchivedChatIsKeptAndComesBackWithANewText() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.send(new SessionPinSet(one, true));
        Client phone = connect("phone");
        laptop.next(SessionChanged.class);

        // The phone does not have the chat open.
        phone.send(new SessionArchiveSet(one, true));

        for (Client client : List.of(laptop, phone)) {
            assertThat(client.next(SessionChanged.class).summary()).returns(true, SessionSummary::archived)
                    .returns(false, SessionSummary::pinned);
        }
        await(() -> agent.moved.size() == 1);
        // The live session has ended before, though the laptop has the chat open.
        assertThat(agent.steps).containsExactly("end", "archive external-1");
        phone.send(new SessionPinSet(one, true));
        assertThat(phone.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(one,
                ErrorCode.CHAT_ARCHIVED, "An archived chat cannot be pinned"));

        restart(A);
        laptop = connect("laptop");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");
        assertThat(laptop.list()).extracting(SessionSummary::archived).containsExactly(true);

        laptop.send(new UserMessage(one, "again", "ask"));

        // Before the answer.
        assertThat(laptop.next(ProtocolMessage.class)).isInstanceOfSatisfying(SessionChanged.class,
                changed -> assertThat(changed.summary()).returns(false, SessionSummary::archived)
                        .returns("answering", SessionSummary::state));
        laptop.idle(one);
        await(() -> agent.moved.size() == 2);
        assertThat(agent.moved).containsExactly("archive external-1", "unarchive external-1");
        assertThat(agent.resumed).containsExactly("external-1");
    }

    @Test
    @Tag("SES-39")
    void aChatWithAnAnswerUnderWayIsNotArchived() throws Exception {
        agent.resumes = true;
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileStarting = () -> {
            starting.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("approve: hello");
        assertThat(starting.await(5, TimeUnit.SECONDS)).isTrue();
        ProtocolMessage.Error busy = new ProtocolMessage.Error(one, ErrorCode.CHAT_BUSY,
                "The chat has an answer under way");

        // The agent is starting, then it waits for the owner.
        phone.send(new SessionArchiveSet(one, true));
        assertThat(phone.next(ProtocolMessage.Error.class)).isEqualTo(busy);
        release.countDown();
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        phone.send(new SessionArchiveSet(one, true));
        assertThat(phone.next(ProtocolMessage.Error.class)).isEqualTo(busy);

        laptop.answer(one, request, "allow");
        laptop.idle(one);
        assertThat(laptop.list()).extracting(SessionSummary::archived).containsExactly(false);
        assertThat(agent.moved).isEmpty();
    }

    @Test
    @Tag("SES-39")
    void aChatWithATextInLineIsNotArchived() throws Exception {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.End("m1"));
            // The answer has ended, but the agent has not returned from the turn.
            agent.waitForAWord();
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.send(new UserMessage(one, "again", "ask"));

        laptop.send(new SessionArchiveSet(one, true));

        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(one,
                ErrorCode.CHAT_BUSY, "The chat has an answer under way"));
        agent.wake.add("go on");
        laptop.idle(one);
        agent.wake.add("go on");
        laptop.send(new SessionArchiveSet(one, true));
        assertThat(laptop.next(SessionChanged.class).summary().archived()).isTrue();
    }

    @Test
    @Tag("SES-39")
    void aTextThatStartsNoTurnLeavesTheChatInTheArchive() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.send(new SessionArchiveSet(one, true));
        await(() -> agent.moved.size() == 1);

        // The client showed another mode; the session is raised before that is seen.
        laptop.send(new UserMessage(one, "again", "sandbox"));

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_MODE_CHANGED);
        await(() -> agent.moved.size() == 2);
        assertThat(agent.steps).containsExactly("end", "archive external-1", "end", "archive external-1");
        assertThat(laptop.list()).extracting(SessionSummary::archived).containsExactly(true);
        assertThat(agent.texts).containsExactly("hello");
    }

    @Test
    @Tag("SES-39")
    @Tag("SES-40")
    @Tag("SES-26")
    @Tag("LOG-2")
    void whatTheAgentSaysOfTheArchiveIsOnlyInTheLog() throws Exception {
        agent.resumes = true;
        String[] chat = new String[1];
        List<String> logged = logged(() -> {
            Client laptop = connect("laptop");
            chat[0] = laptop.newChat("hello");
            laptop.idle(chat[0]);
            agent.moving = () -> ChangeOutcome.FAILED;
            laptop.send(new SessionArchiveSet(chat[0], true));
            await(() -> agent.moved.size() == 1);
            laptop.send(new SessionArchiveSet(chat[0], false));
            await(() -> agent.moved.size() == 2);
            agent.moving = () -> ChangeOutcome.UNSUPPORTED;
            laptop.send(new SessionArchiveSet(chat[0], true));
            await(() -> agent.moved.size() == 3);
            laptop.send(new UserMessage(chat[0], "again", "ask"));
            laptop.idle(chat[0]);
            everyThreadEnds();
            assertThat(laptop.all).noneMatch(ProtocolMessage.Error.class::isInstance);
        });

        String one = chat[0];
        assertThat(logged).containsExactlyInAnyOrder("A chat is created: " + one,
                "A new session is started for chat " + one,
                "Chat " + one + " is archived on laptop",
                "The live session of chat " + one + " is ended: archived",
                "The agent could not archive its record of chat " + one,
                "Chat " + one + " is unarchived on laptop",
                "The agent could not unarchive its record of chat " + one,
                "Chat " + one + " is archived on laptop",
                "The session of chat " + one + " is resumed",
                "Chat " + one + " is unarchived by a new text on laptop");
    }

    /** {@code S-SES-16}. */
    @Test
    @Tag("SES-41")
    @Tag("SES-43")
    @Tag("SES-44")
    @Tag("SES-24")
    void aDeletedChatIsGoneWithItsFilesForEveryone() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        phone.open(one);

        laptop.delete(one);

        assertThat(phone.next(AgentApprovalClosed.class).requestId()).isEqualTo(request.requestId());
        assertThat(phone.next(AgentMessageStopped.class).sessionId()).isEqualTo(one);
        SessionDeleted deleted = new SessionDeleted(one, false);
        assertThat(laptop.next(SessionDeleted.class)).isEqualTo(deleted);
        assertThat(phone.next(SessionDeleted.class)).isEqualTo(deleted);
        // The session had ended before the agent was asked for its record.
        assertThat(agent.steps).containsExactly("end", "delete external-1");
        assertThat(laptop.list()).isEmpty();
        laptop.send(new UserMessage(one, "again", "ask"));
        laptop.send(new SessionOpen(one));
        laptop.delete(one);
        for (int i = 0; i < 3; i++) {
            assertThat(laptop.next(ProtocolMessage.class)).isInstanceOfSatisfying(ProtocolMessage.Error.class,
                    error -> assertThat(error.code()).isEqualTo(ErrorCode.UNKNOWN_CHAT));
        }
        everyThreadEnds();
        assertThat(filesOf(one)).isEmpty();
        restart(A);
        assertThat(connect("laptop").list()).isEmpty();
    }

    /** {@code S-SES-17}. */
    @Test
    @Tag("SES-43")
    void aChatTheAgentDoesNotDeleteStaysAndCanBeDeletedAgain() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        Map<DeleteOutcome, ErrorCode> refusals = Map.of(DeleteOutcome.BUSY, ErrorCode.AGENT_RECORD_BUSY,
                DeleteOutcome.FAILED, ErrorCode.AGENT_DELETE_FAILED,
                DeleteOutcome.UNKNOWN, ErrorCode.AGENT_DELETE_UNKNOWN);
        for (Map.Entry<DeleteOutcome, ErrorCode> refusal : refusals.entrySet()) {
            agent.deleting = refusal::getKey;
            laptop.delete(one);
            assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(refusal.getValue());
        }
        agent.deleting = () -> {
            throw new IllegalStateException("external-1");
        };
        laptop.delete(one);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.AGENT_DELETE_FAILED);

        assertThat(phone.all).noneMatch(ProtocolMessage.Error.class::isInstance);
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");
        laptop.send(new UserMessage(one, "again", "ask"));
        laptop.idle(one);
        agent.deleting = () -> DeleteOutcome.GONE;
        laptop.delete(one);
        assertThat(laptop.next(SessionDeleted.class).agentRecordLeft()).isFalse();
    }

    @Test
    @Tag("SES-44")
    void theClientsHearThatTheAgentKeepsItsRecord() throws Exception {
        agent.resumes = true;
        agent.deleting = () -> DeleteOutcome.UNSUPPORTED;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);

        laptop.delete(one);

        assertThat(laptop.next(SessionDeleted.class)).isEqualTo(new SessionDeleted(one, true));
        assertThat(filesOf(one)).isEmpty();
    }

    @Test
    @Tag("SES-41")
    void aChatWithATurnTheOwnerHasNotSeenIsNotDeleted() throws Exception {
        // Every text and every answer at the same moment: the time of the last turn tells turns apart all the same.
        now = Instant.parse("2026-12-27T10:00:00Z");
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: hello");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        SessionSummary asked = laptop.list().getFirst();
        laptop.answer(one, request, "allow");
        laptop.idle(one);
        SessionSummary seen = laptop.list().getFirst();
        laptop.send(new UserMessage(one, "approve: again", "ask"));
        request = laptop.next(AgentApprovalRequest.class);

        laptop.delete(seen);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_CHANGED);
        laptop.delete(asked);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_CHANGED);
        SessionSummary waiting = laptop.list().getFirst();
        assertThat(waiting.state()).isEqualTo("waiting");
        laptop.answer(one, request, "allow");
        laptop.idle(one);
        // Also when that turn has ended.
        laptop.delete(seen);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_CHANGED);

        // That the answer the owner saw has ended meanwhile is no new turn.
        laptop.delete(waiting);
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
    }

    @Test
    @Tag("SES-41")
    void aTimeTheServiceNeverGaveDeletesNothing() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);

        laptop.send(new SessionDelete(one, "idle", "2026-13-45T10:00:00Z", null));

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_CHANGED);
        assertThat(laptop.list()).hasSize(1);
    }

    @Test
    @Tag("SES-42")
    @Tag("SES-43")
    void aChatIsDeletedWhileTheAgentStartsWithTheRecordItMakes() throws Exception {
        agent.resumes = true;
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileStarting = () -> {
            starting.countDown();
            waitFor(release);
        };
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("hello");
        assertThat(starting.await(5, TimeUnit.SECONDS)).isTrue();

        phone.delete(one);
        release.countDown();

        // The text is refused, and the record of the session that started just now is deleted.
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_DELETING);
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
        assertThat(agent.steps).containsExactly("end", "delete external-1");
        assertThat(agent.texts).isEmpty();
        everyThreadEnds();
        assertThat(filesOf(one)).isEmpty();
    }

    @Test
    @Tag("SES-42")
    void whileAChatIsDeletedNothingChangesItAndASecondDeletionJoins() throws Exception {
        agent.resumes = true;
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.deleting = () -> {
            asked.countDown();
            waitFor(release);
            return DeleteOutcome.BUSY;
        };
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.delete(one);
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
        laptop.received.clear();

        List<ProtocolMessage> changes = List.of(new UserMessage(one, "again", "ask"), new SessionRename(one, "x"),
                new SessionPinSet(one, true), new SessionArchiveSet(one, true), new SessionModeSet(one, "sandbox"));
        changes.forEach(laptop::send);
        phone.delete(one);

        for (int i = 0; i < changes.size(); i++) {
            assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(one,
                    ErrorCode.CHAT_DELETING, "The chat is being deleted"));
        }
        release.countDown();
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.AGENT_RECORD_BUSY);
        assertThat(phone.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.AGENT_RECORD_BUSY);
        assertThat(agent.steps).containsExactly("end", "delete external-1");
        // Free again.
        laptop.send(new SessionRename(one, "x"));
        assertThat(laptop.next(SessionChanged.class).summary().title()).isEqualTo("x");
    }

    @Test
    @Tag("SES-42")
    void aTextInLineIsRefusedAndALateWordOfTheAgentLeavesNoFile() throws Exception {
        CountDownLatch answering = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            answering.countDown();
            agent.waitForAWord();
            listener.accept(new AgentEvent.Delta("m1", "late"));
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        assertThat(answering.await(5, TimeUnit.SECONDS)).isTrue();
        laptop.send(new UserMessage(one, "in line", "ask"));

        laptop.delete(one);

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_DELETING);
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
        everyThreadEnds();
        assertThat(agent.texts).containsExactly("hello");
        assertThat(filesOf(one)).isEmpty();
    }

    @Test
    @Tag("SES-43")
    void aRevocationStopsADeletionTheAgentHasNotHeardOf() throws Exception {
        agent.resumes = true;
        CountDownLatch ending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileEnding = () -> {
            ending.countDown();
            waitFor(release);
        };
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        phone.delete(one);
        assertThat(ending.await(5, TimeUnit.SECONDS)).isTrue();

        // The connection has closed already when its device is revoked.
        phone.connection.end();
        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
        release.countDown();

        everyThreadEnds();
        assertThat(agent.steps).containsExactly("end");
        assertThat(laptop.list()).hasSize(1);
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");
        laptop.delete(one);
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
    }

    @Test
    @Tag("SES-43")
    void aConnectionThatClosesStopsNoDeletion() throws Exception {
        agent.resumes = true;
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.deleting = () -> {
            asked.countDown();
            waitFor(release);
            return DeleteOutcome.DELETED;
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.delete(one);
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();

        laptop.connection.end();
        release.countDown();

        everyThreadEnds();
        assertThat(connect("laptop").list()).isEmpty();
        assertThat(filesOf(one)).isEmpty();
    }

    @Test
    @Tag("SES-43")
    void aDeletionCutByAStopOfTheServiceWritesNothingLater() throws Exception {
        agent.resumes = true;
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.deleting = () -> {
            asked.countDown();
            waitFor(release);
            return DeleteOutcome.DELETED;
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.delete(one);
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();

        chats.shutDown();
        release.countDown();

        everyThreadEnds();
        start(A, Optional.empty());
        laptop = connect("laptop");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");
        agent.deleting = () -> DeleteOutcome.GONE;
        laptop.delete(one);
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
    }

    @Test
    @Tag("SES-43")
    void aChatWhoseFilesCannotBeDeletedStaysUntilTheyCan() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        everyThreadEnds();
        Files.move(data.data(), temp.resolve("moved"));

        laptop.delete(one);

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_NOT_DELETED);
        assertThat(laptop.list()).hasSize(1);
        Files.move(temp.resolve("moved"), data.data());
        laptop.delete(one);
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
        assertThat(filesOf(one)).isEmpty();
    }

    @Test
    @Tag("SES-19")
    void aChatDeletedBetweenTwoPagesLeavesNoOtherOut() throws Exception {
        chats.shutDown();
        List<SessionEntry> entries = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            entries.add(new SessionEntry(UUID.randomUUID().toString(), "fake", A, null, "\ud83e\udd80".repeat(40),
                    Instant.EPOCH, Instant.EPOCH, SessionState.IDLE, null));
        }
        JsonSessionStore.in(data).save(entries);
        start(A, Optional.empty());
        Client laptop = connect("laptop");
        laptop.send(new SessionList(null));
        SessionListPage first = laptop.next(SessionListPage.class);

        laptop.delete(first.sessions().getFirst());
        laptop.next(SessionDeleted.class);
        laptop.send(new SessionList(first.nextCursor()));

        assertThat(laptop.next(SessionListPage.class).sessions()).extracting(SessionSummary::sessionId)
                .isEqualTo(entries.stream().map(SessionEntry::sessionId).skip(first.sessions().size()).toList());
    }

    @Test
    @Tag("SES-26")
    @Tag("LOG-2")
    void theLogNamesTheDeviceThatDeletedAndHoldsNoTitle() throws Exception {
        agent.resumes = true;
        String[] chat = new String[1];
        List<String> logged = logged(() -> {
            Client laptop = connect("laptop");
            chat[0] = laptop.newChat("secret");
            laptop.idle(chat[0]);
            agent.deleting = () -> DeleteOutcome.BUSY;
            laptop.delete(chat[0]);
            laptop.next(ProtocolMessage.Error.class);
            agent.deleting = () -> DeleteOutcome.GONE;
            laptop.delete(chat[0]);
            laptop.next(SessionDeleted.class);
        });

        String one = chat[0];
        assertThat(logged).containsExactly("A chat is created: " + one,
                "A new session is started for chat " + one,
                "The live session of chat " + one + " is ended: the chat is deleted",
                "Chat " + one + " could not be deleted on laptop: another program holds the agent's record",
                "Chat " + one + " is deleted on laptop; the agent's record was not found");
    }

    /** What the data directory still holds of the chat, also in the registry. */
    private List<String> filesOf(String sessionId) throws IOException {
        try (Stream<Path> files = Files.walk(data.data())) {
            List<String> left = new ArrayList<>();
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                if (file.getFileName().toString().contains(sessionId)
                        || Files.readString(file).contains(sessionId)) {
                    left.add(file.getFileName().toString());
                }
            }
            return left;
        }
    }

    /** Waits also for the threads that others start meanwhile: an iterator would not see them. */
    private void everyThreadEnds() throws InterruptedException {
        for (int i = 0; i < threads.size(); i++) {
            assertThat(threads.get(i).join(Duration.ofSeconds(5))).isTrue();
        }
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** {@code S-SES-13}. */
    @Test
    @Tag("SES-28")
    @Tag("SES-35")
    void aResetReachesTheChatsOfEveryFolderAndTheirTimelines() throws Exception {
        Client laptop = connect("laptop");
        String other = laptop.newChat("in a");
        laptop.idle(other);
        laptop.send(new SessionModeSet(other, "sandbox"));
        laptop.next(SessionChanged.class);
        restart(B);
        laptop = connect("laptop");
        String one = laptop.newChat("in b");
        laptop.idle(one);
        laptop.send(new SessionModeSet(one, "sandbox"));
        laptop.next(SessionChanged.class);

        assertThat(chats.deviceRevoked(device -> false, Instant.now())).isEqualTo(2);

        assertThat(kinds(laptop.history(one))).endsWith("Mode sandbox owner laptop", "Mode ask reset null");
        restart(A);
        laptop = connect("laptop");
        laptop.open(other);
        assertThat(kinds(laptop.history(other))).endsWith("Mode sandbox owner laptop", "Mode ask reset null");
        assertThat(laptop.list()).extracting(SessionSummary::modeId).containsExactly("ask");
    }

    @Test
    @Tag("SES-35")
    @Tag("SES-32")
    void aResetAnEarlierRunCouldNotSaveIsDoneAtStart() throws Exception {
        Client laptop = connect("laptop");
        String early = laptop.newChat("early");
        laptop.idle(early);
        laptop.send(new SessionModeSet(early, "sandbox"));
        laptop.next(SessionChanged.class);
        Instant revocation = Instant.now();
        Thread.sleep(5);
        String late = laptop.newChat("late");
        laptop.idle(late);
        laptop.send(new SessionModeSet(late, "sandbox"));
        laptop.next(SessionChanged.class);
        chats.shutDown();

        start(A, Optional.of(revocation));

        assertThat(connect("laptop").list()).extracting(SessionSummary::modeId).containsExactly("ask", "sandbox");
    }

    @Test
    @Tag("SES-2")
    void aChatThatCannotBeSavedIsNotCreated() throws Exception {
        Client laptop = connect("laptop");
        Files.move(data.data(), temp.resolve("moved"));

        laptop.send(UserMessage.ofDraft("draft", "hi", "ask"));

        assertThat(laptop.next(ProtocolMessage.class))
                .isEqualTo(new ProtocolMessage.Error(null, "draft", ErrorCode.CHAT_NOT_CREATED,
                        "The chat could not be created"));
        assertThat(laptop.list()).isEmpty();
        assertThat(agent.started).hasValue(0);
    }

    @Test
    @Tag("SES-16")
    void aTextThatCannotBeKeptIsNotSentToTheAgent() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        Files.move(data.data().resolve("timelines"), temp.resolve("moved"));

        laptop.send(new UserMessage(one, "lost", "ask"));

        assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(one,
                ErrorCode.TEXT_NOT_KEPT, "The text could not be kept in the chat and was not sent to the agent"));
        assertThat(agent.texts).containsExactly("hello");
    }

    @Test
    @Tag("SES-28")
    void aModeThatCannotBeSavedStaysAsItWas() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        Files.move(data.data(), temp.resolve("moved"));

        laptop.send(new SessionModeSet(one, "sandbox"));

        assertThat(laptop.next(ProtocolMessage.Error.class))
                .isEqualTo(new ProtocolMessage.Error(one, ErrorCode.MODE_NOT_SAVED,
                        "The mode of the chat could not be saved"));
        assertThat(laptop.list()).extracting(SessionSummary::modeId).containsExactly("ask");
    }

    @Test
    @Tag("SES-16")
    @Tag("MSG-9")
    void aFailedAnswerIsKeptAsFailed() throws Exception {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "so far"));
            throw new IllegalStateException("broken");
        };
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("hello");

        assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(
                new ProtocolMessage.Error(one, ErrorCode.AGENT_FAILED, "The agent could not answer"));
        laptop.idle(one);

        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent so far failed");
        // Only the sender gets the error; the others see that the answer is over.
        phone.idle(one);
        assertThat(phone.all).noneMatch(ProtocolMessage.Error.class::isInstance);
    }

    /** {@code S-SES-9}. */
    @Test
    @Tag("SES-25")
    @Tag("LOG-5")
    void aDeviceCreatesThirtyChatsInAMinute() throws Exception {
        now = Instant.parse("2026-12-19T10:00:00Z");
        List<String> logged = logged(() -> {
            Client laptop = connect("laptop");
            for (int i = 0; i < 30; i++) {
                // One after another, so that they do not reach the limit of live sessions.
                laptop.idle(laptop.newChat("chat " + i));
            }
            now = now.plusSeconds(59);
            // Another connection of the device does not help, another device is not held up.
            Client tab = connect("laptop");
            for (int i = 0; i < 2; i++) {
                tab.send(UserMessage.ofDraft("draft", "one more", "ask"));
                assertThat(tab.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(null, "draft",
                        ErrorCode.TOO_MANY_NEW_CHATS, "Too many new chats; try again in a minute"));
            }
            connect("phone").newChat("from the phone");
            assertThat(tab.list()).hasSize(31);

            now = now.plusSeconds(1);
            tab.newChat("a minute later");
        });

        assertThat(logged).filteredOn(line -> line.startsWith("A limit")).containsExactly(
                "A limit of chats is reached: 16 chats open in one connection (from laptop)",
                "A limit of chats is reached: 30 new chats from one device in a minute (from laptop)");
    }

    @Test
    @Tag("SES-25")
    @Tag("SES-22")
    void theSeventeenthOpenChatClosesTheOneUsedLeastRecently() throws Exception {
        Client laptop = connect("laptop");
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            created.add(laptop.newChat("chat " + i));
            laptop.idle(created.getLast());
        }
        // The first is written in and the second opened again, so the third is the oldest.
        laptop.send(new UserMessage(created.get(0), "again", "ask"));
        laptop.idle(created.get(0));
        laptop.open(created.get(1));

        List<String> logged = logged(() -> laptop.newChat("one more"));

        laptop.send(new SessionHistory(created.get(2), null));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_NOT_OPEN);
        for (String open : List.of(created.get(0), created.get(1), created.get(3))) {
            laptop.history(open);
        }
        assertThat(logged).contains("A limit of chats is reached: 16 chats open in one connection (from laptop)");

        // A chat that was closed makes room by itself.
        laptop.send(new SessionClose(created.get(5)));
        laptop.open(created.get(2));
        laptop.history(created.get(3));
    }

    @Test
    @Tag("SES-25")
    @Tag("SES-15")
    void theNinthLiveSessionTakesThePlaceOfTheOneUsedLeastRecently() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            created.add(laptop.newChat(i == 0 ? "approve: waits" : "chat " + i));
            if (i > 0) {
                laptop.idle(created.getLast());
            }
        }
        laptop.send(new UserMessage(created.get(1), "used again", "ask"));
        laptop.idle(created.get(1));
        assertThat(agent.ended).isEmpty();

        List<String> logged = logged(() -> laptop.idle(laptop.newChat("ninth")));

        await(() -> agent.ended.size() == 1);
        // The first has a request open and the second was used again, so the third had to go.
        assertThat(logged).contains("The live session of chat " + created.get(2) + " is ended: limit");
        // It goes on with its context when it is written in again.
        laptop.send(new UserMessage(created.get(2), "again", "ask"));
        laptop.idle(created.get(2));
        assertThat(agent.resumed).containsExactly("external-3");
    }

    @Test
    @Tag("SES-25")
    void aTextIsRefusedWhileEveryLiveSessionIsInUse() throws Exception {
        Client laptop = connect("laptop");
        List<AgentApprovalRequest> requests = new ArrayList<>();
        List<String> waiting = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            waiting.add(laptop.newChat("approve: " + i));
            requests.add(laptop.next(AgentApprovalRequest.class));
        }

        String[] refused = new String[1];
        List<String> logged = logged(() -> {
            refused[0] = laptop.newChat("ninth");
            assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(refused[0],
                    ErrorCode.TOO_MANY_ANSWERS,
                            "Too many chats have an answer under way; send the text again when one has ended"));
        });
        String ninth = refused[0];
        assertThat(logged).contains("A limit of chats is reached: 8 live sessions (from " + ninth + ")");
        assertThat(agent.started).hasValue(8);
        assertThat(laptop.history(ninth)).isEmpty();
        laptop.answer(waiting.get(3), requests.get(3), "allow");
        laptop.idle(waiting.get(3));
        laptop.send(new UserMessage(ninth, "ninth", "ask"));
        laptop.idle(ninth);
        assertThat(kinds(laptop.history(ninth))).containsExactly("User ninth", "Agent You said: ninth end");
    }

    @Test
    @Tag("SES-25")
    void aSessionWhoseAnswerHasEndedMakesRoomBeforeTheAgentIsDoneWithTheTurn() throws Exception {
        Client laptop = connect("laptop");
        for (int i = 0; i < 7; i++) {
            laptop.newChat("approve: " + i);
            laptop.next(AgentApprovalRequest.class);
        }
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.End("m1"));
            // The clients know that the answer has ended; the agent is slow to return.
            agent.waitForAWord();
        };
        laptop.idle(laptop.newChat("eighth"));
        agent.script = null;

        laptop.idle(laptop.newChat("ninth"));

        assertThat(laptop.all).noneMatch(ProtocolMessage.Error.class::isInstance);
    }

    @Test
    @Tag("SES-25")
    void aSessionThatIsNotRaisedTakesNoPlace() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.connection.end();
        Client again = connect("laptop");
        again.open(one);
        agent.busy = true;
        for (int i = 0; i < 9; i++) {
            again.send(new UserMessage(one, "busy", "ask"));
            again.next(SessionBusy.class);
        }
        agent.busy = false;

        for (int i = 0; i < 8; i++) {
            again.newChat("approve: " + i);
            again.next(AgentApprovalRequest.class);
        }

        assertThat(again.all).noneMatch(ProtocolMessage.Error.class::isInstance);
    }

    @Test
    @Tag("SES-25")
    @Tag("SES-16")
    void aFullTimelineTakesNoTextAndWhatStillFitsOfAnAnswer() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        Path timeline = data.data().resolve("timelines").resolve(one + ".jsonl");
        long room = 400;
        Files.write(timeline, new byte[(int) (16 * 1024 * 1024 - room - Files.size(timeline))],
                StandardOpenOption.APPEND);
        // The text fits, the long answer does not, and the short change of the mode after it would not be lost.
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.READ, "x".repeat(400),
                    AgentEvent.ToolStatus.DONE));
            listener.accept(new AgentEvent.Delta("m1", "short"));
            listener.accept(new AgentEvent.End("m1"));
        };

        List<String> logged = logged(() -> {
            laptop.send(new UserMessage(one, "fits", "ask"));
            laptop.idle(one);
            laptop.send(new UserMessage(one, "x".repeat(400), "ask"));
            assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(one,
                    ErrorCode.TEXT_NOT_KEPT, "The text could not be kept in the chat and was not sent to the agent"));
        });

        assertThat(kinds(laptop.history(one))).endsWith("User fits", "Agent short end");
        assertThat(agent.texts).containsExactly("hello", "fits");
        assertThat(logged).filteredOn(line -> line.startsWith("A limit")).containsExactly(
                "A limit of chats is reached: the size of timelines (from " + one + ")");
        assertThat(logged).noneMatch(line -> line.contains("cannot be written"));
    }

    @Test
    @Tag("SES-25")
    void withAllTimelinesFullNoChatTakesAText() throws Exception {
        chats.shutDown();
        Path timelines = Files.createDirectories(data.data().resolve("timelines"));
        try (RandomAccessFile other = new RandomAccessFile(
                timelines.resolve("00000000-0000-4000-8000-00000000000f.jsonl").toFile(), "rw")) {
            // A sparse file: it takes no room on the disk.
            other.setLength(1024L * 1024 * 1024);
        }
        start(A, Optional.empty());
        Client laptop = connect("laptop");

        String one = laptop.newChat("hello");

        assertThat(laptop.next(ProtocolMessage.Error.class).sessionId()).isEqualTo(one);
        assertThat(agent.texts).isEmpty();
    }

    @Test
    @Tag("LOG-2")
    @Tag("SES-26")
    @Tag("SES-5")
    void theLifeOfAChatIsInTheLogWithoutItsContent() throws Exception {
        agent.resumes = true;
        String[] chat = new String[1];
        List<String> logged = logged(() -> {
            Client laptop = connect("laptop");
            chat[0] = laptop.newChat("secret-text");
            laptop.idle(chat[0]);
            laptop.connection.end();
            laptop = connect("laptop");
            laptop.open(chat[0]);
            agent.busy = true;
            laptop.send(new UserMessage(chat[0], "secret-text", "ask"));
            laptop.next(SessionBusy.class);
            agent.busy = false;
            laptop.send(new UserMessage(chat[0], "secret-text", "ask"));
            laptop.idle(chat[0]);
            laptop.connection.end();
            laptop = connect("laptop");
            laptop.open(chat[0]);
            agent.gone = true;
            laptop.send(new UserMessage(chat[0], "approve: secret-text", "ask"));
            laptop.next(AgentApprovalRequest.class);
            chats.deviceRevoked(device -> true, Instant.now());
            laptop.idle(chat[0]);
            connect("phone");
            agent.gone = false;
            laptop.sendOnceLetGo(chat[0], "secret-text");
            laptop.send(new SessionClose(chat[0]));
            await(() -> agent.ended.size() == 4);
            laptop.open(chat[0]);
            laptop.send(new UserMessage(chat[0], "approve: secret-text", "ask"));
            laptop.next(AgentApprovalRequest.class);
            // Killed: the next start finds the answer under way.
            start(A, Optional.empty());
        });

        String one = chat[0];
        assertThat(logged).containsExactly(
                "A chat is created: " + one,
                "A new session is started for chat " + one,
                "The live session of chat " + one + " is ended: no client",
                "The session of chat " + one + " is busy",
                "The session of chat " + one + " is resumed",
                "The live session of chat " + one + " is ended: no client",
                "A new session is started for chat " + one,
                "The agent does not remember chat " + one + ": its session is gone",
                "The live session of chat " + one + " is ended: revoked device",
                "The session of chat " + one + " is resumed",
                "The live session of chat " + one + " is ended: idle",
                "The session of chat " + one + " is resumed",
                "Chats marked interrupted at start: 1");
        assertThat(logged).noneMatch(line -> line.contains("secret") || line.contains("external-"));
    }

    @Test
    @Tag("SES-10")
    void aNewChatWhoseFirstTextIsOnItsWayWhenTheServiceStopsIsInterruptedAndWritesNothingLater() throws Exception {
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileStarting = () -> {
            starting.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        String one = connect("laptop").newChat("hello");
        assertThat(starting.await(5, TimeUnit.SECONDS)).isTrue();

        chats.shutDown();
        Path registry = data.data().resolve(JsonSessionStore.FILE_NAME);
        String left = Files.readString(registry);
        // The agent has started its session only now, and the chat finds out that the service has stopped.
        release.countDown();
        everyThreadEnds();

        assertThat(Files.readString(registry)).isEqualTo(left);
        start(A, Optional.empty());
        Client laptop = connect("laptop");
        assertThat(laptop.list()).extracting(SessionSummary::state).containsExactly("interrupted");
        laptop.open(one);
        assertThat(kinds(laptop.history(one))).containsExactly("Note interrupted");
    }

    @Test
    @Tag("LOG-2")
    @Tag("SES-32")
    void theLogSaysWhyAnAgentForgotAndWhichModeIsNotTaken() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        laptop.send(new SessionModeSet(one, "sandbox"));
        laptop.next(SessionChanged.class);
        agent.modes = agent.modes().stream().filter(Mode::safe).toList();

        List<String> logged = logged(() -> {
            restart(A);
            Client again = connect("laptop");
            again.open(one);
            again.send(new UserMessage(one, "again", "ask"));
            again.idle(one);
        });

        assertThat(logged).containsExactly("The live session of chat " + one + " is ended: the service stops",
                "The mode of chat " + one + ", sandbox, is not available; the safe one is taken",
                "A new session is started for chat " + one,
                "The agent does not remember chat " + one + ": no external id");
    }

    private interface Step {
        void run() throws Exception;
    }

    /** What the chats write to the log while {@code step} runs. */
    private static List<String> logged(Step step) throws Exception {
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
        List<Logger> loggers = List.of(Logger.getLogger(Chats.class.getName()),
                Logger.getLogger(Chats.class.getPackageName() + ".Chat"));
        loggers.forEach(logger -> logger.addHandler(collect));
        try {
            step.run();
        } finally {
            loggers.forEach(logger -> logger.removeHandler(collect));
        }
        return lines;
    }

    private static String text(SessionHistoryPage page) {
        StringBuilder text = new StringBuilder();
        page.entries().stream().filter(TimelineEntry.Agent.class::isInstance)
                .forEach(entry -> text.append(((TimelineEntry.Agent) entry).text()));
        return text.toString();
    }

    /** Each entry in a few words: its kind and what tells it apart. */
    // Subchats

    /** From now on the agent forks and resumes sessions. */
    private void forkingAgent() throws Exception {
        agent.resumes = true;
        agent.forks = true;
        restart(A);
    }

    /** {@code S-SES-18}. */
    @Test
    @Tag("SES-46")
    @Tag("SES-47")
    @Tag("SES-48")
    @Tag("SES-49")
    @Tag("SES-4")
    @Tag("SES-20")
    @Tag("SES-26")
    void aSubchatKnowsTheConversationAndTheMainChatGoesOn() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String main = laptop.newChat("dates as agreed");
        laptop.idle(main);
        laptop.send(new SessionModeSet(main, "sandbox"));
        laptop.send(new UserMessage(main, "approve: more", "sandbox"));
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);

        SessionSummary[] subchat = new SessionSummary[1];
        List<String> logged = logged(() -> {
            subchat[0] = laptop.subchat(main, "recall: Export it");
            laptop.idle(subchat[0].sessionId());
        });

        String id = subchat[0].sessionId();
        assertThat(subchat[0]).returns(main, SessionSummary::mainSessionId).returns(false, SessionSummary::withoutFork)
                .returns("recall: Export it", SessionSummary::title).returns("ask", SessionSummary::modeId)
                .returns("answering", SessionSummary::state);
        assertThat(agent.forked).containsExactly("external-1");
        assertThat(kinds(laptop.history(id))).containsExactly("User recall: Export it",
                "Agent I remember: dates as agreed end");
        assertThat(phone.next(SessionChanged.class)).isNotNull();
        assertThat(phone.list()).extracting(SessionSummary::sessionId, SessionSummary::mainSessionId,
                SessionSummary::state).containsExactly(tuple(main, null, "waiting"), tuple(id, main, "idle"));
        assertThat(logged).contains("Subchat " + id + " of chat " + main
                + " is created on laptop: mode ask, that of the main chat sandbox, with a fork");
        assertThat(String.join("\n", logged)).doesNotContain("Export", "agreed", "external-", "fork-");

        laptop.answer(main, request, "allow");
        laptop.idle(main);
        assertThat(kinds(laptop.history(main))).last().isEqualTo("Agent You said: more end");
        // Each chat has a session of its own, also after a restart.
        restart(A);
        Client again = connect("laptop");
        again.open(id);
        again.send(new UserMessage(id, "go on", "ask"));
        again.idle(id);
        assertThat(agent.resumed).containsExactly("fork-1");
    }

    /** {@code S-SES-19}, step 4. */
    @Test
    @Tag("SES-48")
    @Tag("SES-54")
    void withoutAnEndedAnswerOrAForkASubchatStartsAnew() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String waiting = laptop.newChat("approve: hello");
        laptop.next(AgentApprovalRequest.class);

        SessionSummary early = laptop.subchat(waiting, "recall: it");
        laptop.idle(early.sessionId());
        String ended = laptop.newChat("hello");
        laptop.idle(ended);
        laptop.sendSubchat(ended, "recall: it", "ask", true);
        SessionSummary asked = laptop.next(SessionOpened.class).summary();
        laptop.idle(asked.sessionId());
        agent.forks = false;
        restart(A);
        laptop = connect("laptop");
        SessionSummary unable = laptop.subchat(ended, "recall: it");
        laptop.idle(unable.sessionId());

        assertThat(List.of(early, asked, unable)).extracting(SessionSummary::mainSessionId,
                SessionSummary::withoutFork).containsExactly(tuple(waiting, true), tuple(ended, true),
                        tuple(ended, true));
        assertThat(agent.forked).isEmpty();
        assertThat(kinds(laptop.history(unable.sessionId()))).last().isEqualTo("Agent I remember:  end");
        assertThat(laptop.list()).filteredOn(chat -> Boolean.TRUE.equals(chat.withoutFork())).hasSize(3);
    }

    @Test
    @Tag("SES-54")
    @Tag("SES-20")
    void aChatCanBeForkedOnceAnAnswerHasEndedInWhateverWay() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String one = laptop.newChat("approve: one");
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        assertThat(laptop.list().getFirst().canFork()).isFalse();
        laptop.answer(one, request, "allow");
        SessionSummary summary;
        do {
            summary = laptop.next(SessionChanged.class).summary();
        } while (!summary.state().equals("idle"));
        assertThat(summary.canFork()).isTrue();
        String stopped = laptop.newChat("approve: two");
        laptop.next(AgentApprovalRequest.class);
        laptop.send(new TurnStop(stopped));
        laptop.idle(stopped);
        String cut = laptop.newChat("approve: three");
        laptop.next(AgentApprovalRequest.class);
        assertThat(laptop.list()).extracting(SessionSummary::sessionId, SessionSummary::canFork)
                .containsExactly(tuple(one, true), tuple(stopped, true), tuple(cut, false));

        restart(A);
        assertThat(connect("laptop").list()).extracting(SessionSummary::canFork).containsOnly(true);
        agent.forks = false;
        restart(A);
        assertThat(connect("laptop").list()).extracting(SessionSummary::canFork).containsOnly(false);
    }

    /** {@code S-SES-19}, steps 1 to 3. */
    @Test
    @Tag("SES-48")
    @Tag("SES-26")
    void aForkThatFailsCreatesNoChatAndLetsThePicturesGo() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("fork: fails");
        laptop.idle(main);
        picture("laptop", 1, PNG);

        List<String> logged = logged(() -> {
            laptop.sendSubchat(main, "look", "ask", null, pictureId(1));
            assertThat(laptop.refusal()).isEqualTo(ErrorCode.FORK_UNAVAILABLE);
            everyThreadEnds();
        });
        agent.whileForking = () -> {
            throw new IllegalStateException("external-1 is silent");
        };
        logged.addAll(logged(() -> {
            laptop.sendSubchat(main, "look", "ask", null, pictureId(1));
            assertThat(laptop.refusal()).isEqualTo(ErrorCode.FORK_UNAVAILABLE);
            everyThreadEnds();
        }));

        assertThat(logged).containsOnly("A subchat of chat " + main + " could not be created on laptop: no fork");
        assertThat(laptop.list()).extracting(SessionSummary::sessionId).containsExactly(main);
        assertThat(agent.started).hasValue(1);
        laptop.sendSubchat(main, "look", "ask", true, pictureId(1));
        SessionSummary subchat = laptop.next(SessionOpened.class).summary();
        laptop.idle(subchat.sessionId());
        assertThat(subchat.withoutFork()).isTrue();
        assertThat(kinds(laptop.history(subchat.sessionId()))).hasSize(2);
    }

    @Test
    @Tag("SES-47")
    @Tag("SES-46")
    @Tag("SES-50")
    @Tag("SES-3")
    void aSubchatIsRefusedAtOnceWhereThereCanBeNone() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String elsewhere = laptop.newChat("in a");
        laptop.idle(elsewhere);
        restart(B);
        laptop = connect("laptop");
        String main = laptop.newChat("in b");
        laptop.idle(main);
        String subchat = laptop.subchat(main, "sub").sessionId();
        laptop.idle(subchat);

        laptop.sendSubchat(elsewhere, "hi", "ask", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.UNKNOWN_CHAT);
        laptop.sendSubchat(subchat, "hi", "ask", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.INVALID_MESSAGE);
        laptop.sendSubchat(main, "hi", "of-nobody", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.MODE_UNAVAILABLE);
        laptop.sendSubchat(main, "hi", "ask", null, pictureId(7));
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.PICTURE_GONE);
        laptop.send(new UserMessage(null, "draft", "hi", "sandbox", null, main, "an-old-one", null));
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.CHAT_MODE_CHANGED);
        assertThat(agent.forked).hasSize(1);
        assertThat(laptop.list()).hasSize(2);

        // The safe mode needs no choice of the owner, so an old reset does not matter.
        laptop.send(new UserMessage(null, "draft", "hi", "ask", null, main, "an-old-one", null));
        laptop.idle(laptop.next(SessionOpened.class).sessionId());
    }

    @Test
    @Tag("SES-50")
    @Tag("SES-27")
    void aSubchatStartsInTheModeOfItsMessageAndLeavesTheOthersAlone() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);

        laptop.sendSubchat(main, "sub", "sandbox", null);
        String subchat = laptop.next(SessionOpened.class).sessionId();
        laptop.idle(subchat);

        assertThat(laptop.list()).extracting(SessionSummary::modeId).containsExactly("ask", "sandbox");
        assertThat(newChats.id()).isEqualTo("ask");
        restart(A);
        assertThat(connect("laptop").list()).extracting(SessionSummary::modeId).containsExactly("ask", "sandbox");
    }

    @Test
    @Tag("SES-48")
    @Tag("SES-49")
    void anAgentThatDoesNotStartLeavesNoSubchat() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        agent.whileStarting = () -> {
            throw new IllegalStateException("no");
        };

        laptop.sendSubchat(main, "sub", "ask", true);

        assertThat(laptop.refusal()).isEqualTo(ErrorCode.AGENT_FAILED);
        assertThat(laptop.list()).hasSize(1);
    }

    /** What happens while the agent forks the session, and what then becomes of the subchat. */
    private List<String> whileForking(Client client, String main, String modeId, Step step) throws Exception {
        CountDownLatch forking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileForking = () -> {
            forking.countDown();
            waitFor(release);
        };
        return logged(() -> {
            client.sendSubchat(main, "secret", modeId, null);
            assertThat(forking.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                step.run();
            } finally {
                release.countDown();
            }
            everyThreadEnds();
        });
    }

    @Test
    @Tag("SES-55")
    @Tag("SES-47")
    void whileTheAgentForksTheConnectionGoesOn() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        laptop.send(new UserMessage(main, "approve: more", "ask"));
        laptop.next(AgentApprovalRequest.class);

        whileForking(laptop, main, "ask", () -> {
            laptop.send(new TurnStop(main));
            assertThat(laptop.next(AgentMessageStopped.class).sessionId()).isEqualTo(main);
        });

        assertThat(laptop.next(SessionOpened.class).summary().mainSessionId()).isEqualTo(main);
    }

    @Test
    @Tag("SES-49")
    @Tag("SES-47")
    @Tag("SES-26")
    void aMainChatDeletedMeanwhileLeavesNoSubchatAndNoFork() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);

        List<String> logged = whileForking(laptop, main, "ask", () -> {
            laptop.delete(main);
            assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(main);
        });

        assertThat(laptop.refusal()).isEqualTo(ErrorCode.UNKNOWN_CHAT);
        assertThat(laptop.list()).isEmpty();
        assertThat(agent.steps).endsWith("end", "delete fork-1");
        assertThat(logged).contains("A subchat of chat " + main + " could not be created on laptop: "
                + "there is no main chat any more; the record of its fork is deleted");
        assertThat(String.join("\n", logged)).doesNotContain("secret", "fork-1", "external-");
    }

    @Test
    @Tag("SES-49")
    @Tag("SES-47")
    @Tag("SES-42")
    void noSubchatIsCreatedFromAChatThatIsBeingDeleted() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        CountDownLatch release = new CountDownLatch(1);

        whileForking(laptop, main, "ask", () -> {
            agent.deleting = () -> {
                waitFor(release);
                return DeleteOutcome.BUSY;
            };
            laptop.delete(main);
            laptop.sendSubchat(main, "hi", "ask", null);
            assertThat(laptop.refusal()).isEqualTo(ErrorCode.CHAT_DELETING);
            // The other one gets its fork while the deletion waits for the agent.
            Thread.ofVirtual().start(() -> {
                try {
                    laptop.refusal();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    release.countDown();
                }
            });
        });

        assertThat(laptop.list()).extracting(SessionSummary::sessionId).containsExactly(main);
    }

    /** {@code S-SES-20}, step 3. */
    @Test
    @Tag("SES-50")
    @Tag("SES-49")
    @Tag("SES-35")
    void aResetMeanwhileLetsOnlyTheSafeModeThrough() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        Step revocation = () -> chats.deviceRevoked(device -> false, Instant.now());

        List<String> logged = whileForking(laptop, main, "sandbox", revocation);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.CHAT_MODE_CHANGED);
        assertThat(laptop.list()).hasSize(1);
        assertThat(agent.steps).containsExactly("end", "delete fork-1");
        assertThat(logged).contains("A subchat of chat " + main + " could not be created on laptop: "
                + "free modes were reset; the record of its fork is deleted");

        whileForking(laptop, main, "ask", revocation);
        assertThat(laptop.next(SessionOpened.class).summary().modeId()).isEqualTo("ask");
    }

    /** A client may learn the new id of the reset before every chat is in the safe mode. */
    @Test
    @Tag("SES-50")
    @Tag("SES-35")
    void inTheMiddleOfAResetNoSubchatStartsInAFreeMode() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        String free = laptop.newChat("in a free mode");
        laptop.idle(free);
        laptop.send(new SessionModeSet(free, "sandbox"));
        laptop.next(SessionChanged.class);
        String before = newChats.resetId();
        AtomicReference<ProtocolMessage> reply = new AtomicReference<>();
        // The reset goes on only once the phone has its answer.
        laptop.meanwhile = message -> {
            if (message instanceof SessionChanged && reply.get() == null) {
                phone.received.clear();
                phone.sendSubchat(main, "hi", "sandbox", null);
                try {
                    reply.set(phone.received.poll(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };

        chats.deviceRevoked(device -> false, Instant.now());

        assertThat(reply.get()).isInstanceOfSatisfying(ProtocolMessage.Error.class,
                error -> assertThat(error.code()).isEqualTo(ErrorCode.CHAT_MODE_CHANGED));
        assertThat(newChats.resetId()).isNotEqualTo(before);
        assertThat(connect("tablet").list()).extracting(SessionSummary::modeId).containsExactly("ask", "ask");
    }

    @Test
    @Tag("SES-49")
    void aDeviceRevokedMeanwhileCreatesNoSubchat() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String main = laptop.newChat("hello");
        laptop.idle(main);

        List<String> logged = whileForking(phone, main, "ask", phone.connection::revoke);

        assertThat(laptop.list()).extracting(SessionSummary::sessionId).containsExactly(main);
        assertThat(agent.steps).containsExactly("end", "delete fork-1");
        assertThat(logged).contains("A subchat of chat " + main + " could not be created on phone: "
                + "the device was revoked or has left; the record of its fork is deleted");
    }

    @Test
    @Tag("SES-49")
    void aSubchatThatCannotBeSavedIsNotCreatedAndItsForkIsDeleted() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);

        whileForking(laptop, main, "ask", () -> Files.move(data.data(), temp.resolve("moved")));

        assertThat(laptop.refusal()).isEqualTo(ErrorCode.CHAT_NOT_CREATED);
        assertThat(laptop.list()).hasSize(1);
        assertThat(agent.steps).containsExactly("end", "delete fork-1");
        Files.move(temp.resolve("moved"), data.data());
    }

    /** A main chat and two subchats of it, all with nothing under way. */
    private List<String> group(Client client) throws Exception {
        String main = client.newChat("hello");
        client.idle(main);
        List<String> group = new ArrayList<>(List.of(main));
        for (String text : List.of("one", "two")) {
            group.add(client.subchat(main, text).sessionId());
            client.idle(group.getLast());
        }
        return group;
    }

    private static List<Boolean> archived(Client client) throws Exception {
        return client.list().stream().map(SessionSummary::archived).toList();
    }

    /** {@code S-SES-21}. */
    @Test
    @Tag("SES-52")
    @Tag("SES-39")
    @Tag("SES-40")
    @Tag("SES-51")
    @Tag("LOG-2")
    void aMainChatGoesIntoTheArchiveAndComesBackWithItsSubchats() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        String other = laptop.newChat("another chat");
        laptop.idle(other);
        laptop.send(new SessionPinSet(group.getFirst(), true));
        Client phone = connect("phone");
        agent.steps.clear();

        List<String> logged = logged(() -> {
            phone.send(new SessionArchiveSet(group.getFirst(), true));
            everyThreadEnds();
        });

        assertThat(phone.list()).extracting(SessionSummary::archived, SessionSummary::pinned).containsExactly(
                tuple(true, false), tuple(true, false), tuple(true, false), tuple(false, false));
        assertThat(agent.moved).containsExactlyInAnyOrder("archive external-1", "archive fork-1", "archive fork-2");
        assertThat(agent.steps).filteredOn("end"::equals).hasSize(3);
        assertThat(logged).contains("Chat " + group.get(0) + " is archived on phone",
                "Chat " + group.get(1) + " is archived on phone", "Chat " + group.get(2) + " is archived on phone");

        // Any chat of the group takes all of them out, also after a restart.
        restart(A);
        laptop = connect("laptop");
        assertThat(archived(laptop)).containsExactly(true, true, true, false);
        agent.moved.clear();
        laptop.send(new SessionArchiveSet(group.get(2), false));
        everyThreadEnds();
        assertThat(archived(laptop)).containsExactly(false, false, false, false);
        assertThat(agent.moved).containsExactlyInAnyOrder("unarchive external-1", "unarchive fork-1",
                "unarchive fork-2");
    }

    @Test
    @Tag("SES-52")
    @Tag("SES-39")
    void aGroupWithAnAnswerUnderWayStaysWhereItIs() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        laptop.send(new UserMessage(group.get(2), "approve: more", "ask"));
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);

        laptop.send(new SessionArchiveSet(group.getFirst(), true));

        assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(group.getFirst(),
                ErrorCode.CHAT_BUSY, "A chat of the group has an answer under way"));
        assertThat(archived(laptop)).containsExactly(false, false, false);
        assertThat(agent.moved).isEmpty();
        // Its neighbour goes alone.
        laptop.send(new SessionArchiveSet(group.get(1), true));
        assertThat(archived(laptop)).containsExactly(false, true, false);
        laptop.answer(group.get(2), request, "allow");
        laptop.idle(group.get(2));
    }

    @Test
    @Tag("SES-52")
    void aSubchatIsArchivedAndTakenOutAlone() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);

        laptop.send(new SessionArchiveSet(group.get(1), true));
        assertThat(archived(laptop)).containsExactly(false, true, false);
        laptop.send(new SessionArchiveSet(group.get(1), false));
        assertThat(archived(laptop)).containsExactly(false, false, false);

        // A turn takes out only that one too.
        laptop.send(new SessionArchiveSet(group.get(1), true));
        laptop.send(new SessionArchiveSet(group.get(2), true));
        laptop.send(new UserMessage(group.getFirst(), "again", "ask"));
        laptop.idle(group.getFirst());
        assertThat(archived(laptop)).containsExactly(false, true, true);
        laptop.send(new UserMessage(group.get(1), "again", "ask"));
        laptop.idle(group.get(1));
        assertThat(archived(laptop)).containsExactly(false, false, true);
    }

    @Test
    @Tag("SES-52")
    @Tag("SES-39")
    @Tag("LOG-2")
    void aTurnInAnArchivedGroupTakesOutAllOfIt() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        // This one was archived before the others.
        laptop.send(new SessionArchiveSet(group.get(2), true));
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        everyThreadEnds();
        agent.moved.clear();

        // A text that starts no turn leaves them there.
        laptop.send(new UserMessage(group.get(1), "again", "sandbox"));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_MODE_CHANGED);
        everyThreadEnds();
        assertThat(archived(laptop)).containsExactly(true, true, true);
        agent.moved.clear();

        List<String> logged = logged(() -> {
            laptop.send(new UserMessage(group.get(1), "again", "ask"));
            laptop.idle(group.get(1));
            everyThreadEnds();
        });

        assertThat(archived(laptop)).containsExactly(false, false, false);
        assertThat(agent.moved).containsExactlyInAnyOrder("unarchive external-1", "unarchive fork-1",
                "unarchive fork-2");
        assertThat(logged).contains("Chat " + group.get(0) + " is unarchived by a new text on laptop",
                "Chat " + group.get(1) + " is unarchived by a new text on laptop",
                "Chat " + group.get(2) + " is unarchived by a new text on laptop");
        restart(A);
        assertThat(archived(connect("laptop"))).containsExactly(false, false, false);
    }

    /** The main chat may also go into the archive while the agent forks it. */
    @Test
    @Tag("SES-52")
    @Tag("SES-49")
    @Tag("LOG-2")
    void aNewSubchatTakesItsGroupOutOfTheArchive() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);

        List<String> logged = whileForking(laptop, group.getFirst(), "ask", () -> {
            laptop.send(new SessionArchiveSet(group.getFirst(), true));
            assertThat(archived(laptop)).containsExactly(true, true, true);
            await(() -> agent.moved.size() == 3);
        });

        assertThat(archived(laptop)).containsExactly(false, false, false, false);
        assertThat(agent.moved).containsExactlyInAnyOrder("archive external-1", "archive fork-1", "archive fork-2",
                "unarchive external-1", "unarchive fork-1", "unarchive fork-2");
        assertThat(logged).contains("Chat " + group.get(2) + " is unarchived by a new subchat on laptop");
        restart(A);
        assertThat(archived(connect("laptop"))).containsExactly(false, false, false, false);
    }

    @Test
    @Tag("SES-52")
    @Tag("SES-45")
    void aGroupWhosePlaceCannotBeSavedStaysThereAsAWhole() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        Path registry = data.data().resolve("sessions.json");
        Path aside = temp.resolve("sessions.json");

        // A folder in the place of the file: only the registry cannot be written.
        Step spoil = () -> {
            Files.move(registry, aside);
            Files.createDirectories(registry.resolve("in the way"));
        };
        Step mend = () -> {
            Files.delete(registry.resolve("in the way"));
            Files.delete(registry);
            Files.move(aside, registry);
        };
        spoil.run();
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(group.getFirst(),
                ErrorCode.CHAT_NOT_SAVED, "The change of the chat could not be saved"));
        assertThat(archived(laptop)).containsExactly(false, false, false);
        mend.run();

        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        assertThat(archived(laptop)).containsExactly(true, true, true);
        everyThreadEnds();
        agent.texts.clear();
        spoil.run();
        laptop.send(new SessionArchiveSet(group.get(1), false));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_NOT_SAVED);
        // A turn and a new subchat would take the group out too.
        laptop.send(new UserMessage(group.get(1), "again", "ask"));
        // With a code of the conversation, so that the client gives the text back.
        assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(group.get(1),
                ErrorCode.TEXT_NOT_KEPT, "The text could not be kept in the chat and was not sent to the agent"));
        laptop.sendSubchat(group.getFirst(), "three", "ask", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.CHAT_NOT_CREATED);
        assertThat(archived(laptop)).containsExactly(true, true, true);
        assertThat(agent.texts).isEmpty();
        assertThat(kinds(laptop.history(group.get(1)))).doesNotContain("User again");
        everyThreadEnds();
        mend.run();
        restart(A);
        assertThat(archived(connect("laptop"))).containsExactly(true, true, true);
    }

    @Test
    @Tag("SES-52")
    @Tag("SES-39")
    void aTextThatCannotBeKeptLeavesItsGroupInTheArchive() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        everyThreadEnds();
        Path timeline = data.data().resolve("timelines").resolve(group.get(1) + ".jsonl");
        Files.delete(timeline);
        Files.createDirectory(timeline);

        laptop.send(new UserMessage(group.get(1), "again", "ask"));

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.TEXT_NOT_KEPT);
        everyThreadEnds();
        assertThat(archived(laptop)).containsExactly(true, true, true);
        restart(A);
        assertThat(archived(connect("laptop"))).containsExactly(true, true, true);
    }

    /** The main chat came out, and the subchat went in alone, while its text waited for its turn. */
    @Test
    @Tag("SES-52")
    void aTurnInAChatThatCameOutMeanwhileLeavesALoneSubchatInTheArchive() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        String other = laptop.newChat("another chat");
        laptop.idle(other);
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        everyThreadEnds();
        AtomicInteger told = new AtomicInteger();
        // While the phone moves another chat, nobody else moves one.
        phone.meanwhile = message -> {
            if (told.getAndIncrement() > 0) {
                return;
            }
            laptop.send(new UserMessage(group.getFirst(), "again", "ask"));
            try {
                await(() -> threads.stream().anyMatch(thread -> thread.getState() == Thread.State.BLOCKED));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            phone.send(new SessionArchiveSet(group.getFirst(), false));
            phone.send(new SessionArchiveSet(group.get(1), true));
        };

        phone.send(new SessionArchiveSet(other, true));
        everyThreadEnds();

        assertThat(agent.texts).contains("again");
        assertThat(archived(laptop)).containsExactly(false, true, false, true);
    }

    @Test
    @Tag("SES-52")
    @Tag("SES-44")
    void theRecordOfADeletedChatIsNotMovedWithItsGroup() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        everyThreadEnds();
        agent.moved.clear();
        CountDownLatch release = new CountDownLatch(1);
        agent.deleting = () -> {
            waitFor(release);
            return DeleteOutcome.DELETED;
        };
        laptop.list();
        laptop.delete(group.get(1));

        laptop.send(new SessionArchiveSet(group.getFirst(), false));
        release.countDown();
        everyThreadEnds();

        assertThat(archived(laptop)).containsExactly(false, false);
        assertThat(agent.moved).containsExactlyInAnyOrder("unarchive external-1", "unarchive fork-2");
    }

    @Test
    @Tag("SES-52")
    @Tag("SES-42")
    void aGroupIsNotArchivedWhileAChatOfItIsBeingDeleted() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        CountDownLatch release = new CountDownLatch(1);
        agent.deleting = () -> {
            waitFor(release);
            return DeleteOutcome.DELETED;
        };
        laptop.delete(group.get(1));

        laptop.send(new SessionArchiveSet(group.getFirst(), true));

        // Of the chat that is being deleted, not of the one that is not.
        assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(group.get(1),
                ErrorCode.CHAT_DELETING, "The chat is being deleted"));
        release.countDown();
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(1));
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        assertThat(archived(laptop)).containsExactly(true, true);
    }

    // Deleting a group

    /** A deletion the agent is asked for and answers once {@code release} is open. */
    private CountDownLatch heldDeletion(CountDownLatch release, DeleteOutcome outcome) {
        CountDownLatch asked = new CountDownLatch(1);
        agent.deleting = () -> {
            asked.countDown();
            waitFor(release);
            return outcome;
        };
        return asked;
    }

    private static List<String> ids(List<SessionSummary> chats) {
        return chats.stream().map(SessionSummary::sessionId).toList();
    }

    /** {@code S-SES-22}, steps 1 and 2. */
    @Test
    @Tag("SES-53")
    @Tag("SES-44")
    @Tag("LOG-2")
    void aMainChatIsDeletedAfterItsSubchats() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        laptop.send(new SessionArchiveSet(group.get(1), true));
        everyThreadEnds();
        String waiting = laptop.subchat(group.getFirst(), "approve: three").sessionId();
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);
        String other = laptop.newChat("another chat");
        laptop.idle(other);
        List<SessionSummary> shown = laptop.list().subList(0, 4);

        List<String> logged = logged(() -> {
            laptop.deleteGroup(shown);
            for (String id : List.of(group.get(1), group.get(2), waiting, group.getFirst())) {
                assertThat(laptop.next(SessionDeleted.class)).isEqualTo(new SessionDeleted(id, false));
                assertThat(phone.next(SessionDeleted.class)).isEqualTo(new SessionDeleted(id, false));
            }
        });

        assertThat(laptop.all).anyMatch(message -> message instanceof AgentApprovalClosed closed
                && closed.requestId().equals(request.requestId()));
        assertThat(agent.steps).filteredOn(step -> step.startsWith("delete"))
                .containsExactly("delete fork-1", "delete fork-2", "delete fork-3", "delete external-1");
        assertThat(ids(laptop.list())).containsExactly(other);
        assertThat(logged).filteredOn(line -> line.contains(" is deleted on ")).hasSize(4)
                .allMatch(line -> line.endsWith(" is deleted on laptop; the agent's record is deleted"));
        everyThreadEnds();
        for (SessionSummary one : shown) {
            assertThat(filesOf(one.sessionId())).isEmpty();
        }
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-41")
    void aGroupThatIsNotTheOneTheOwnerWasShownIsNotDeleted() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        String other = laptop.newChat("another chat");
        laptop.idle(other);
        List<SessionSummary> all = laptop.list();
        SessionSummary main = all.get(0);
        SessionSummary one = all.get(1);
        SessionSummary two = all.get(2);
        SessionSummary alone = all.get(3);

        laptop.delete(main);
        laptop.delete(main, one);
        laptop.delete(main, one, one);
        laptop.delete(main, one, two, two);
        laptop.delete(main, one, alone);
        laptop.delete(main, one, two, alone);
        laptop.delete(alone, one);
        laptop.delete(one, two);
        for (String asked : List.of(main.sessionId(), main.sessionId(), main.sessionId(), main.sessionId(),
                main.sessionId(), main.sessionId(), other, one.sessionId())) {
            assertThat(laptop.next(ProtocolMessage.class)).isInstanceOfSatisfying(ProtocolMessage.Error.class,
                    error -> assertThat(error).returns(asked, ProtocolMessage.Error::sessionId)
                            .returns(ErrorCode.CHAT_CHANGED, ProtocolMessage.Error::code));
        }
        // A turn in a subchat since the question, also one that has ended.
        laptop.send(new UserMessage(group.get(2), "again", "ask"));
        laptop.idle(group.get(2));
        laptop.delete(main, one, two);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_CHANGED);
        // And a subchat more.
        List<SessionSummary> shown = laptop.list().subList(0, 3);
        laptop.idle(laptop.subchat(main.sessionId(), "three").sessionId());
        laptop.deleteGroup(shown);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_CHANGED);

        everyThreadEnds();
        assertThat(agent.steps).noneMatch(step -> step.startsWith("delete"));
        assertThat(laptop.list()).hasSize(5);
    }

    /** {@code S-SES-22}, step 3. */
    @Test
    @Tag("SES-53")
    @Tag("SES-43")
    @Tag("LOG-2")
    void aSubchatThatCannotBeDeletedKeepsTheRestOfItsGroup() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        group.add(laptop.subchat(group.getFirst(), "three").sessionId());
        laptop.idle(group.getLast());
        agent.deleting = () -> agent.steps.getLast().equals("delete fork-2") ? DeleteOutcome.BUSY
                : DeleteOutcome.DELETED;

        List<String> logged = logged(() -> {
            laptop.deleteGroup(laptop.list());
            assertThat(laptop.next(ProtocolMessage.Error.class)).isEqualTo(new ProtocolMessage.Error(
                    group.getFirst(), ErrorCode.AGENT_RECORD_BUSY, "Another program has the chat open"));
        });

        List<SessionSummary> left = laptop.list();
        assertThat(ids(left)).containsExactly(group.get(0), group.get(2), group.get(3));
        assertThat(left).extracting(SessionSummary::mainSessionId)
                .containsExactly(null, group.getFirst(), group.getFirst());
        String why = " could not be deleted on laptop: another program holds the agent's record";
        assertThat(logged).filteredOn(line -> line.contains("could not be deleted"))
                .containsExactly("Chat " + group.get(2) + why, "Chat " + group.getFirst() + why);
        // Nothing is held back in any of them.
        for (SessionSummary one : left) {
            laptop.send(new UserMessage(one.sessionId(), "again", "ask"));
            laptop.idle(one.sessionId());
        }
        agent.deleting = () -> DeleteOutcome.DELETED;
        laptop.deleteGroup(laptop.list());
        for (int i = 0; i < 3; i++) {
            laptop.next(SessionDeleted.class);
        }
        assertThat(laptop.list()).isEmpty();
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-42")
    @Tag("SES-47")
    void whileAGroupIsDeletedNothingChangesAnyOfItAndOtherDevicesJoin() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        Client tablet = connect("tablet");
        List<String> group = group(laptop);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch asked = heldDeletion(release, DeleteOutcome.BUSY);
        List<SessionSummary> shown = laptop.list();
        laptop.deleteGroup(shown);
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
        laptop.received.clear();

        for (String id : group) {
            laptop.send(new UserMessage(id, "again", "ask"));
            laptop.send(new SessionRename(id, "x"));
            laptop.send(new SessionArchiveSet(id, true));
            for (int i = 0; i < 3; i++) {
                assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(id,
                        ErrorCode.CHAT_DELETING, "The chat is being deleted"));
            }
        }
        laptop.sendSubchat(group.getFirst(), "three", "ask", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.CHAT_DELETING);
        phone.deleteGroup(shown);
        tablet.delete(shown.getLast());
        release.countDown();

        // Each hears of the chat it asked for.
        for (Client client : List.of(laptop, phone)) {
            assertThat(client.next(ProtocolMessage.Error.class)).returns(group.getFirst(),
                    ProtocolMessage.Error::sessionId).returns(ErrorCode.AGENT_RECORD_BUSY,
                            ProtocolMessage.Error::code);
        }
        assertThat(tablet.next(ProtocolMessage.Error.class)).returns(group.getLast(),
                ProtocolMessage.Error::sessionId).returns(ErrorCode.AGENT_RECORD_BUSY, ProtocolMessage.Error::code);
        everyThreadEnds();
        assertThat(agent.steps).filteredOn(step -> step.startsWith("delete")).containsExactly("delete fork-1");
        assertThat(ids(laptop.list())).isEqualTo(group);
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-43")
    void aRevocationStopsTheDeletionOfAGroupButForAChatAnotherDeviceAskedFor() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        group.add(laptop.subchat(group.getFirst(), "three").sessionId());
        laptop.idle(group.getLast());
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch asked = heldDeletion(release, DeleteOutcome.DELETED);
        List<SessionSummary> shown = laptop.list();
        phone.deleteGroup(shown);
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
        laptop.delete(shown.getLast());

        phone.connection.end();
        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
        release.countDown();

        // The agent was asked for the first one already, and the laptop wants the last one gone.
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(1));
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(3));
        everyThreadEnds();
        assertThat(ids(laptop.list())).containsExactly(group.get(0), group.get(2));
        laptop.deleteGroup(laptop.list());
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(2));
        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(0));
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-43")
    void aGroupWhoseDeletionIsCutByAStopOfTheServiceIsThereAgain() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch asked = heldDeletion(release, DeleteOutcome.DELETED);
        laptop.deleteGroup(laptop.list());
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();

        chats.shutDown();
        release.countDown();

        everyThreadEnds();
        assertThat(agent.steps).filteredOn(step -> step.startsWith("delete")).containsExactly("delete fork-1");
        start(A, Optional.empty());
        laptop = connect("laptop");
        assertThat(laptop.list()).extracting(SessionSummary::sessionId, SessionSummary::mainSessionId)
                .containsExactly(tuple(group.get(0), null), tuple(group.get(1), group.get(0)),
                        tuple(group.get(2), group.get(0)));
    }

    /** The subchat fails once when it is deleted alone, and its group is asked for meanwhile. */
    @Test
    @Tag("SES-53")
    @Tag("SES-42")
    void aGroupJoinsTheDeletionOfASubchatThatIsUnderWay() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        List<SessionSummary> shown = laptop.list();
        for (DeleteOutcome outcome : List.of(DeleteOutcome.BUSY, DeleteOutcome.DELETED)) {
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch asked = heldDeletion(release, outcome);
            phone.delete(shown.getLast());
            assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
            agent.steps.clear();
            laptop.deleteGroup(shown);
            release.countDown();
            if (outcome == DeleteOutcome.BUSY) {
                assertThat(laptop.next(ProtocolMessage.Error.class).sessionId()).isEqualTo(group.getFirst());
                assertThat(phone.next(ProtocolMessage.Error.class).sessionId()).isEqualTo(group.getLast());
                everyThreadEnds();
                assertThat(ids(laptop.list())).isEqualTo(group);
            }
        }

        for (String id : List.of(group.get(2), group.get(1), group.get(0))) {
            assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(id);
        }
        assertThat(agent.steps).filteredOn(step -> step.startsWith("delete"))
                .containsExactly("delete fork-1", "delete external-1");
    }

    /** Between the moment nobody asks any more and the end of the deletion of the main chat. */
    @Test
    @Tag("SES-53")
    @Tag("SES-42")
    @Tag("SES-43")
    void theDeletionOfAGroupGoesOnForADeviceThatAsksWhenItIsGivenUp() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        List<SessionSummary> shown = laptop.list();
        CountDownLatch ending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileEnding = () -> {
            ending.countDown();
            waitFor(release);
        };
        Handler joining = new Handler() {
            @Override
            public void publish(LogRecord record) {
                String line = new SimpleFormatter().formatMessage(record);
                if (line.equals("Chat " + group.get(1) + " could not be deleted on phone: the device was revoked")) {
                    laptop.deleteGroup(shown);
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger logger = Logger.getLogger(Chats.class.getPackageName() + ".Chat");
        logger.addHandler(joining);
        try {
            phone.deleteGroup(shown);
            assertThat(ending.await(5, TimeUnit.SECONDS)).isTrue();
            phone.connection.end();
            chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
            release.countDown();

            assertThat(List.of(laptop.next(SessionDeleted.class).sessionId(),
                    laptop.next(SessionDeleted.class).sessionId(), laptop.next(SessionDeleted.class).sessionId()))
                    .containsExactlyInAnyOrderElementsOf(group).last().isEqualTo(group.getFirst());
        } finally {
            logger.removeHandler(joining);
        }
        everyThreadEnds();
        assertThat(laptop.list()).isEmpty();
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-41")
    void aDeletionThatGoesOnStopsNoAnswerTheOwnerHasNotSeen() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        CountDownLatch answering = new CountDownLatch(1);
        CountDownLatch mainEnds = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m8"));
            answering.countDown();
            waitFor(mainEnds);
        };
        CountDownLatch ending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        agent.whileEnding = () -> {
            ending.countDown();
            waitFor(release);
        };
        laptop.send(new UserMessage(group.getFirst(), "long", "ask"));
        assertThat(answering.await(5, TimeUnit.SECONDS)).isTrue();
        List<SessionSummary> shown = laptop.list();
        phone.deleteGroup(shown);
        assertThat(ending.await(5, TimeUnit.SECONDS)).isTrue();
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m9"));
            listener.accept(new AgentEvent.End("m9"));
        };
        phone.connection.end();
        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
        release.countDown();

        // The main chat still waits for its agent, and its subchats are free.
        await(() -> {
            laptop.send(new UserMessage(group.getLast(), "new", "ask"));
            return agent.texts.contains("new");
        });
        laptop.deleteGroup(shown);
        mainEnds.countDown();

        ProtocolMessage.Error error = laptop.next(ProtocolMessage.Error.class);
        while (error.code() == ErrorCode.CHAT_DELETING) {
            error = laptop.next(ProtocolMessage.Error.class);
        }
        assertThat(error).returns(group.getFirst(), ProtocolMessage.Error::sessionId)
                .returns(ErrorCode.CHAT_CHANGED, ProtocolMessage.Error::code);
        everyThreadEnds();
        assertThat(ids(laptop.list())).containsExactlyInAnyOrderElementsOf(group);
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-43")
    void aFailureNobodyThoughtOfEndsTheDeletionOfAGroup() throws Exception {
        forkingAgent();
        List<String> group = group(connect("laptop"));
        chats.shutDown();
        // No id the service gives, so that no folder of pictures can have its name.
        Path registry = data.data().resolve(JsonSessionStore.FILE_NAME);
        Files.writeString(registry, Files.readString(registry).replace(group.get(1), "odd"));
        start(A, Optional.empty());
        Client laptop = connect("laptop");

        laptop.deleteGroup(laptop.list());

        assertThat(laptop.next(ProtocolMessage.Error.class)).returns(group.getFirst(),
                ProtocolMessage.Error::sessionId).returns(ErrorCode.CHAT_NOT_DELETED, ProtocolMessage.Error::code);
        laptop.send(new SessionRename("odd", "x"));
        assertThat(laptop.next(SessionChanged.class).summary().title()).isEqualTo("x");
    }

    @Test
    @Tag("SES-53")
    @Tag("SES-42")
    void aTextInLineIsRefusedAlsoWhenTheGroupStays() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        CountDownLatch answering = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m9"));
            answering.countDown();
            agent.waitForAWord();
        };
        CountDownLatch refused = new CountDownLatch(1);
        agent.deleting = () -> {
            refused.countDown();
            return DeleteOutcome.BUSY;
        };
        CountDownLatch release = new CountDownLatch(1);
        agent.whileEnding = () -> waitFor(release);
        laptop.send(new UserMessage(group.getFirst(), "long", "ask"));
        assertThat(answering.await(5, TimeUnit.SECONDS)).isTrue();
        laptop.send(new UserMessage(group.getFirst(), "in line", "ask"));

        laptop.deleteGroup(laptop.list());
        release.countDown();

        assertThat(refused.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_DELETING);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.AGENT_RECORD_BUSY);
        everyThreadEnds();
        assertThat(agent.texts).doesNotContain("in line");
        assertThat(ids(laptop.list())).isEqualTo(group);
    }

    /** The agent hangs with one subchat, whichever of them the group comes to first, and refuses the other. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @Tag("SES-53")
    void aGroupHearsOfTheFirstFailureOfTheDeletionsItHasJoined(int hanging) throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        List<SessionSummary> shown = laptop.list();
        CountDownLatch asked = new CountDownLatch(2);
        // Longer than the test waits for anything.
        CompletableFuture<DeleteOutcome> first = new CompletableFuture<DeleteOutcome>()
                .completeOnTimeout(DeleteOutcome.FAILED, 30, TimeUnit.SECONDS);
        CountDownLatch second = new CountDownLatch(1);
        agent.deleting = () -> {
            boolean hangs = agent.steps.getLast().equals("delete fork-" + hanging);
            asked.countDown();
            if (hangs) {
                return first.join();
            }
            waitFor(second);
            return DeleteOutcome.BUSY;
        };
        phone.delete(shown.get(1));
        await(() -> asked.getCount() == 1);
        phone.delete(shown.get(2));
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
        laptop.deleteGroup(shown);

        second.countDown();

        assertThat(laptop.next(ProtocolMessage.Error.class)).returns(group.getFirst(),
                ProtocolMessage.Error::sessionId).returns(ErrorCode.AGENT_RECORD_BUSY, ProtocolMessage.Error::code);
        laptop.send(new SessionRename(group.getFirst(), "x"));
        assertThat(laptop.next(SessionChanged.class).summary().title()).isEqualTo("x");
        // The phone still wants the first one gone.
        first.complete(DeleteOutcome.DELETED);
        assertThat(phone.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(hanging));
        everyThreadEnds();
        assertThat(ids(laptop.list())).containsExactly(group.get(0), group.get(3 - hanging));
    }

    @Test
    @Tag("SES-53")
    void aSubchatIsDeletedAlone() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        laptop.send(new UserMessage(group.getFirst(), "approve: more", "ask"));
        AgentApprovalRequest request = laptop.next(AgentApprovalRequest.class);

        laptop.delete(group.get(1));

        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(group.get(1));
        laptop.answer(group.getFirst(), request, "allow");
        laptop.idle(group.getFirst());
        assertThat(ids(laptop.list())).containsExactly(group.get(0), group.get(2));
    }

    /** The subchat was there when the group was collected and is gone when its turn comes. */
    @Test
    @Tag("SES-52")
    void aSubchatThatIsGoneMeanwhileDoesNotKeepItsGroupFromTheArchive() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        Client tablet = connect("tablet");
        List<String> group = group(laptop);
        String main = group.getFirst();
        Path registry = data.data().resolve(JsonSessionStore.FILE_NAME);
        CountDownLatch release = new CountDownLatch(1);
        agent.deleting = () -> {
            waitFor(release);
            return DeleteOutcome.DELETED;
        };
        laptop.delete(group.get(1));
        AtomicReference<Thread> archiving = new AtomicReference<>();
        // Inside the main chat, so the archive waits for it with the group already collected.
        phone.meanwhile = message -> {
            if (archiving.get() != null) {
                return;
            }
            archiving.set(Thread.ofPlatform().start(() -> tablet.send(new SessionArchiveSet(main, true))));
            try {
                await(() -> archiving.get().getState() == Thread.State.BLOCKED);
                release.countDown();
                await(() -> {
                    try {
                        return !Files.readString(registry).contains(group.get(1));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        phone.send(new SessionRename(main, "Release notes"));
        assertThat(archiving.get().join(Duration.ofSeconds(5))).isTrue();
        everyThreadEnds();

        assertThat(tablet.all).noneMatch(ProtocolMessage.Error.class::isInstance);
        assertThat(archived(laptop)).containsExactly(true, true);
    }

    /** Whichever comes first: a chat with a turn is never in the archive, and the group is there or here as a whole. */
    @Test
    @Tag("SES-52")
    @Tag("SES-39")
    void aTurnAndTheArchiveAtOnceLeaveTheGroupWhole() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        List<String> group = group(laptop);
        for (int round = 0; round < 20; round++) {
            Thread archiving = Thread.ofVirtual().start(
                    () -> phone.send(new SessionArchiveSet(group.getFirst(), true)));
            laptop.send(new UserMessage(group.get(1), "round " + round, "ask"));
            assertThat(archiving.join(Duration.ofSeconds(5))).isTrue();
            laptop.idle(group.get(1));
            everyThreadEnds();
            assertThat(new HashSet<>(archived(laptop))).as("round " + round).hasSize(1);
            // The answer ended before the archive was asked for, or the turn took the group out.
            phone.send(new SessionArchiveSet(group.getFirst(), false));
        }
    }

    @Test
    @Tag("SES-55")
    @Tag("SES-52")
    void anAnswerIsStoppedWhileTheAgentOfAnotherChatOfTheGroupHangs() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        List<String> group = group(laptop);
        laptop.send(new SessionArchiveSet(group.getFirst(), true));
        everyThreadEnds();
        CountDownLatch release = new CountDownLatch(1);
        // The end of its session hangs, and with it the move of its record.
        agent.whileEnding = () -> waitFor(release);
        laptop.send(new SessionArchiveSet(group.getFirst(), false));
        laptop.send(new UserMessage(group.get(1), "one more", "ask"));
        laptop.idle(group.get(1));
        laptop.send(new SessionArchiveSet(group.get(1), true));
        laptop.send(new UserMessage(group.getFirst(), "approve: more", "ask"));
        laptop.next(AgentApprovalRequest.class);

        laptop.send(new TurnStop(group.getFirst()));

        assertThat(laptop.next(AgentMessageStopped.class).sessionId()).isEqualTo(group.getFirst());
        release.countDown();
    }

    /** The fork may have taken the record of the main chat out of the archive of the agent. */
    @Test
    @Tag("SES-49")
    @Tag("SES-47")
    void theRecordOfAnArchivedMainChatGoesBackWhenThereIsNoSubchat() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("fork: fails");
        laptop.idle(main);
        laptop.send(new SessionArchiveSet(main, true));
        laptop.next(SessionChanged.class);
        everyThreadEnds();
        agent.moved.clear();

        laptop.sendSubchat(main, "hi", "ask", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.FORK_UNAVAILABLE);
        await(() -> !agent.moved.isEmpty());

        assertThat(agent.moved).containsExactly("archive external-1");
    }

    @Test
    @Tag("SES-25")
    @Tag("SES-47")
    @Tag("SES-48")
    void aSubchatNeedsAPlaceAmongTheLiveSessions() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        List<AgentApprovalRequest> requests = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            laptop.newChat("approve: " + i);
            requests.add(laptop.next(AgentApprovalRequest.class));
        }

        laptop.sendSubchat(main, "sub", "ask", null);
        assertThat(laptop.refusal()).isEqualTo(ErrorCode.TOO_MANY_ANSWERS);
        assertThat(agent.forked).isEmpty();
        laptop.answer(requests.getFirst().sessionId(), requests.getFirst(), "allow");
        laptop.idle(requests.getFirst().sessionId());
        // Each refusal gives its place back.
        for (int i = 0; i < 2; i++) {
            agent.whileForking = () -> {
                throw new IllegalStateException("no");
            };
            laptop.sendSubchat(main, "sub", "ask", null);
            assertThat(laptop.refusal()).isEqualTo(ErrorCode.FORK_UNAVAILABLE);
        }
        agent.whileForking = () -> {};
        laptop.idle(laptop.subchat(main, "sub").sessionId());
    }

    @Test
    @Tag("SES-25")
    @Tag("SES-47")
    void subchatsCountAmongTheNewChatsOfADevice() throws Exception {
        forkingAgent();
        now = Instant.now();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        for (int i = 0; i < 29; i++) {
            laptop.idle(laptop.subchat(main, "sub").sessionId());
        }

        laptop.sendSubchat(main, "sub", "ask", null);

        assertThat(laptop.refusal()).isEqualTo(ErrorCode.TOO_MANY_NEW_CHATS);
    }

    @Test
    @Tag("SES-51")
    @Tag("SES-38")
    void aSubchatIsNotPinned() throws Exception {
        forkingAgent();
        Client laptop = connect("laptop");
        String main = laptop.newChat("hello");
        laptop.idle(main);
        String subchat = laptop.subchat(main, "sub").sessionId();
        laptop.idle(subchat);

        for (boolean pinned : List.of(true, false)) {
            laptop.send(new SessionPinSet(subchat, pinned));
            assertThat(laptop.next(ProtocolMessage.Error.class)).returns(subchat, ProtocolMessage.Error::sessionId)
                    .returns(ErrorCode.SUBCHAT_NOT_PINNED, ProtocolMessage.Error::code);
        }

        laptop.send(new SessionPinSet(main, true));
        laptop.next(SessionChanged.class);
        assertThat(laptop.list()).extracting(SessionSummary::pinned).containsExactly(true, false);
    }

    // Pictures

    private static final byte[] PNG = PictureFiles.png(40, 30);
    private static final byte[] WIDE = PictureFiles.png(1000, 30);

    private static String pictureId(int number) {
        return String.format("%032x", number);
    }

    /** Has the device send a picture, as {@code PUT /pictures/<id>} does. */
    private void picture(String device, int number, byte[] content) throws Exception {
        PictureFiles.keep(pictures, device, pictureId(number), content);
    }

    private static UserMessage withPictures(String sessionId, String text, int... numbers) {
        List<String> ids = IntStream.of(numbers).mapToObj(ChatsTest::pictureId).toList();
        return new UserMessage(sessionId, sessionId == null ? "draft" : null, text, "ask", ids);
    }

    private Path pictureFile(String chat, int number) {
        return data.data().resolve("pictures").resolve(chat).resolve(pictureId(number));
    }

    /** {@code S-PIC-1}. */
    @Test
    @Tag("PIC-13")
    @Tag("PIC-16")
    @Tag("PIC-19")
    @Tag("ADAPTER-52")
    @Tag("ADAPTER-53")
    void anAgentThatTakesPicturesGetsThemInTheirOrder() throws Exception {
        Client laptop = connect("laptop");
        picture("laptop", 1, PNG);
        picture("laptop", 2, WIDE);
        String[] stored = new String[1];
        agent.whileSending = () -> stored[0] = timelines();

        laptop.send(withPictures(null, "The button moved", 2, 1));
        String one = laptop.next(SessionOpened.class).sessionId();
        laptop.idle(one);

        Got got = agent.messages.getFirst();
        assertThat(got.text()).isEqualTo("The button moved");
        assertThat(got.pictures()).extracting(picture -> picture.type()).containsExactly("image/png", "image/png");
        assertThat(got.pictures().getFirst().content()).isEqualTo(WIDE);
        assertThat(got.pictures().getLast().content()).isEqualTo(PNG);
        // The entry of the owner was in the timeline before the agent got the message.
        assertThat(stored[0]).contains("The button moved", pictureId(1), pictureId(2));
        TimelineEntry.User sent = (TimelineEntry.User) laptop.history(one).getFirst();
        assertThat(sent.pictures()).containsExactly(
                new ProtocolMessage.Picture(pictureId(2), "image/png", 1000, 30),
                new ProtocolMessage.Picture(pictureId(1), "image/png", 40, 30));
        assertThat(sent.unseen()).isNull();
        assertThat(laptop.all).noneMatch(UserPicturesUnseen.class::isInstance);
        assertThat(pictureFile(one, 1)).hasBinaryContent(PNG);
    }

    private String timelines() {
        try (Stream<Path> files = Files.walk(data.data())) {
            return files.filter(file -> file.toString().endsWith(".jsonl")).map(file -> {
                try {
                    return Files.readString(file);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }).collect(Collectors.joining());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code S-PIC-2}. */
    @Test
    @Tag("PIC-20")
    @Tag("ADAPTER-52")
    void anAgentThatTakesNoPicturesIsToldOfThem() throws Exception {
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        for (int number = 1; number <= 4; number++) {
            picture("laptop", number, PNG);
        }
        agent.pictures = () -> PicturesOutcome.NOT_SUPPORTED;
        phone.open(one);

        laptop.send(withPictures(one, "The button moved", 1, 2));
        assertThat(phone.next(UserPicturesUnseen.class).sessionId()).isEqualTo(one);
        assertThat(laptop.next(UserPicturesUnseen.class).sessionId()).isEqualTo(one);
        laptop.idle(one);
        agent.pictures = () -> {
            throw new IllegalStateException("no word");
        };
        laptop.send(withPictures(one, "", 3));
        laptop.idle(one);

        assertThat(agent.messages.stream().skip(1)).containsExactly(
                new Got("The button moved\n\n"
                        + "[The owner attached 2 pictures to this message. You cannot see them.]", List.of()),
                new Got("[The owner attached a picture to this message. You cannot see it.]", List.of()));
        // An agent that takes pictures later changes nothing about these.
        agent.pictures = () -> PicturesOutcome.TAKEN;
        restart(A);
        laptop = connect("laptop");
        laptop.open(one);
        laptop.send(withPictures(one, "seen", 4));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.PICTURE_GONE);
        List<TimelineEntry.User> sent = laptop.history(one).stream().filter(TimelineEntry.User.class::isInstance)
                .map(TimelineEntry.User.class::cast).toList();
        assertThat(sent).extracting(TimelineEntry.User::text).containsExactly("hello", "The button moved", "");
        assertThat(sent).extracting(TimelineEntry.User::unseen).containsExactly(null, true, true);
    }

    /** {@code S-PIC-6}. */
    @Test
    @Tag("PIC-13")
    void aMessageWithAPictureThatIsNotThereStartsNothing() throws Exception {
        Client laptop = connect("laptop");
        picture("phone", 1, PNG);
        picture("laptop", 2, PNG);
        for (UserMessage message : List.of(withPictures(null, "x", 1), withPictures(null, "x", 2, 3))) {
            laptop.send(message);
            assertThat(laptop.next(ProtocolMessage.Error.class)).returns(ErrorCode.PICTURE_GONE,
                    ProtocolMessage.Error::code).returns("draft", ProtocolMessage.Error::draftId);
        }
        assertThat(laptop.list()).isEmpty();
        String one = laptop.newChat("hello");
        laptop.idle(one);

        laptop.send(withPictures(one, "x", 2, 1));

        assertThat(laptop.next(ProtocolMessage.Error.class)).returns(ErrorCode.PICTURE_GONE,
                ProtocolMessage.Error::code).returns(one, ProtocolMessage.Error::sessionId);
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");
        // The picture that was there still is.
        laptop.send(withPictures(one, "y", 2));
        laptop.idle(one);
        assertThat(agent.messages.getLast().pictures()).hasSize(1);
        // It belongs to that message now.
        laptop.send(withPictures(one, "z", 2));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.PICTURE_GONE);
    }

    @Test
    @Tag("PIC-13")
    void thePicturesOfAMessageThatIsRefusedAreLetGo() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        picture("laptop", 1, PNG);

        laptop.send(new UserMessage(one, null, "x", "another", List.of(pictureId(1))));

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_MODE_CHANGED);
        // Nobody holds it any more, so another message may name it, and it goes when its term is over.
        await(() -> pictures.hold("laptop", List.of(pictureId(1))).isPresent());
        assertThat(pictureFile(one, 1)).doesNotExist();
    }

    /** {@code S-PIC-4}. */
    @Test
    @Tag("SES-6")
    void aChatThatBeginsWithAPictureAloneHasAnEmptyTitle() throws Exception {
        Client laptop = connect("laptop");
        picture("laptop", 1, PNG);

        laptop.send(withPictures(null, "", 1));
        String one = laptop.next(SessionOpened.class).sessionId();
        laptop.idle(one);

        assertThat(laptop.list()).extracting(SessionSummary::title).containsExactly("");
        laptop.send(new SessionRename(one, "The button"));
        assertThat(laptop.next(SessionChanged.class).summary().title()).isEqualTo("The button");
    }

    @Test
    @Tag("PIC-13")
    @Tag("LOG-10")
    void picturesThatCannotBeKeptWithTheirMessageDoNotStay() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("hello");
        laptop.idle(one);
        picture("laptop", 1, PNG);
        picture("laptop", 2, PNG);
        List<String> logged = new CopyOnWriteArrayList<>();
        Handler collect = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(new SimpleFormatter().format(record));
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger log = Logger.getLogger("io.github.artemdbondarenko.crawdad");
        log.addHandler(collect);
        try {
            // The timeline takes no entry.
            Path timeline = data.data().resolve("timelines").resolve(one + ".jsonl");
            Path aside = timeline.resolveSibling("aside");
            Files.move(timeline, aside);
            Files.createDirectory(timeline);
            laptop.send(withPictures(one, "x", 1));
            assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.TEXT_NOT_KEPT);
            assertThat(pictureFile(one, 1)).doesNotExist();
            // They do not wait for the next text either.
            assertThat(agent.given).isEmpty();
            Files.delete(timeline);
            Files.move(aside, timeline);

            // The folder of the chat takes no picture.
            Path folder = pictureFile(one, 1).getParent();
            Files.deleteIfExists(folder);
            Files.createFile(folder);
            laptop.send(withPictures(one, "x", 2));
            assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.TEXT_NOT_KEPT);
        } finally {
            log.removeHandler(collect);
        }

        assertThat(agent.messages).hasSize(1);
        assertThat(kinds(laptop.history(one))).containsExactly("User hello", "Agent You said: hello end");
        assertThat(logged).anyMatch(line -> line.contains("A picture cannot be kept in chat " + one))
                .noneMatch(line -> line.contains(pictureId(1)) || line.contains(pictureId(2)));
    }

    @Test
    @Tag("ADAPTER-53")
    @Tag("LOG-10")
    void aMessageWhosePictureCannotBeReadIsNotSent() throws Exception {
        Client laptop = connect("laptop");
        picture("laptop", 1, PNG);
        agent.whileStarting = () -> {
            try {
                Files.writeString(data.data().resolve("pictures/new").resolve(pictureId(1)), "no picture");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };

        laptop.send(withPictures(null, "x", 1));

        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.TEXT_NOT_KEPT);
        assertThat(agent.messages).isEmpty();
        assertThat(timelines()).isEmpty();
    }

    @Test
    @Tag("SES-43")
    @Tag("PIC-16")
    void thePicturesOfAChatAreDeletedBeforeItsTimeline() throws Exception {
        agent.resumes = true;
        Client laptop = connect("laptop");
        picture("laptop", 1, PNG);
        laptop.send(withPictures(null, "x", 1));
        String one = laptop.next(SessionOpened.class).sessionId();
        laptop.idle(one);
        // A folder that is not empty cannot be deleted as a file.
        Path stubborn = Files.createDirectories(pictureFile(one, 2).resolve("inside"));

        laptop.delete(one);
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.CHAT_NOT_DELETED);
        assertThat(kinds(laptop.history(one))).startsWith("User x");
        Files.delete(stubborn);
        Files.delete(stubborn.getParent());
        laptop.delete(one);

        assertThat(laptop.next(SessionDeleted.class).sessionId()).isEqualTo(one);
        assertThat(pictureFile(one, 1).getParent()).doesNotExist();
        assertThat(agent.steps).filteredOn(step -> step.startsWith("delete")).hasSize(2);
    }

    private static List<String> kinds(List<TimelineEntry> entries) {
        return entries.stream().map(entry -> switch (entry) {
            case TimelineEntry.User user -> "User " + user.text();
            case TimelineEntry.Agent answer -> "Agent " + answer.text() + " " + answer.end();
            case TimelineEntry.AgentPicture picture -> "Picture " + picture.problem();
            case TimelineEntry.Tool tool -> "Tool " + tool.status();
            case TimelineEntry.Approval request -> "Approval " + request.outcome();
            case TimelineEntry.Note note -> "Note " + note.note();
            case TimelineEntry.Mode mode -> "Mode " + mode.modeId() + " " + mode.by() + " " + mode.device();
        }).toList();
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("the condition within 5 s").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    // Pictures of an answer

    /** An answer that is one text; the agent goes on once {@code meanwhile} returns. */
    private void answerWith(String text, Runnable meanwhile) {
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", text));
            meanwhile.run();
            listener.accept(new AgentEvent.End("m1"));
        };
    }

    /** Files that are read only once the latch is open. */
    private CountDownLatch slowDisk() {
        CountDownLatch disk = new CountDownLatch(1);
        PictureCopies.Files files = agentFiles;
        agentFiles = (path, from) -> {
            try {
                disk.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return files.read(path, from);
        };
        return disk;
    }

    private List<Path> keptOfAgent(String chat) {
        Path agents = data.data().resolve("pictures").resolve(chat).resolve("agent");
        if (!Files.exists(agents)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(agents)) {
            return files.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code S-PIC-7}. */
    @Test
    @Tag("PIC-16")
    @Tag("PIC-22")
    @Tag("PIC-27")
    @Tag("SES-16")
    void aPictureNamedInAnAnswerIsCopiedForEveryDeviceAndStays() throws Exception {
        Path shot = Files.write(temp.resolve("shot.png"), PNG);
        String image = "![Login page](" + shot + ")";
        CountDownLatch copied = new CountDownLatch(1);
        answerWith(image, () -> {
            try {
                assertThat(copied.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String one = laptop.newChat("look");
        phone.open(one);
        AgentPicture first = laptop.next(AgentPicture.class);
        assertThat(first).returns(1, AgentPicture::place).returns(shot.toString(), AgentPicture::source)
                .returns(null, AgentPicture::problem);
        // Told while the answer is under way: a device that opens the chat now finds it in the page.
        assertThat(((TimelineEntry.Agent) phone.history(one).getLast()).pictures()).singleElement()
                .returns(first.picture(), ProtocolMessage.AnswerPicture::picture);
        copied.countDown();
        laptop.idle(one);

        // The same file with another content is another picture.
        Files.write(shot, WIDE);
        answerWith(image, () -> {});
        laptop.send(new UserMessage(one, "again", "ask"));
        AgentPicture second = phone.next(AgentPicture.class);
        laptop.idle(one);
        Files.delete(shot);
        restart(A);

        laptop = connect("laptop");
        laptop.open(one);
        assertThat(laptop.history(one).stream().filter(TimelineEntry.Agent.class::isInstance)
                .map(entry -> ((TimelineEntry.Agent) entry).pictures().getFirst().picture()))
                .containsExactly(first.picture(), second.picture());
        Path folder = data.data().resolve("pictures").resolve(one);
        assertThat(folder.resolve("agent").resolve(first.picture().id())).hasBinaryContent(PNG);
        assertThat(folder.resolve("agent").resolve(second.picture().id())).hasBinaryContent(WIDE);
        laptop.delete(one);
        laptop.next(SessionDeleted.class);
        assertThat(folder).doesNotExist();
    }

    /** {@code S-PIC-9}. */
    @Test
    @Tag("PIC-18")
    @Tag("PIC-25")
    void theTextGoesOnWhileAFileIsReadAndTheEndWaitsForItsReason() throws Exception {
        CountDownLatch disk = slowDisk();
        List<String> folders = new CopyOnWriteArrayList<>();
        PictureCopies.Files slow = agentFiles;
        agentFiles = (path, from) -> {
            folders.add(path + " from " + from);
            return slow.read(path, from);
        };
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "![a](a.png) ![b](b.png)"));
            listener.accept(request("r1"));
            listener.accept(new AgentEvent.Delta("m1", " and more"));
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("look");

        // Its request is closed: the agent has gone on without an answer.
        laptop.next(AgentApprovalClosed.class);
        Timeout firstFile = timeouts.poll(5, TimeUnit.SECONDS);
        Timeout all = timeouts.poll(5, TimeUnit.SECONDS);
        assertThat(List.of(firstFile.delay(), all.delay())).containsOnly(Duration.ofSeconds(5));
        assertThat(laptop.all).noneMatch(AgentPicture.class::isInstance).noneMatch(AgentMessageEnd.class::isInstance);

        firstFile.task().run();
        assertThat(laptop.next(AgentPicture.class)).returns(1, AgentPicture::place)
                .returns("missing", AgentPicture::problem);
        await(() -> folders.size() == 2);
        assertThat(folders).containsExactly("a.png from " + A, "b.png from " + A);
        all.task().run();
        assertThat(laptop.next(AgentPicture.class)).returns(2, AgentPicture::place)
                .returns("missing", AgentPicture::problem);
        laptop.next(AgentMessageEnd.class);
        laptop.idle(one);
        disk.countDown();

        assertThat(laptop.all).filteredOn(AgentMessageEnd.class::isInstance).hasSize(1);
        assertThat(kinds(laptop.history(one))).last().isEqualTo("Agent  and more end");
    }

    /** {@code S-PIC-8}. */
    @Test
    @Tag("PIC-26")
    @Tag("PIC-27")
    @Tag("SES-16")
    @Tag("LOG-10")
    void aPictureTheAgentHasMadeStandsWhereItCameAndIsShownOnce() throws Exception {
        String cat = temp.resolve("cat.png").toString();
        String dog = temp.resolve("dog.png").toString();
        Files.write(Path.of(cat), PNG);
        Files.write(Path.of(dog), PNG);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "Here it is:"));
            listener.accept(new AgentEvent.PictureMade("m1", WIDE, cat));
            listener.accept(new AgentEvent.PictureMade("m1", "no picture".getBytes(StandardCharsets.UTF_8), dog));
            listener.accept(new AgentEvent.PictureMade("m1", null, null));
            listener.accept(new AgentEvent.Delta("m1", "![a cat](" + cat + ") ![a dog](" + dog + ")"));
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("draw");
        AgentPicture made = laptop.next(AgentPicture.class);
        assertThat(made).returns(null, AgentPicture::place).returns(null, AgentPicture::source);
        assertThat(made.picture()).returns(1000, ProtocolMessage.Picture::width);
        assertThat(laptop.next(AgentPicture.class)).returns(null, AgentPicture::place)
                .returns("unsupported", AgentPicture::problem);
        assertThat(laptop.next(AgentPicture.class).problem()).isEqualTo("missing");
        assertThat(laptop.next(AgentPicture.class)).returns(1, AgentPicture::place).returns(true, AgentPicture::shown);
        laptop.idle(one);
        assertThat(laptop.all).filteredOn(AgentPicture.class::isInstance).hasSize(4);

        // In another answer the file is read as any other.
        answerWith("![a dog](" + dog + ")", () -> {});
        laptop.send(new UserMessage(one, "again", "ask"));
        AgentPicture named = laptop.next(AgentPicture.class);
        assertThat(named.picture()).returns(40, ProtocolMessage.Picture::width);
        laptop.idle(one);
        restart(A);

        laptop = connect("laptop");
        laptop.open(one);
        List<TimelineEntry> history = laptop.history(one);
        assertThat(kinds(history)).startsWith("User draw", "Agent Here it is: end", "Picture null",
                "Picture unsupported", "Picture missing");
        assertThat(((TimelineEntry.AgentPicture) history.get(2)).picture()).isEqualTo(made.picture());
        assertThat(((TimelineEntry.Agent) history.get(5)).pictures()).singleElement()
                .returns(true, ProtocolMessage.AnswerPicture::shown);
        assertThat(keptOfAgent(one)).extracting(file -> file.getFileName().toString())
                .containsExactlyInAnyOrder(made.picture().id(), named.picture().id());
    }

    @Test
    @Tag("PIC-26")
    void aPictureMadeForAnAnswerThatIsOverIsNotKept() throws Exception {
        CountDownLatch reported = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            agent.waitForAWord();
            listener.accept(new AgentEvent.PictureMade("m1", PNG, null));
            reported.countDown();
        };
        Client phone = connect("phone");
        String one = phone.newChat("draw");
        phone.next(ProtocolMessage.AgentMessageStart.class);

        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
        assertThat(reported.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(keptOfAgent(one)).isEmpty();
        assertThat(phone.all).noneMatch(AgentPicture.class::isInstance);
    }

    @Test
    @Tag("PIC-25")
    @Tag("PIC-26")
    // On a thread of its own: a wait for a lock cannot be interrupted.
    @org.junit.jupiter.api.Timeout(value = 20,
            threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    void anAnswerThatIsCutDoesNotWaitForAPictureThatIsBeingKept() throws Exception {
        BlockingQueue<Thread> reporting = new LinkedBlockingQueue<>();
        CountDownLatch reported = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            agent.waitForAWord();
            reporting.add(Thread.currentThread());
            listener.accept(new AgentEvent.PictureMade("m1", PNG, null));
            reported.countDown();
        };
        Client phone = connect("phone");
        String one = phone.newChat("draw");
        phone.next(ProtocolMessage.AgentMessageStart.class);

        // Whoever holds the store holds the picture back.
        synchronized (pictures) {
            agent.wake.add("report");
            Thread agentThread = reporting.poll(5, TimeUnit.SECONDS);
            await(() -> agentThread.getState() == Thread.State.BLOCKED);
            chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
            phone.next(AgentMessageStopped.class);
        }

        assertThat(reported.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(keptOfAgent(one)).isEmpty();
    }

    @Test
    @Tag("PIC-25")
    void anAnswerEndsAsSoonAsItsLastPictureIsThere() throws Exception {
        Path shot = Files.write(temp.resolve("shot.png"), PNG);
        CountDownLatch disk = slowDisk();
        // Only the end of the text shows that the first bracket opens nothing.
        String text = "![open ![a](" + shot + ")";
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", text));
            listener.accept(new AgentEvent.End("m1"));
            listener.accept(new AgentEvent.Delta("m1", "too late"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("look");
        await(() -> timeouts.size() == 2);

        disk.countDown();

        assertThat(laptop.next(AgentPicture.class).picture()).isNotNull();
        laptop.next(AgentMessageEnd.class);
        laptop.idle(one);
        assertThat(kinds(laptop.history(one))).endsWith("Agent " + text + " end");
        // The next text is answered, and the time that is over now ends nothing.
        agent.script = null;
        laptop.send(new UserMessage(one, "next", "ask"));
        laptop.idle(one);
        timeouts.forEach(timeout -> timeout.task().run());
        assertThat(kinds(laptop.history(one))).endsWith("User next", "Agent You said: next end");
    }

    @Test
    @Tag("PIC-25")
    @Tag("MSG-18")
    void stopWaitsForNoPicture() throws Exception {
        Path shot = Files.write(temp.resolve("shot.png"), PNG);
        CountDownLatch disk = slowDisk();
        answerWith("![a](" + shot + ")", () -> {});
        Client laptop = connect("laptop");
        String one = laptop.newChat("look");
        await(() -> timeouts.size() == 2);

        laptop.send(new TurnStop(one));

        assertThat(laptop.next(AgentPicture.class).problem()).isEqualTo("missing");
        laptop.next(AgentMessageEnd.class);
        laptop.idle(one);
        // The same while the agent still writes.
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m2"));
            listener.accept(new AgentEvent.Delta("m2", "![a](" + shot + ")"));
            agent.waitForAWord();
            listener.accept(new AgentEvent.Stopped("m2"));
        };
        laptop.send(new UserMessage(one, "again", "ask"));
        laptop.next(ProtocolMessage.AgentMessageDelta.class);
        laptop.send(new TurnStop(one));
        assertThat(laptop.next(AgentPicture.class).problem()).isEqualTo("missing");
        laptop.next(AgentMessageStopped.class);
        laptop.idle(one);

        disk.countDown();
        await(() -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(thread -> thread.getName().equals("crawdad-picture")));
        assertThat(keptOfAgent(one)).isEmpty();
    }

    @Test
    @Tag("PIC-25")
    @Tag("SES-14")
    @Tag("SES-43")
    void aRevocationOrADeletionLeavesNoPictureThatIsStillRead() throws Exception {
        Path shot = Files.write(temp.resolve("shot.png"), PNG);
        CountDownLatch disk = slowDisk();
        answerWith("![a](" + shot + ")", () -> {});
        Client laptop = connect("laptop");
        Client phone = connect("phone");
        String revoked = phone.newChat("look");
        String deleted = laptop.newChat("look");
        await(() -> timeouts.size() == 4);

        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
        // The agent has said all of it, so nothing is cut.
        phone.next(AgentMessageEnd.class);
        assertThat(kinds(phone.history(revoked))).last().asString().startsWith("Agent ").endsWith(" end");
        laptop.delete(deleted);
        laptop.next(SessionDeleted.class);

        disk.countDown();
        await(() -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(thread -> thread.getName().equals("crawdad-picture")));
        assertThat(keptOfAgent(revoked)).isEmpty();
        assertThat(data.data().resolve("pictures").resolve(deleted)).doesNotExist();
    }

    @Test
    @Tag("PIC-25")
    @Tag("SES-10")
    @Tag("SES-13")
    void aCompletedAnswerIsNotCutWhenNobodyIsLeftOrTheServiceStops() throws Exception {
        CountDownLatch disk = slowDisk();
        answerWith("![a](a.png)", () -> {});
        Client laptop = connect("laptop");
        String left = laptop.newChat("look");
        await(() -> timeouts.size() == 2);
        laptop.connection.end();
        laptop = connect("laptop");
        String stopped = laptop.newChat("look");
        await(() -> timeouts.size() == 4);
        restart(A);
        disk.countDown();

        laptop = connect("laptop");
        for (String chat : List.of(left, stopped)) {
            laptop.open(chat);
            assertThat(kinds(laptop.history(chat))).containsExactly("User look", "Agent ![a](a.png) end");
        }
    }

    @Test
    @Tag("PIC-25")
    @Tag("SES-35")
    void aResetOfTheModeEndsACompletedAnswerAtOnce() throws Exception {
        Client laptop = connect("laptop");
        String one = laptop.newChat("first");
        laptop.idle(one);
        laptop.send(new SessionModeSet(one, "sandbox"));
        laptop.next(SessionChanged.class);
        CountDownLatch disk = slowDisk();
        answerWith("![a](a.png)", () -> {});
        laptop.send(new UserMessage(one, "look", "sandbox"));
        await(() -> timeouts.size() == 2);

        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());

        assertThat(laptop.next(AgentPicture.class).problem()).isEqualTo("missing");
        laptop.next(AgentMessageEnd.class);
        disk.countDown();
    }

    @Test
    @Tag("PIC-27")
    @Tag("SES-14")
    void theReasonsComeBeforeTheEndOfAnAnswerThatIsCutOrFails() throws Exception {
        CountDownLatch disk = slowDisk();
        answerWith("![a](a.png)", agent::waitForAWord);
        Client phone = connect("phone");
        phone.newChat("look");
        await(() -> timeouts.size() == 1);
        chats.deviceRevoked(device -> device.name().equals("phone"), Instant.now());
        phone.next(AgentPicture.class);
        phone.next(AgentMessageStopped.class);

        answerWith("![a](a.png)", () -> {
            throw new IllegalStateException("failed");
        });
        Client laptop = connect("laptop");
        laptop.newChat("look");
        laptop.next(AgentPicture.class);
        laptop.next(ProtocolMessage.Error.class);
        disk.countDown();
    }

    @Test
    @Tag("PIC-25")
    void aPictureThatWasKeptJustAsItsAnswerEndedIsDeleted() throws Exception {
        Path shot = Files.write(temp.resolve("shot.png"), PNG);
        CountDownLatch disk = slowDisk();
        AgentEvent.ToolCall call = new AgentEvent.ToolCall("m1", "t1", ToolKind.READ, "Read",
                AgentEvent.ToolStatus.DONE);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "![a](" + shot + ")"));
            listener.accept(call);
        };
        CountDownLatch kept = new CountDownLatch(1);
        Client laptop = connect("laptop");
        laptop.meanwhile = message -> {
            if (message instanceof ProtocolMessage.AgentTool tool) {
                // The chat is busy with this message, so it hears of the picture only after its end.
                disk.countDown();
                try {
                    await(() -> keptOfAgent(tool.sessionId()).size() == 1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                kept.countDown();
                chats.deviceRevoked(device -> true, Instant.now());
            }
        };
        String one = laptop.newChat("look");

        assertThat(kept.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(laptop.next(AgentPicture.class).problem()).isEqualTo("missing");
        await(() -> keptOfAgent(one).isEmpty());
    }

    @Test
    @Tag("SES-10")
    @Tag("PIC-27")
    void picturesOfAnAnswerThatWasKilledAreInItsTimeline() throws Exception {
        Path shot = Files.write(temp.resolve("shot.png"), PNG);
        String text = "![a](" + shot + ") ![b](slow.png)";
        PictureCopies.Files files = agentFiles;
        CountDownLatch slow = slowDisk();
        PictureCopies.Files held = agentFiles;
        agentFiles = (path, from) -> path.equals("slow.png") ? held.read(path, from) : files.read(path, from);
        answerWith(text, agent::waitForAWord);
        Client laptop = connect("laptop");
        String one = laptop.newChat("look");
        ProtocolMessage.Picture shown = laptop.next(AgentPicture.class).picture();

        start(A, Optional.empty());

        laptop = connect("laptop");
        laptop.open(one);
        assertThat(((TimelineEntry.Agent) laptop.history(one).get(1)).pictures()).containsExactly(
                new ProtocolMessage.AnswerPicture(1, shot.toString(), shown, null, null),
                new ProtocolMessage.AnswerPicture(2, "slow.png", null, "missing", null));
        slow.countDown();
    }

    @Test
    @Tag("SES-10")
    @Tag("PIC-27")
    void aServiceKilledWhileItWroteTheAnswerLosesNoPicture() throws Exception {
        CountDownLatch seen = new CountDownLatch(1);
        agent.script = listener -> {
            listener.accept(new AgentEvent.Start("m1"));
            listener.accept(new AgentEvent.Delta("m1", "one"));
            listener.accept(new AgentEvent.ToolCall("m1", "t1", ToolKind.READ, "a", AgentEvent.ToolStatus.DONE));
            listener.accept(new AgentEvent.Delta("m1", "![a](a.png)"));
            try {
                seen.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            listener.accept(new AgentEvent.End("m1"));
        };
        Client laptop = connect("laptop");
        String one = laptop.newChat("look");
        laptop.next(AgentPicture.class);
        Path draft = drafts().getFirst();
        byte[] content = Files.readAllBytes(draft);
        seen.countDown();
        laptop.idle(one);
        await(() -> !Files.exists(draft));
        chats.shutDown();
        Path timeline = data.data().resolve("timelines").resolve(one + ".jsonl");
        List<String> whole = Files.readAllLines(timeline);
        Files.write(timeline, whole.subList(0, whole.size() - 1));
        Files.write(draft, content);

        start(A, Optional.empty());

        laptop = connect("laptop");
        laptop.open(one);
        assertThat(((TimelineEntry.Agent) laptop.history(one).getLast()).pictures()).containsExactly(
                new ProtocolMessage.AnswerPicture(1, "a.png", null, "missing", null));
    }

    @Test
    @Tag("LOG-10")
    void theLogSaysWhyAPictureIsNotShownAndNothingOfTheFile() throws Exception {
        answerWith("![private words](/no/secret-name.png)", () -> {});
        Client laptop = connect("laptop");
        List<String> logged = logged(() -> {
            String one = laptop.newChat("look");
            laptop.idle(one);
        });

        assertThat(logged).anyMatch(line -> line.startsWith("A picture of an answer is not shown: missing"))
                .noneMatch(line -> line.contains("secret-name") || line.contains("private words"));
    }

    /** One connection and what it got, but for the changes of the folder: nothing is counted here. */
    private final class Client {

        /** Runs on the thread of the agent, inside the chat, with each message. */
        private volatile Consumer<ProtocolMessage> meanwhile = message -> {};
        private final BlockingQueue<ProtocolMessage> received = new LinkedBlockingQueue<>();
        private final List<ProtocolMessage> all = new CopyOnWriteArrayList<>();
        private final List<String> frames = new CopyOnWriteArrayList<>();
        private final ClientConnection connection;

        Client(String device) {
            connection = new ClientConnection(chats, newChats, modeId -> Optional.empty(), folder,
                    Endpoints.device(device, device), frame -> {
                        if (ProtocolCodec.read(frame) instanceof ProtocolMessage.ChangesChanged) {
                            return;
                        }
                        frames.add(frame);
                        all.add(ProtocolCodec.read(frame));
                        received.add(ProtocolCodec.read(frame));
                        meanwhile.accept(ProtocolCodec.read(frame));
                    });
        }

        void send(ProtocolMessage message) {
            connection.receive(ProtocolCodec.write(message));
        }

        /** The next message of the type; those before it are skipped. */
        <T extends ProtocolMessage> T next(Class<T> type) throws InterruptedException {
            while (true) {
                ProtocolMessage message = received.poll(5, TimeUnit.SECONDS);
                assertThat(message).as("waiting for " + type.getSimpleName()).isNotNull();
                if (type.isInstance(message)) {
                    return type.cast(message);
                }
            }
        }

        String newChat(String text) throws InterruptedException {
            send(UserMessage.ofDraft("draft", text, "ask"));
            return next(SessionOpened.class).sessionId();
        }

        /** Sends the first text of a subchat under the present reset of modes. */
        void sendSubchat(String mainId, String text, String modeId, Boolean withoutFork, String... pictures) {
            send(new UserMessage(null, "draft", text, modeId, pictures.length == 0 ? null : List.of(pictures), mainId,
                    newChats.resetId(), withoutFork));
        }

        /** Creates a subchat and gives its summary. */
        SessionSummary subchat(String mainId, String text) throws InterruptedException {
            sendSubchat(mainId, text, "ask", null);
            return next(SessionOpened.class).summary();
        }

        /** The code of the next error, which is about the new chat. */
        ErrorCode refusal() throws InterruptedException {
            ProtocolMessage.Error error = next(ProtocolMessage.Error.class);
            assertThat(error.draftId()).isEqualTo("draft");
            return error.code();
        }

        /** Waits until the list says that the chat has no answer under way. */
        void idle(String sessionId) throws InterruptedException {
            SessionSummary summary;
            do {
                summary = next(SessionChanged.class).summary();
            } while (!summary.sessionId().equals(sessionId) || !summary.state().equals("idle"));
        }

        /** Sends the text again until the agent has let go of an answer that was stopped, and waits for the answer. */
        void sendOnceLetGo(String sessionId, String text) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (true) {
                send(new UserMessage(sessionId, text, "ask"));
                ProtocolMessage reply = next(ProtocolMessage.class);
                while (reply instanceof SessionChanged changed && !changed.summary().state().equals("answering")) {
                    reply = next(ProtocolMessage.class);
                }
                if (!(reply instanceof ProtocolMessage.Error)) {
                    idle(sessionId);
                    return;
                }
                assertThat(System.nanoTime()).as("the agent lets go within 5 s").isLessThan(deadline);
                Thread.sleep(5);
            }
        }

        void open(String sessionId) throws InterruptedException {
            send(new SessionOpen(sessionId));
            assertThat(next(SessionOpened.class)).returns(sessionId, SessionOpened::sessionId)
                    .returns(null, SessionOpened::draftId);
        }

        void answer(String sessionId, AgentApprovalRequest request, String option) {
            send(new ApprovalAnswer(sessionId, request.requestId(), option));
        }

        /** Deletes the chat as this client was told of it last. */
        void delete(String sessionId) {
            delete(all.stream().map(message -> switch (message) {
                case SessionChanged changed -> changed.summary();
                case SessionOpened opened -> opened.summary();
                default -> null;
            }).filter(summary -> summary != null && summary.sessionId().equals(sessionId))
                    .reduce((earlier, later) -> later).orElseThrow());
        }

        void delete(SessionSummary shown, SessionSummary... subchats) {
            send(new SessionDelete(shown.sessionId(), shown.state(), shown.lastTurnAt(), Stream.of(subchats)
                    .map(one -> new ShownChat(one.sessionId(), one.state(), one.lastTurnAt())).toList()));
        }

        /** Deletes a main chat with its subchats; {@code shown} is the group in the order of the list. */
        void deleteGroup(List<SessionSummary> shown) {
            delete(shown.getFirst(), shown.stream().skip(1).toArray(SessionSummary[]::new));
        }

        List<SessionSummary> list() throws InterruptedException {
            send(new SessionList(null));
            return next(SessionListPage.class).sessions();
        }

        List<TimelineEntry> history(String sessionId) throws InterruptedException {
            send(new SessionHistory(sessionId, null));
            SessionHistoryPage page = next(SessionHistoryPage.class);
            assertThat(page.before()).isNull();
            return page.entries();
        }

        List<TimelineEntry> wholeHistory(String sessionId) throws InterruptedException {
            List<TimelineEntry> entries = new ArrayList<>();
            String before = null;
            do {
                send(new SessionHistory(sessionId, before));
                SessionHistoryPage page = next(SessionHistoryPage.class);
                entries.addAll(0, page.entries());
                before = page.before();
            } while (before != null);
            return entries;
        }
    }

    /** What the agent got: a text and the pictures given for it. */
    private record Got(String text, List<Picture> pictures) {}

    /** The fake agent, which can also resume sessions, or a {@link #script} in its place. */
    private static final class ResumingAgent implements AgentAdapter {

        private final FakeAgentAdapter fake = new FakeAgentAdapter();
        private final AtomicInteger started = new AtomicInteger();
        private final List<String> resumed = new CopyOnWriteArrayList<>();
        private final List<String> ended = new CopyOnWriteArrayList<>();
        private final List<String> answers = new CopyOnWriteArrayList<>();
        private final List<String> texts = new CopyOnWriteArrayList<>();
        private final List<String> renamed = new CopyOnWriteArrayList<>();
        private final List<String> moved = new CopyOnWriteArrayList<>();
        /** The ends of sessions and the moves into and out of the archive, in their order. */
        private final List<String> steps = new CopyOnWriteArrayList<>();
        private final BlockingQueue<String> wake = new LinkedBlockingQueue<>();
        private volatile List<Mode> modes = fake.modes();
        private volatile boolean resumes;
        private volatile boolean forks;
        private volatile boolean busy;
        private volatile boolean gone;
        private volatile Consumer<Consumer<AgentEvent>> script;
        private volatile Runnable whileStarting = () -> {};
        private volatile Runnable whileForking = () -> {};
        /** The external ids the fake agent has given for those of this one. */
        private final Map<String, String> records = new ConcurrentHashMap<>();
        private final List<String> forked = new CopyOnWriteArrayList<>();
        private volatile Runnable whileEnding = () -> {};
        private volatile Runnable whileSending = () -> {};
        private volatile Supplier<PicturesOutcome> pictures = () -> PicturesOutcome.TAKEN;
        private final Map<String, List<Picture>> given = new ConcurrentHashMap<>();
        private final List<Got> messages = new CopyOnWriteArrayList<>();
        private volatile Supplier<DeleteOutcome> deleting = () -> DeleteOutcome.DELETED;
        private volatile Supplier<ChangeOutcome> renaming = () -> ChangeOutcome.DONE;
        private volatile Supplier<ChangeOutcome> moving = () -> ChangeOutcome.DONE;

        void waitForAWord() {
            try {
                wake.poll(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public List<Mode> modes() {
            return modes;
        }

        @Override
        public SessionStart startSession(String modeId) {
            int number = started.incrementAndGet();
            whileStarting.run();
            SessionStart start = fake.startSession(modeId);
            records.put("external-" + number, start.externalId().orElseThrow());
            return resumes ? SessionStart.resumable(start.id(), "external-" + number)
                    : SessionStart.withoutExternalId(start.id());
        }

        @Override
        public boolean canForkSessions() {
            return forks;
        }

        @Override
        public SessionStart forkSession(String externalId, String modeId) throws SessionForkException {
            forked.add(externalId);
            whileForking.run();
            SessionStart start = fake.forkSession(records.get(externalId), modeId);
            String fork = "fork-" + forked.size();
            records.put(fork, start.externalId().orElseThrow());
            return SessionStart.resumable(start.id(), fork);
        }

        @Override
        public String resumeSession(String externalId, String modeId)
                throws SessionBusyException, SessionGoneException {
            resumed.add(externalId);
            if (busy) {
                throw new SessionBusyException("busy");
            }
            if (gone) {
                throw new SessionGoneException("gone");
            }
            return fake.startSession(modeId).id();
        }

        @Override
        public ChangeOutcome renameSession(String externalId, String title) {
            renamed.add(externalId + " " + title);
            return renaming.get();
        }

        @Override
        public ChangeOutcome archiveSession(String externalId) {
            return move("archive " + externalId);
        }

        @Override
        public ChangeOutcome unarchiveSession(String externalId) {
            return move("unarchive " + externalId);
        }

        @Override
        public DeleteOutcome deleteSession(String externalId) {
            steps.add("delete " + externalId);
            return deleting.get();
        }

        private ChangeOutcome move(String step) {
            steps.add(step);
            moved.add(step);
            return moving.get();
        }

        @Override
        public PicturesOutcome givePictures(String sessionId, List<Picture> pictures) {
            if (pictures.isEmpty()) {
                given.remove(sessionId);
                return fake.givePictures(sessionId, pictures);
            }
            PicturesOutcome outcome = this.pictures.get();
            if (outcome == PicturesOutcome.TAKEN) {
                given.put(sessionId, pictures);
                fake.givePictures(sessionId, pictures);
            }
            return outcome;
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            List<Picture> pictures = Objects.requireNonNullElse(given.remove(sessionId), List.of());
            messages.add(new Got(text, pictures));
            whileSending.run();
            if (pictures.isEmpty()) {
                texts.add(text);
            }
            if (pictures.isEmpty() && script != null) {
                script.accept(listener);
            } else {
                fake.sendMessage(sessionId, text, modeId, listener);
            }
        }

        @Override
        public void dropSessionGrants(String sessionId) {}

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            answers.add(optionId);
            wake.add("answer");
            fake.answer(sessionId, requestId, optionId);
        }

        @Override
        public boolean canStop() {
            return true;
        }

        @Override
        public void stop(String sessionId) {
            wake.add("stop");
            fake.stop(sessionId);
        }

        @Override
        public void endSession(String sessionId) {
            ended.add(sessionId);
            steps.add("end");
            whileEnding.run();
            wake.add("end");
            fake.endSession(sessionId);
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }
    }
}
