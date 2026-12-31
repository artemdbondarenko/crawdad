package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageDelta;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalClosed;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStopped;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentTool;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TurnStop;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolStatus;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpCookie;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The end-to-end path with a real server, a real {@link FakeAgentAdapter} and a real WebSocket, as
 * scenarios E1–E3 describe it. No browser takes part: the page is fetched over HTTP, the device
 * pairs with a code over HTTP and the handshake is made by a test client with the headers and the key
 * cookie a browser would send.
 */
class WalkingSkeletonTest {

    @TempDir
    Path temp;

    private final CountingAdapter adapter = new CountingAdapter(new FakeAgentAdapter());
    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final PairingCodes codes = new PairingCodes();
    private CrawdadServer server;
    private String authority;

    @BeforeEach
    void start() throws Exception {
        DeviceRegistry devices = DeviceRegistry.open(new DataDirectory(temp.resolve("data"), temp.resolve("run")),
                Clock.systemUTC());
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", adapter, Optional.empty(), devices,
                new ConnectionRegistry(), codes);
        authority = server.address().getAuthority();
        webSocketClient.start();
    }

    @AfterEach
    void stop() throws Exception {
        webSocketClient.stop();
        server.stop();
    }

    @Test
    @Tag("HTTP-1")
    @Tag("MSG-3")
    void e1ClientPageAndWebSocketOnOnePort() throws Exception {
        // The owner opens the printed address: the service serves the client page from its own port.
        HttpResponse<String> page = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(server.address()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(page.statusCode()).isEqualTo(200);

        // The owner enters the code of crawdad pair; the page gets the key cookie of this address.
        HttpCookie key = pair();

        // The page connects to /ws on the same address with the key; the service says what the agent can.
        Inbox inbox = connect(key);
        assertThat(inbox.first()).isInstanceOfSatisfying(ProtocolMessage.ServiceReady.class, ready -> {
            assertThat(ready.canStop()).isTrue();
            assertThat(ready.modes()).extracting(ProtocolMessage.Mode::id).containsExactly("ask", "sandbox");
            assertThat(ready.newChatMode()).isEqualTo("ask");
        });
        // No chat yet: the list is empty (S-SES-1).
        inbox.send(new ProtocolMessage.SessionList(null));
        assertThat(inbox.next()).isEqualTo(new ProtocolMessage.SessionListPage(List.of(), null));
    }

    @Test
    @Tag("UIPKG-4")
    @Tag("UIPKG-7")
    @Tag("UIPKG-9")
    @Tag("STYLE-2")
    void sUipkg2ADeviceThatHasNotPairedGetsTheBuiltInPackage() throws Exception {
        // No device key: the service serves the files of default from the built client (S-UIPKG-2).
        HttpResponse<String> layout = get("/ui/layout.json");
        assertThat(layout.statusCode()).isEqualTo(200);
        assertThat(layout.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(layout.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(layout.body()).contains("\"format\": 1").contains("\"conversation\"");

        HttpResponse<String> style = get("/ui/style.css");
        assertThat(style.statusCode()).isEqualTo(200);
        assertThat(style.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/css"));

        // The page imports the package into its layers from a file of its own (STYLE-2).
        HttpResponse<String> imports = get("/assets/ui.css");
        assertThat(imports.statusCode()).isEqualTo(200);
        assertThat(imports.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/css"));
        assertThat(imports.body()).contains("@import url(\"/ui/layout.css\") layer(layout);")
                .contains("@import url(\"/ui/style.css\") layer(theme);");
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(server.address().resolve(path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Tag("MSG-15")
    @Tag("MSG-16")
    @Tag("MSG-17")
    @Tag("FAKE-5")
    @Tag("FAKE-6")
    void sMsg5TheOwnerAllowsAToolCall() throws Exception {
        Inbox inbox = connect(pair());
        String sessionId = inbox.newChat("approve: hello");
        String messageId = ((AgentMessageStart) inbox.next()).messageId();
        AgentTool running = (AgentTool) inbox.next();
        assertThat(running).isEqualTo(new AgentTool(sessionId, messageId, running.toolId(), "execute", "echo hello",
                "running"));
        AgentApprovalRequest request = (AgentApprovalRequest) inbox.next();
        assertThat(request).isEqualTo(new AgentApprovalRequest(sessionId, messageId, request.requestId(),
                running.toolId(), "execute", "Run echo hello", "The fake agent asks to run: echo hello", List.of(
                        new ApprovalOption("allow", "Allow", "allow_once"),
                        new ApprovalOption("decline", "Decline", "reject_once"))));

        inbox.send(new ApprovalAnswer(sessionId, request.requestId(), "allow"));

        assertThat(inbox.next()).isEqualTo(new AgentTool(sessionId, messageId, running.toolId(), "execute",
                "echo hello", "done"));
        assertThat(text(inbox.answer())).isEqualTo("You said: hello");
    }

    @Test
    @Tag("MSG-18")
    @Tag("MSG-20")
    @Tag("FAKE-7")
    void sMsg7TheOwnerStopsTheAnswer() throws Exception {
        Inbox inbox = connect(pair());
        String sessionId = inbox.newChat("approve: hello");
        String messageId = ((AgentMessageStart) inbox.next()).messageId();
        AgentTool running = (AgentTool) inbox.next();
        AgentApprovalRequest request = (AgentApprovalRequest) inbox.next();

        inbox.send(new TurnStop(sessionId));

        assertThat(inbox.next()).isEqualTo(new AgentApprovalClosed(sessionId, messageId, request.requestId()));
        assertThat(inbox.next()).isEqualTo(new AgentTool(sessionId, messageId, running.toolId(), "execute",
                "echo hello", "declined"));
        assertThat(inbox.next()).isEqualTo(new AgentMessageStopped(sessionId, messageId));

        // The next text gets an answer in the same session.
        inbox.send(new UserMessage(sessionId, "again", "ask"));
        assertThat(text(inbox.answer())).isEqualTo("You said: again");
    }

    @Test
    @Tag("SES-13")
    @Tag("ADAPTER-14")
    void closingTheConnectionWithAnOpenRequestDeclinesItAndEndsTheSession() throws Exception {
        // The owner asks for a tool call; the request is open.
        Inbox inbox = connect(pair());
        String sessionId = inbox.newChat("approve: hello");
        String messageId = ((AgentMessageStart) inbox.next()).messageId();
        AgentTool running = (AgentTool) inbox.next();
        AgentApprovalRequest request = (AgentApprovalRequest) inbox.next();

        // The owner closes the only tab: the browser closes the WebSocket as going away.
        inbox.session.close(StatusCode.SHUTDOWN, "page reloaded", Callback.NOOP);

        // The session ends, and the agent closes the request, declines the call and stops the answer.
        List<AgentEvent> events = new ArrayList<>();
        do {
            AgentEvent event = adapter.events.poll(5, TimeUnit.SECONDS);
            assertThat(event).as("an event of the agent within 5 s").isNotNull();
            events.add(event);
        } while (!(events.getLast() instanceof AgentEvent.Stopped));
        assertThat(events.subList(3, events.size())).containsExactly(
                new AgentEvent.ApprovalClosed(messageId, request.requestId()),
                new AgentEvent.ToolCall(messageId, running.toolId(), ToolKind.EXECUTE, "echo hello",
                        ToolStatus.DECLINED),
                new AgentEvent.Stopped(messageId));
        // The session of the agent has an id of its own, which the client was not told (SES-5).
        assertThat(adapter.ended).hasSize(1).doesNotContain(sessionId);
    }

    @Test
    @Tag("MSG-1")
    @Tag("MSG-2")
    @Tag("MSG-3")
    @Tag("MSG-4")
    @Tag("MSG-5")
    @Tag("MSG-6")
    @Tag("FAKE-1")
    void e2MessageGetsAStreamedAnswer() throws Exception {
        Inbox inbox = connect(pair());
        // The owner sends a text; the answer arrives as start, several parts and end.
        String sessionId = inbox.newChat("hello walking skeleton");
        List<ProtocolMessage> first = inbox.answer();
        assertThat(first.getFirst()).isInstanceOf(AgentMessageStart.class);
        assertThat(first.getLast()).isInstanceOf(AgentMessageEnd.class);
        assertThat(first.subList(1, first.size() - 1))
                .hasSizeGreaterThanOrEqualTo(2)
                .allMatch(AgentMessageDelta.class::isInstance);

        // Every event belongs to the conversation and to one answer.
        assertThat(first).extracting(ProtocolMessage::sessionId).containsOnly(sessionId);
        assertThat(first).extracting(WalkingSkeletonTest::messageId).containsOnly(messageId(first.getFirst()));

        // The parts joined give exactly the stub's answer to this text.
        assertThat(text(first)).isEqualTo("You said: hello walking skeleton");

        // The client is ready again: a second text in the same connection gets its own answer.
        inbox.send(new UserMessage(sessionId, "second", "ask"));
        List<ProtocolMessage> second = inbox.answer();
        assertThat(messageId(second.getFirst())).isNotEqualTo(messageId(first.getFirst()));
        assertThat(text(second)).isEqualTo("You said: second");
    }

    @Test
    @Tag("WS-2")
    @Tag("WS-4")
    void e3ForeignPageIsRefused() throws Exception {
        // A page from another origin tries to open the WebSocket: refused before the upgrade.
        assertThat(handshake(authority, "http://evil.example")).startsWith("HTTP/1.1 403");

        // A request naming another host is refused the same way.
        assertThat(handshake("evil.example", "http://" + authority)).startsWith("HTTP/1.1 403");

        // No session was opened and nothing reached the adapter.
        assertThat(adapter.calls.get()).isZero();
    }

    @Test
    @Tag("MSG-1")
    @Tag("MSG-11")
    void aTooLargeMessageClosesTheConnection() throws Exception {
        Inbox inbox = connect(pair());
        inbox.first();

        // A frame one byte over the limit: the service closes the connection instead of reading it.
        inbox.session.sendText("x".repeat(CrawdadServer.MAX_TEXT_MESSAGE_SIZE + 1), Callback.NOOP);

        assertThat(inbox.closed.get(5, TimeUnit.SECONDS)).isEqualTo(StatusCode.MESSAGE_TOO_LARGE);
        assertThat(adapter.calls.get()).isZero();
    }

    @Test
    @Tag("MSG-1")
    void aMessageOfExactly64KibIsAccepted() throws Exception {
        Inbox inbox = connect(pair());
        String sessionId = inbox.newChat("hello");
        inbox.answer();

        // Letters of two bytes and an emoji of four, so that the limit is counted in bytes, not characters.
        String frame = messageOfBytes(sessionId, CrawdadServer.MAX_TEXT_MESSAGE_SIZE);
        assertThat(frame.getBytes(StandardCharsets.UTF_8)).hasSize(65_536);
        assertThat(frame.length()).isLessThan(65_536);
        inbox.session.sendText(frame, Callback.NOOP);

        String text = ((UserMessage) ProtocolCodec.read(frame)).text();
        assertThat(text(inbox.answer())).isEqualTo("You said: " + text);
        assertThat(inbox.closed).isNotDone();
    }

    @Test
    @Tag("MSG-1")
    @Tag("MSG-11")
    void aMessageOneByteOver64KibInFewerCharactersClosesTheConnection() throws Exception {
        Inbox inbox = connect(pair());
        String sessionId = inbox.newChat("hello");
        inbox.answer();
        int calls = adapter.calls.get();

        String frame = messageOfBytes(sessionId, CrawdadServer.MAX_TEXT_MESSAGE_SIZE + 1);
        assertThat(frame.getBytes(StandardCharsets.UTF_8)).hasSize(65_537);
        assertThat(frame.length()).isLessThan(65_536);
        inbox.session.sendText(frame, Callback.NOOP);

        assertThat(inbox.closed.get(5, TimeUnit.SECONDS)).isEqualTo(StatusCode.MESSAGE_TOO_LARGE);
        assertThat(adapter.calls.get()).isEqualTo(calls);
    }

    /** A {@code user.message} whose frame is exactly {@code size} bytes of UTF-8, its text mostly not ASCII. */
    private static String messageOfBytes(String sessionId, int size) {
        // The frame around the text: a message with the one-byte text "x", less that byte.
        int around =
                ProtocolCodec.write(new UserMessage(sessionId, "x", "ask")).getBytes(StandardCharsets.UTF_8).length - 1;
        // 14 bytes: four Cyrillic letters, a lobster and the spaces the fake agent splits its answer at.
        String word = "\u043a\u0440\u0430\u0431 \ud83e\udd9e ";
        int wordBytes = word.getBytes(StandardCharsets.UTF_8).length;
        int left = size - around;
        StringBuilder text = new StringBuilder(word.repeat(left / wordBytes));
        left %= wordBytes;
        text.append("\u0436".repeat(left / 2)).append("x".repeat(left % 2));
        return ProtocolCodec.write(new UserMessage(sessionId, text.toString(), "ask"));
    }

    /** Exchanges a fresh code of {@code crawdad pair} for the key cookie, as the page does. */
    private HttpCookie pair() throws Exception {
        HttpResponse<String> paired = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(server.address().resolve("/pair"))
                        .header("Origin", "http://" + authority)
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"code\":\"" + codes.issue(null).code() + "\",\"check\":\"KXRT\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(paired.statusCode()).isEqualTo(204);
        return HttpCookie.parse(paired.headers().firstValue("Set-Cookie").orElseThrow()).getFirst();
    }

    private Inbox connect(HttpCookie key) throws Exception {
        Inbox inbox = new Inbox();
        ClientUpgradeRequest request = new ClientUpgradeRequest(
                URI.create("ws://" + authority + CrawdadServer.WEBSOCKET_PATH));
        request.setHeader("Origin", "http://" + authority);
        request.setCookies(List.of(new HttpCookie(key.getName(), key.getValue())));
        inbox.session = webSocketClient.connect(inbox, request).get(5, TimeUnit.SECONDS);
        return inbox;
    }

    /** Sends a raw WebSocket handshake to the server and returns the status line of the answer. */
    private String handshake(String host, String origin) throws IOException {
        URI address = server.address();
        try (Socket socket = new Socket(address.getHost(), address.getPort())) {
            socket.setSoTimeout(5000);
            String request = "GET " + CrawdadServer.WEBSOCKET_PATH + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "Origin: " + origin + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                    .readLine();
        }
    }

    private static String messageId(ProtocolMessage message) {
        return switch (message) {
            case AgentMessageStart start -> start.messageId();
            case AgentMessageDelta delta -> delta.messageId();
            case AgentMessageEnd end -> end.messageId();
            default -> throw new AssertionError("Not a part of an answer: " + message);
        };
    }

    private static String text(List<ProtocolMessage> answer) {
        StringBuilder text = new StringBuilder();
        answer.stream().filter(AgentMessageDelta.class::isInstance)
                .forEach(delta -> text.append(((AgentMessageDelta) delta).text()));
        return text.toString();
    }

    /** The test's end of the WebSocket: collects incoming messages. Public because Jetty requires it. */
    public static final class Inbox implements Session.Listener.AutoDemanding {

        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        Session session;

        @Override
        public void onWebSocketText(String text) {
            frames.add(text);
        }

        @Override
        public void onWebSocketClose(int statusCode, String reason, Callback callback) {
            closed.complete(statusCode);
            callback.succeed();
        }

        /** The server closing the connection is what some tests expect; nothing to report. */
        @Override
        public void onWebSocketError(Throwable cause) {}

        void send(ProtocolMessage message) {
            session.sendText(ProtocolCodec.write(message), Callback.NOOP);
        }

        /** Sends the first text of a new chat and returns the id the chat got; the answer follows. */
        String newChat(String text) throws InterruptedException {
            send(UserMessage.ofDraft("draft", text, "ask"));
            return ((ProtocolMessage.SessionOpened) next()).sessionId();
        }

        /** The next message but {@code service.ready} and the changes of the list of chats and of the folder. */
        ProtocolMessage next() throws InterruptedException {
            ProtocolMessage message = first();
            while (message instanceof ProtocolMessage.ServiceReady
                    || message instanceof ProtocolMessage.ChangesChanged
                    || message instanceof ProtocolMessage.SessionChanged) {
                message = first();
            }
            return message;
        }

        ProtocolMessage first() throws InterruptedException {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("a message from the service within 5 s").isNotNull();
            return ProtocolCodec.read(frame);
        }

        /** Reads one whole answer, from its start up to and including its end. */
        List<ProtocolMessage> answer() throws InterruptedException {
            List<ProtocolMessage> answer = new ArrayList<>();
            do {
                answer.add(next());
            } while (!(answer.getLast() instanceof AgentMessageEnd));
            return answer;
        }
    }

    /** Passes everything to the real adapter and counts how often it was called. */
    private static final class CountingAdapter implements AgentAdapter {

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            delegate.answer(sessionId, requestId, optionId);
        }

        @Override
        public boolean canStop() {
            return delegate.canStop();
        }

        @Override
        public void stop(String sessionId) {
            delegate.stop(sessionId);
        }

        @Override
        public void endSession(String sessionId) {
            ended.add(sessionId);
            delegate.endSession(sessionId);
        }

        private final AgentAdapter delegate;
        final AtomicInteger calls = new AtomicInteger();
        final List<String> ended = new CopyOnWriteArrayList<>();
        /** Every event the agent sent, also those the service no longer passes to a closed connection. */
        final BlockingQueue<AgentEvent> events = new LinkedBlockingQueue<>();

        CountingAdapter(AgentAdapter delegate) {
            this.delegate = delegate;
        }

        @Override
        public List<Mode> modes() {
            return delegate.modes();
        }

        @Override
        public SessionStart startSession(String modeId) {
            calls.incrementAndGet();
            return delegate.startSession(modeId);
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            calls.incrementAndGet();
            delegate.sendMessage(sessionId, text, modeId, event -> {
                events.add(event);
                listener.accept(event);
            });
        }
    }
}
