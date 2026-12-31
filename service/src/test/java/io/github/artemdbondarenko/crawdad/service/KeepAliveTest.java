package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageDelta;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.CrawdadServer.Heartbeat;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.lang.reflect.Proxy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.eclipse.jetty.util.component.AbstractLifeCycle;
import org.eclipse.jetty.util.thread.Scheduler;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A conversation the owner pauses: the service pings the client and keeps the connection while the client
 * answers, and closes a connection the client has gone silent on (S-MSG-3). The intervals are shortened from
 * 30 and 90 seconds so that the tests take a second each.
 */
class KeepAliveTest {

    private static final Heartbeat SHORT = new Heartbeat(Duration.ofMillis(100), Duration.ofMillis(600));

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final PairingCodes codes = new PairingCodes();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private CrawdadServer server;
    private DeviceRegistry devices;

    @AfterEach
    void stop() throws Exception {
        webSocketClient.stop();
        if (server != null) {
            server.stop();
        }
    }

    @Test
    @Tag("MSG-12")
    @Tag("MSG-13")
    void keepsWebSocketsAliveWithThe30And90SecondsOfTheSpecification() throws Exception {
        server = start(Optional.empty());

        assertThat(server.heartbeat()).isEqualTo(new Heartbeat(Duration.ofSeconds(30), Duration.ofSeconds(90)));
        // Jetty's own timeout must not close a connection before the service's own close does.
        assertThat(server.webSocketIdleTimeout()).isGreaterThan(Duration.ofSeconds(90));
    }

    @Test
    @Tag("MSG-12")
    void aSilentConversationStaysOpenWhileTheClientAnswersThePings() throws Exception {
        server = start(Optional.of(SHORT));
        Client client = connect(new Client(true));
        assertThat(client.next()).isInstanceOf(ProtocolMessage.ServiceReady.class);

        // The owner sends nothing for three times as long as a silent connection may last.
        Thread.sleep(SHORT.idleTimeout().multipliedBy(3).toMillis());

        assertThat(client.closed).isNotDone();
        assertThat(client.pings.get()).isGreaterThanOrEqualTo(10);
        // The next text gets an answer.
        client.send(UserMessage.ofDraft("draft", "still here", "ask"));
        assertThat(client.next()).isInstanceOf(ProtocolMessage.SessionOpened.class);
        assertThat(client.next()).isInstanceOf(AgentMessageStart.class);
    }

    @Test
    @Tag("MSG-12")
    @Tag("MSG-13")
    void aClientThatStopsAnsweringIsClosedAfterTheIdleTimeout() throws Exception {
        server = start(Optional.of(SHORT));
        long connected = System.nanoTime();
        // A phone that left the network: pings reach nothing that answers.
        Client client = connect(new Client(false));
        assertThat(client.next()).isInstanceOf(ProtocolMessage.ServiceReady.class);

        // Closed by the service's own check, not by Jetty's backstop, which would close later with another reason.
        assertThat(client.closed.get(5, TimeUnit.SECONDS)).isEqualTo("1001 idle");

        Duration open = Duration.ofNanos(System.nanoTime() - connected);
        // That it is not closed later than that is checked in theIdleCheckIsDueRightAtTheIdleTimeout.
        assertThat(open).isGreaterThanOrEqualTo(SHORT.idleTimeout());
        assertThat(client.pings.get()).isGreaterThanOrEqualTo(3);
        // The closed connection leaves the registry: revoking the device later has nothing to close.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!connections.connectionsOf(onlyDevice()).isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(connections.connectionsOf(onlyDevice())).isEmpty();
    }

    /** A scheduler that runs nothing by itself and remembers what it was given. */
    private static final class ByHand extends AbstractLifeCycle implements Scheduler {

        private record Due(Runnable task, Duration delay) {}

        private final List<Due> given = new ArrayList<>();

        @Override
        public Task schedule(Runnable task, long delay, TimeUnit units) {
            given.add(new Due(task, Duration.of(delay, units.toChronoUnit())));
            return () -> true;
        }
    }

