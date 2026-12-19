package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionStarted;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TrustItem;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatModeStore;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrust;
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrustStore;
import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Trust in the working folder on a real server with the fake agent and two devices ({@code S-TRUST-1} to 6). */
class FolderTrustServerTest {

    private static final String UNTRUSTED =
            "The owner has not trusted the working folder; the text was not sent to the agent";

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private Path folder;
    private DataDirectory data;
    private DeviceRegistry devices;
    private CountingAgent agent;
    private CrawdadServer server;
    private String laptopKey;
    private String phoneKey;

    @BeforeEach
    void start() throws Exception {
        folder = Files.createDirectory(temp.resolve("project"));
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        devices = DeviceRegistry.open(data, Clock.systemUTC());
        laptopKey = devices.add("laptop", Listener.LOOPBACK).key();
        phoneKey = devices.add("phone", Listener.LOOPBACK).key();
        webSocketClient.start();
        startServer();
    }

    private void startServer() throws Exception {
        agent = new CountingAgent(folder);
        NewChatMode newChats = new NewChatMode(
                new ModePolicy(agent.modes(), folder, data.data(), Path.of("/no/home")), NewChatModeStore.in(data),
                "fake", folder, InstantSource.system());
        FolderTrust trust = new FolderTrust("fake", agent, folder,
                FolderTrustStore.in(data, devices.lastRevocation()), Clock.systemUTC());
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", agent, Optional.empty(),
                devices, connections, new PairingCodes(), CrawdadServer.Heartbeat.DEFAULT, Optional.empty(),
                newChats, trust);
    }

    @AfterEach
    void stop() throws Exception {
        webSocketClient.stop();
        server.stop();
    }

    /** {@code S-TRUST-1}. */
    @Test
    @Tag("TRUST-1")
    @Tag("TRUST-2")
    @Tag("TRUST-4")
    @Tag("TRUST-6")
    @Tag("TRUST-8")
    void theAgentGetsNoTextBeforeTheOwnerTrustsTheFolder() throws Exception {
        write("fake-hooks.txt", "lint: ./lint.sh");
        write("FAKE.md", "Be brief.");
        Inbox laptop = connect(laptopKey);
        Inbox phone = connect(phoneKey);
        assertThat(laptop.next(ServiceReady.class).folderTrusted()).isFalse();
        String session = laptop.next(SessionStarted.class).sessionId();
        phone.next(SessionStarted.class);

        laptop.send(new UserMessage(session, "hi"));
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(session, UNTRUSTED));
        // Changing modes works all the same.
        laptop.send(new SessionModeSet(session, "sandbox"));
        assertThat(laptop.next(SessionChanged.class).summary().modeId()).isEqualTo("sandbox");
        assertThat(agent.calls).isEmpty();

        laptop.send(new FolderTrustGet(null));
        FolderTrustPage page = laptop.next(FolderTrustPage.class);
        assertThat(page.items()).containsExactly(
                new TrustItem("fake-hooks.txt", "hook", "lint", "new", null, true, null),
                new TrustItem("FAKE.md", "instructions", null, "new", null, true, "+Be brief."));
        laptop.send(new FolderTrustGive("fake", folder.toString(), page.fingerprint()));
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(true));
        assertThat(phone.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(true));

        laptop.send(new UserMessage(session, "hi"));
        assertThat(laptop.next(AgentMessageEnd.class).sessionId()).isEqualTo(session);
        laptop.send(new UserMessage(session, "again"));
        laptop.next(AgentMessageEnd.class);
        // One session for both texts, in the mode the owner chose before there was one.
        assertThat(agent.calls).containsExactly("start sandbox");

        server.stop();
        startServer();
        assertThat(connect(laptopKey).next(ServiceReady.class).folderTrusted()).isTrue();
    }

    /** {@code S-TRUST-2}. */
    @Test
    @Tag("TRUST-3")
    @Tag("TRUST-4")
    @Tag("TRUST-5")
    @Tag("TRUST-7")
    void aChangeBeforeATextIsToldToEveryoneAndEndsEverySession() throws Exception {
        write("fake-hooks.txt", "lint: ./lint.sh");
        Inbox laptop = trustingLaptop();
        Inbox phone = connect(phoneKey);
        assertThat(phone.next(ServiceReady.class).folderTrusted()).isTrue();
        String session = phone.next(SessionStarted.class).sessionId();
        write("fake-hooks.txt", "lint: ./lint.sh\nformat: ./format.sh");

        phone.send(new UserMessage(session, "hi"));

        assertThat(phone.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        assertThat(phone.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(session, UNTRUSTED));
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        agent.await("end");
        // A new connection is told too, and starts nothing.
        Inbox another = connect(phoneKey);
        assertThat(another.next(ServiceReady.class).folderTrusted()).isFalse();
        another.next(SessionStarted.class);

        FolderTrustPage page = ask(phone);
        assertThat(page.unchanged()).isEqualTo(1);
        assertThat(page.items()).extracting(TrustItem::name, TrustItem::change)
                .containsExactly(tuple("format", "new"));
        give(phone, page);
        assertThat(phone.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(true));
        phone.send(new UserMessage(session, "hi"));
        phone.next(AgentMessageEnd.class);
        assertThat(agent.calls).containsExactly("start ask", "end", "start ask");
    }

    /** {@code S-TRUST-3}. */
    @Test
    @Tag("TRUST-3")
    @Tag("TRUST-5")
    void aChangeDuringAnAnswerIsFoundAfterItAndLetsTheOthersFinish() throws Exception {
        write("FAKE.md", "Be brief.\n");
        Inbox laptop = trustingLaptop();
        Inbox phone = connect(phoneKey);
        String waiting = phone.next(SessionStarted.class).sessionId();
        phone.send(new UserMessage(waiting, "approve: one"));
        AgentApprovalRequest open = phone.next(AgentApprovalRequest.class);
        Inbox other = connect(laptopKey);
        String session = other.next(SessionStarted.class).sessionId();
        agent.duringTurn = () -> write("FAKE.md", "Be brief.\nBe kind.\n");

        other.send(new UserMessage(session, "hi"));

        other.next(AgentMessageEnd.class);
        assertThat(other.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        assertThat(ask(other).items()).extracting(TrustItem::diff).containsExactly("+Be kind.");
        // The answer under way on the phone goes on to its end, and only then its session ends.
        assertThat(phone.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        agent.await("end");
        assertThat(agent.calls).containsOnlyOnce("end");
        phone.send(new ApprovalAnswer(waiting, open.requestId(), "allow"));
        phone.next(AgentMessageEnd.class);
        agent.await("end", "end");
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
    }

    /** {@code S-TRUST-4}. */
    @Test
    @Tag("TRUST-6")
    @Tag("TRUST-8")
    void anAnswerToAnOutdatedQuestionTrustsNothing() throws Exception {
        Inbox laptop = connect(laptopKey);
        laptop.next(SessionStarted.class);
        FolderTrustPage page = ask(laptop);
        write("FAKE.md", "Be brief.");

        give(laptop, page);

        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(null,
                "What the agent reads in the folder has changed; look at it again"));
        assertThat(ask(laptop).items()).hasSize(1);
        laptop.send(new FolderTrustGet("7"));
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(null, "Unknown cursor"));

        Files.write(folder.resolve("FAKE.md"), new byte[2 * 1024 * 1024]);
        laptop.send(new FolderTrustGet(null));
        assertThat(laptop.next(ProtocolMessage.Error.class).message()).contains("FAKE.md");
        // The pages of the question before are gone with it.
        laptop.send(new FolderTrustGet("1"));
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(null, "Unknown cursor"));
        give(laptop, page);
        assertThat(laptop.next(ProtocolMessage.Error.class).message()).contains("FAKE.md");
        laptop.nothing();
    }

    @Test
    @Tag("TRUST-6")
    void theNextPagesComeFromTheSameListing() throws Exception {
        StringBuilder hooks = new StringBuilder();
        for (int i = 0; i < 900; i++) {
            hooks.append("hook-").append(i).append("-").append("x".repeat(80)).append(": ./run.sh\n");
        }
        write("fake-hooks.txt", hooks.toString());
        Inbox laptop = connect(laptopKey);
        laptop.next(SessionStarted.class);
        FolderTrustPage first = ask(laptop);
        write("fake-hooks.txt", "");

        laptop.send(new FolderTrustGet(first.nextCursor()));

        FolderTrustPage second = laptop.next(FolderTrustPage.class);
        assertThat(second.fingerprint()).isEqualTo(first.fingerprint());
        assertThat(second.items()).isNotEmpty().doesNotContainAnyElementsOf(first.items());
    }

    /** {@code S-TRUST-6}. */
    @Test
    @Tag("TRUST-10")
    @Tag("DEV-6")
    void revokingAnyDeviceTakesTheTrustBack() throws Exception {
        write("FAKE.md", "Be brief.");
        Inbox laptop = trustingLaptop();
        laptop.send(new UserMessage(laptop.started, "hi"));
        laptop.next(AgentMessageEnd.class);

        devices.revoke("phone", connections);

        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        FolderTrustPage page = ask(laptop);
        assertThat(page.items()).extracting(TrustItem::change).containsExactly("new");
        assertThat(data.data().resolve("folder-trust.json")).hasContent("{\"version\":1,\"folders\":[]}");
        agent.await("end");
    }

    @Test
    @Tag("TRUST-10")
    @Tag("TRUST-5")
    void aRevocationBetweenTheCheckAndTheTurnKeepsTheTextFromTheAgent() throws Exception {
        Inbox laptop = trustingLaptop();
        String session = laptop.started;
        // The listing of the check before the turn is the last thing before the text goes out.
        agent.afterListing = () -> devices.revoke("phone", connections);

        laptop.send(new UserMessage(session, "hi"));

        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new ProtocolMessage.Error(session, UNTRUSTED));
    }

    @Test
    @Tag("TRUST-8")
    @Tag("TRUST-10")
    void aDeviceRevokedWhileItsAnswerWasOnTheWayTrustsNothing() throws Exception {
        Inbox phone = connect(phoneKey);
        phone.next(SessionStarted.class);
        FolderTrustPage page = ask(phone);
        synchronized (devices) {
            // The answer reaches the service and waits for the registry, which the revocation holds.
            give(phone, page);
            Thread.sleep(300);
            devices.revoke("phone", connections);
        }
        assertThat(phone.closed.get(5, TimeUnit.SECONDS)).isEqualTo("4001 unpaired");

        assertThat(connect(laptopKey).next(ServiceReady.class).folderTrusted()).isFalse();
    }

    @Test
    @Tag("TRUST-4")
    @Tag("TRUST-10")
    void aRevocationWhileTheSessionStartsKeepsTheTextFromTheAgent() throws Exception {
        Inbox laptop = trustingLaptop();
        agent.duringStart = () -> devices.revoke("phone", connections);

        laptop.send(new UserMessage(laptop.started, "hi"));

        assertThat(laptop.next(ProtocolMessage.class)).isEqualTo(new FolderTrustChanged(false));
        assertThat(laptop.next(ProtocolMessage.class))
                .isEqualTo(new ProtocolMessage.Error(laptop.started, UNTRUSTED));
        agent.await("end");
    }

    @Test
    @Tag("MSG-9")
    void anAgentThatCannotStartIsToldAndTriedAgainWithTheNextText() throws Exception {
        Inbox laptop = trustingLaptop();
        agent.duringStart = () -> {
            throw new IOException("secret");
        };

        laptop.send(new UserMessage(laptop.started, "hi"));
        assertThat(laptop.next(ProtocolMessage.class))
                .isEqualTo(new ProtocolMessage.Error(laptop.started, "The agent could not answer"));

        laptop.send(new UserMessage(laptop.started, "again"));
        laptop.next(AgentMessageEnd.class);
    }

    @Test
    @Tag("TRUST-8")
    void trustThatCannotBeSavedIsNotGiven() throws Exception {
        Inbox laptop = connect(laptopKey);
        laptop.next(SessionStarted.class);
        FolderTrustPage page = ask(laptop);
        // A folder in the place of the file cannot be replaced.
        Files.createDirectories(data.data().resolve("folder-trust.json").resolve("in-the-way"));

        give(laptop, page);

        assertThat(laptop.next(ProtocolMessage.class))
                .isEqualTo(new ProtocolMessage.Error(null, "The trust in the folder could not be saved"));
        assertThat(connect(laptopKey).next(ServiceReady.class).folderTrusted()).isFalse();
    }

    /** Connected, with the folder trusted from here, once everything before that has been read. */
    private Inbox trustingLaptop() throws Exception {
        Inbox laptop = connect(laptopKey);
        laptop.started = laptop.next(SessionStarted.class).sessionId();
        give(laptop, ask(laptop));
        laptop.next(FolderTrustChanged.class);
        agent.calls.clear();
        return laptop;
    }

    private static FolderTrustPage ask(Inbox inbox) throws InterruptedException {
        inbox.send(new FolderTrustGet(null));
        return inbox.next(FolderTrustPage.class);
    }

    private static void give(Inbox inbox, FolderTrustPage page) {
        inbox.send(new FolderTrustGive(page.adapter(), page.folder(), page.fingerprint()));
    }

    private void write(String file, String text) throws IOException {
        Files.writeString(folder.resolve(file), text);
    }

    private interface Step {
        void run() throws Exception;
    }

    /** The fake agent, with what happens in the middle of a listing or a turn. */
    private static final class CountingAgent implements AgentAdapter {

        private final AgentAdapter fake;
        private final List<String> calls = new CopyOnWriteArrayList<>();
        private volatile Step duringTurn;
        private volatile Step afterListing;
        private volatile Step duringStart;

        private CountingAgent(Path folder) {
            fake = new FakeAgentAdapter(folder);
        }

        /** Waits until the sessions that ended are as many as the arguments. */
        private void await(String... ends) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (calls.stream().filter("end"::equals).count() < ends.length) {
                assertThat(System.nanoTime()).as("waiting for a session to end").isLessThan(deadline);
                Thread.sleep(5);
            }
        }

        private static void run(Step step) {
            try {
                if (step != null) {
                    step.run();
                }
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public List<ConfigurationItem> repositoryConfiguration() throws RepositoryConfigurationException {
            List<ConfigurationItem> items = fake.repositoryConfiguration();
            Step step = afterListing;
            afterListing = null;
            run(step);
            return items;
        }

        @Override
        public List<Mode> modes() {
            return fake.modes();
        }

        @Override
        public SessionStart startSession(String modeId) {
            Step step = duringStart;
            duringStart = null;
            run(step);
            calls.add("start " + modeId);
            return fake.startSession(modeId);
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            run(duringTurn);
            fake.sendMessage(sessionId, text, modeId, listener);
        }

        @Override
        public void dropSessionGrants(String sessionId) {
            calls.add("drop");
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            fake.answer(sessionId, requestId, optionId);
        }

        @Override
        public boolean canStop() {
            return fake.canStop();
        }

        @Override
        public void stop(String sessionId) {
            fake.stop(sessionId);
        }

        @Override
        public void endSession(String sessionId) {
            fake.endSession(sessionId);
            calls.add("end");
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }
    }

    private Inbox connect(String key) throws Exception {
        String authority = server.address().getAuthority();
        Inbox inbox = new Inbox();
        ClientUpgradeRequest request = new ClientUpgradeRequest(
                URI.create("ws://" + authority + CrawdadServer.WEBSOCKET_PATH));
        request.setHeader("Origin", "http://" + authority);
        request.setCookies(List.of(new HttpCookie("crawdad_device_" + server.address().getPort(), key)));
        inbox.session = webSocketClient.connect(inbox, request).get(5, TimeUnit.SECONDS);
        return inbox;
    }

    /** What one client got, in order. Public because Jetty calls the listener methods only on a public class. */
    public static final class Inbox implements Session.Listener.AutoDemanding {

        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<String> closed = new CompletableFuture<>();
        Session session;
        /** The id of the chat, when {@code trustingLaptop} read it. */
        String started;

        @Override
        public void onWebSocketText(String text) {
            frames.add(text);
        }

        @Override
        public void onWebSocketClose(int statusCode, String reason, Callback callback) {
            closed.complete(statusCode + " " + reason);
            callback.succeed();
        }

        /** Nothing more has come. */
        void nothing() throws InterruptedException {
            assertThat(frames.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }

        void send(ProtocolMessage message) {
            session.sendText(ProtocolCodec.write(message), Callback.NOOP);
        }

        /** The next message of the type; those before it are skipped. */
        <T extends ProtocolMessage> T next(Class<T> type) throws InterruptedException {
            while (true) {
                String frame = frames.poll(5, TimeUnit.SECONDS);
                assertThat(frame).as("waiting for " + type.getSimpleName()).isNotNull();
                ProtocolMessage message = ProtocolCodec.read(frame);
                if (type.isInstance(message)) {
                    return type.cast(message);
                }
            }
        }
    }
}