    /** Looks at when the check is due, not at when it ran: that depends on how busy the computer is. */
    @Test
    @Tag("MSG-13")
    void theIdleCheckIsDueRightAtTheIdleTimeout() throws Exception {
        ByHand scheduler = new ByHand();
        List<String> closed = new ArrayList<>();
        Session session = (Session) Proxy.newProxyInstance(Session.class.getClassLoader(),
                new Class<?>[] {Session.class}, (proxy, method, args) -> {
                    if (method.getName().equals("close") && args != null) {
                        closed.add(args[0] + " " + args[1]);
                    }
                    return method.getReturnType() == boolean.class ? false : null;
                });
        CrawdadServer.Endpoint endpoint = Endpoints.of(new FakeAgentAdapter(), connections, "id", scheduler, SHORT);

        endpoint.onWebSocketOpen(session);

        assertThat(scheduler.given).extracting(ByHand.Due::delay)
                .containsExactly(SHORT.pingInterval(), SHORT.idleTimeout());
        assertThat(SHORT.idleTimeout()).isLessThan(SHORT.jettyIdleTimeout());
        // After a silence of that long the first check closes the connection and does not ask for another one.
        Thread.sleep(SHORT.idleTimeout().plusMillis(1));
        scheduler.given.getLast().task().run();
        assertThat(closed).containsExactly("1001 idle");
        assertThat(scheduler.given).hasSize(2);
        endpoint.onWebSocketClose(1001, "idle", Callback.NOOP);
    }

    @Test
    @Tag("MSG-12")
    void anAnswerThatTakesLongerThanTheIdleTimeoutKeepsItsConnection() throws Exception {
        // An agent at work: the answer starts, then nothing comes for three idle timeouts, as Codex reading files.
        long pause = SHORT.idleTimeout().multipliedBy(3).toMillis();
        AgentAdapter slow = new AgentAdapter() {
            @Override
            public SessionStart startSession(String modeId) {
                return SessionStart.withoutExternalId("slow");
            }

            @Override
            public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
                listener.accept(new AgentEvent.Start("m"));
                try {
                    Thread.sleep(pause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                listener.accept(new AgentEvent.Delta("m", "done"));
                listener.accept(new AgentEvent.End("m"));
            }

            @Override
            public boolean executesRepositoryConfiguration() {
                return false;
            }

            @Override
            public void answer(String sessionId, String requestId, String optionId) {}

            @Override
            public boolean canStop() {
                return false;
            }

            @Override
            public void stop(String sessionId) {}

            @Override
            public void endSession(String sessionId) {}
        };
        server = start(Optional.of(SHORT), slow);
        Client client = connect(new Client(true));
        assertThat(client.next()).isInstanceOf(ProtocolMessage.ServiceReady.class);

        client.send(UserMessage.ofDraft("draft", "read everything", "default"));

        assertThat(client.next()).isInstanceOf(ProtocolMessage.SessionOpened.class);
        assertThat(client.next()).isInstanceOf(AgentMessageStart.class);
        assertThat(client.frames.poll(pause + 5000, TimeUnit.MILLISECONDS)).isNotNull()
                .satisfies(frame -> assertThat(ProtocolCodec.read(frame)).isInstanceOf(AgentMessageDelta.class));
        assertThat(client.next()).isInstanceOf(AgentMessageEnd.class);
        assertThat(client.closed).isNotDone();
        assertThat(client.pings.get()).isGreaterThanOrEqualTo(10);
    }

    @Test
    @Tag("MSG-13")
    void messagesAloneKeepAConnectionOpen() throws Exception {
        server = start(Optional.of(SHORT));
        Client client = connect(new Client(false));
        assertThat(client.next()).isInstanceOf(ProtocolMessage.ServiceReady.class);

        // No pongs, but a text more often than the idle timeout: the connection carries traffic.
        for (int i = 0; i < 4; i++) {
            Thread.sleep(SHORT.idleTimeout().dividedBy(2).toMillis());
            client.send(UserMessage.ofDraft("draft", "text " + i, "ask"));
        }

        assertThat(client.closed).isNotDone();
    }

    @Test
    void refusesPingsTooRareToKeepAConnectionAlive() {
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new Heartbeat(Duration.ofSeconds(90), Duration.ofSeconds(90)));
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new Heartbeat(Duration.ZERO, Duration.ofSeconds(90)));
    }

    private String onlyDevice() {
        return devices.devices(true).getFirst().id();
    }

    private CrawdadServer start(Optional<Heartbeat> heartbeat) throws Exception {
        return start(heartbeat, new FakeAgentAdapter());
    }

    private CrawdadServer start(Optional<Heartbeat> heartbeat, AgentAdapter adapter) throws Exception {
        devices = DeviceRegistry.open(new DataDirectory(temp.resolve("data"), temp.resolve("run")),
                Clock.systemUTC());
        ServiceConfig config = new ServiceConfig("127.0.0.1", 0);
        CrawdadServer started = heartbeat.isPresent()
                ? CrawdadServer.start(config, "static/", adapter, Optional.empty(), devices, connections, codes,
                        heartbeat.get())
                : CrawdadServer.start(config, "static/", adapter, Optional.empty(), devices, connections, codes);
        webSocketClient.start();
        return started;
    }

    private Client connect(Client client) throws Exception {
        String authority = server.address().getAuthority();
        HttpResponse<String> paired = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(server.address().resolve("/pair"))
                        .header("Origin", "http://" + authority)
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"code\":\"" + codes.issue(null).code() + "\",\"check\":\"KXRT\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(paired.statusCode()).isEqualTo(204);
        HttpCookie key = HttpCookie.parse(paired.headers().firstValue("Set-Cookie").orElseThrow()).getFirst();

        ClientUpgradeRequest request = new ClientUpgradeRequest(
                URI.create("ws://" + authority + CrawdadServer.WEBSOCKET_PATH));
        request.setHeader("Origin", "http://" + authority);
        request.setCookies(List.of(new HttpCookie(key.getName(), key.getValue())));
        client.session = webSocketClient.connect(client, request).get(5, TimeUnit.SECONDS);
        return client;
    }

    /**
     * The test's end of the WebSocket: counts the service's pings and answers them only if told to, as a
     * browser does or as a phone that has left the network does not. Public because Jetty requires it.
     */
    public static final class Client implements Session.Listener.AutoDemanding {

        private final boolean answersPings;
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final AtomicInteger pings = new AtomicInteger();
        /** The status code and reason the service closed with; -1 and none if it dropped the connection. */
        final CompletableFuture<String> closed = new CompletableFuture<>();
        Session session;

        Client(boolean answersPings) {
            this.answersPings = answersPings;
        }

        @Override
        public void onWebSocketText(String text) {
            frames.add(text);
        }

        /** Overriding this turns off the automatic pong of Jetty's client. */
        @Override
        public void onWebSocketPing(ByteBuffer payload) {
            pings.incrementAndGet();
            if (answersPings) {
                session.sendPong(payload, Callback.NOOP);
            }
        }

        @Override
        public void onWebSocketClose(int statusCode, String reason, Callback callback) {
            closed.complete(statusCode + " " + reason);
            callback.succeed();
        }

        /** The service dropping the connection is what some tests expect; nothing to report. */
        @Override
        public void onWebSocketError(Throwable cause) {
            closed.complete("-1");
        }

        void send(ProtocolMessage message) {
            session.sendText(ProtocolCodec.write(message), Callback.NOOP);
        }

        /** The next message but the changes of the list of chats and of the folder. */
        ProtocolMessage next() throws InterruptedException {
            ProtocolMessage message = first();
            return message instanceof ProtocolMessage.SessionChanged
                    || message instanceof ProtocolMessage.ChangesChanged ? next() : message;
        }

        private ProtocolMessage first() throws InterruptedException {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("a message from the service within 5 s").isNotNull();
            return ProtocolCodec.read(frame);
        }
    }
}
