package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpened;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SettingsChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SettingsNewChatModeSet;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.changes.Changes;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatModeStore;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.speech.Speech;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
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
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The mode of a new chat on a real server with two devices, and what a revocation does to it. */
class NewChatModeServerTest {

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Handler collect = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(new SimpleFormatter().formatMessage(record));
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };
    // Held in a field: java.util.logging keeps loggers only weakly.
    private final Logger serverLog = Logger.getLogger(CrawdadServer.class.getName());
    private DataDirectory data;
    private DeviceRegistry devices;
    private CrawdadServer server;
    private String laptopKey;
    private String phoneKey;

    @BeforeEach
    void start() throws Exception {
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        devices = DeviceRegistry.open(data, Clock.systemUTC());
        laptopKey = devices.add("laptop", Listener.LOOPBACK).key();
        phoneKey = devices.add("phone", Listener.LOOPBACK).key();
        FakeAgentAdapter adapter = new FakeAgentAdapter();
        Path work = Path.of("/no/work");
        NewChatMode newChats = new NewChatMode(
                new ModePolicy(adapter.modes(), work, data.data(), Path.of("/no/home")), NewChatModeStore.in(data),
                "fake", work, InstantSource.system());
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", adapter, Optional.empty(),
                devices, connections, new PairingCodes(), CrawdadServer.Heartbeat.DEFAULT, Optional.empty(),
                newChats, CrawdadServer.trustedFolder(), CrawdadServer.ChatStores.in(data), Speech.in(data.data()),
                Changes.none());
        webSocketClient.start();
        serverLog.addHandler(collect);
    }

    @AfterEach
    void stop() throws Exception {
        serverLog.removeHandler(collect);
        webSocketClient.stop();
        server.stop();
    }

    @Test
    @Tag("SES-34")
    @Tag("SES-27")
    void everyConnectionIsToldAndTheNextChatStartsInIt() throws Exception {
        Inbox laptop = connect(laptopKey);
        Inbox phone = connect(phoneKey);
        assertThat(laptop.next(ServiceReady.class).newChatMode()).isEqualTo("ask");
        phone.next(ServiceReady.class);

        laptop.send(new SettingsNewChatModeSet("sandbox"));

        assertThat(laptop.next(SettingsChanged.class).newChatMode()).isEqualTo("sandbox");
        assertThat(logged).contains("The mode of new chats changed from ask to sandbox on laptop");
        assertThat(phone.next(SettingsChanged.class).newChatMode()).isEqualTo("sandbox");
        assertThat(connect(phoneKey).next(ServiceReady.class).newChatMode()).isEqualTo("sandbox");

        // The same again changes nothing, and a mode that is not there is refused without naming the chat.
        laptop.send(new SettingsNewChatModeSet("sandbox"));
        laptop.send(new SettingsNewChatModeSet("nothing"));
        assertThat(laptop.next(ProtocolMessage.class))
                .isEqualTo(new ProtocolMessage.Error(null, ErrorCode.MODE_UNAVAILABLE,
                        "The mode is not available: nothing"));
    }

    @Test
    @Tag("SES-34")
    void aModeThatCannotBeSavedIsRefusedAndTheOldOneStays() throws Exception {
        Inbox laptop = connect(laptopKey);
        laptop.next(ServiceReady.class);
        Path moved = temp.resolve("moved");
        Files.move(data.data(), moved);

        laptop.send(new SettingsNewChatModeSet("sandbox"));

        assertThat(laptop.next(ProtocolMessage.class))
                .isEqualTo(new ProtocolMessage.Error(null, ErrorCode.NEW_CHAT_MODE_NOT_SAVED,
                        "The mode of new chats could not be saved"));
        Files.move(moved, data.data());
        assertThat(connect(laptopKey).next(ServiceReady.class).newChatMode()).isEqualTo("ask");
    }

    @Test
    @Tag("SES-35")
    @Tag("DEV-6")
    void revokingADeviceResetsTheSettingAndEveryChatInAFreeMode() throws Exception {
        Inbox laptop = connect(laptopKey);
        Inbox phone = connect(phoneKey);
        phone.next(ServiceReady.class);
        phone.send(new SettingsNewChatModeSet("sandbox"));
        laptop.next(SettingsChanged.class);
        Inbox free = connect(laptopKey);
        free.send(new UserMessage(null, "draft", "hello", "sandbox"));
        String session = free.next(SessionOpened.class).sessionId();
        free.next(AgentMessageEnd.class);
        while (!free.next(SessionChanged.class).summary().state().equals("idle")) {
            // Until the answer is over.
        }

        devices.revoke("phone", connections);

        assertThat(logged).contains("Free modes were reset after a device was revoked: 1 chats, 1 settings");
        assertThat(laptop.next(SettingsChanged.class).newChatMode()).isEqualTo("ask");
        // The reset is told last: whoever knows of it has seen the chats in the safe mode.
        assertThat(free.next(SessionChanged.class).summary().modeId()).isEqualTo("ask");
        assertThat(free.next(SettingsChanged.class).newChatMode()).isEqualTo("ask");
        assertThat(phone.closed.get(5, TimeUnit.SECONDS)).isEqualTo("4001 unpaired");
        assertThat(connect(laptopKey).next(ServiceReady.class).newChatMode()).isEqualTo("ask");

        // With nothing left to reset, another revocation says nothing about it.
        logged.clear();
        devices.add("tablet", Listener.LOOPBACK);
        devices.revoke("tablet", connections);
        assertThat(logged).noneMatch(line -> line.startsWith("Free modes"));
        assertThat(laptop.next(SettingsChanged.class).newChatMode()).isEqualTo("ask");

        // The owner may choose a free mode again.
        free.send(new SessionModeSet(session, "sandbox"));
        assertThat(free.next(SessionChanged.class).summary().modeId()).isEqualTo("sandbox");
        laptop.send(new SettingsNewChatModeSet("sandbox"));
        assertThat(laptop.next(SettingsChanged.class).newChatMode()).isEqualTo("sandbox");
    }

    @Test
    @Tag("SES-50")
    void everyRevocationTellsEveryConnectionOfAnotherResetAlsoWhenNoModeWasFree() throws Exception {
        Inbox laptop = connect(laptopKey);
        Inbox another = connect(laptopKey);
        String first = laptop.next(ServiceReady.class).modeResetId();
        assertThat(another.next(ServiceReady.class).modeResetId()).isEqualTo(first);

        // A change of the setting is no reset.
        laptop.send(new SettingsNewChatModeSet("sandbox"));
        assertThat(laptop.next(SettingsChanged.class)).isEqualTo(new SettingsChanged("sandbox", first));
        laptop.send(new SettingsNewChatModeSet("ask"));
        assertThat(laptop.next(SettingsChanged.class)).isEqualTo(new SettingsChanged("ask", first));

        devices.revoke("phone", connections);

        SettingsChanged told = laptop.next(SettingsChanged.class);
        assertThat(told.newChatMode()).isEqualTo("ask");
        assertThat(told.modeResetId()).isNotEqualTo(first);
        another.next(SettingsChanged.class);
        another.next(SettingsChanged.class);
        assertThat(another.next(SettingsChanged.class)).isEqualTo(told);
        assertThat(connect(laptopKey).next(ServiceReady.class).modeResetId()).isEqualTo(told.modeResetId());
    }

    @Test
    @Tag("SES-35")
    @Tag("DEV-6")
    void aDeviceRevokedWhileItsMessageWasOnTheWayCannotSetTheMode() throws Exception {
        Inbox phone = connect(phoneKey);
        phone.next(ServiceReady.class);
        synchronized (devices) {
            // The message reaches the service and waits for the registry, which the revocation holds.
            phone.send(new SettingsNewChatModeSet("sandbox"));
            Thread.sleep(300);
            devices.revoke("phone", connections);
        }
        assertThat(phone.closed.get(5, TimeUnit.SECONDS)).isEqualTo("4001 unpaired");

        assertThat(connect(laptopKey).next(ServiceReady.class).newChatMode()).isEqualTo("ask");
        assertThat(logged).noneMatch(line -> line.startsWith("The mode of new chats"));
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

        @Override
        public void onWebSocketText(String text) {
            frames.add(text);
        }

        @Override
        public void onWebSocketClose(int statusCode, String reason, Callback callback) {
            closed.complete(statusCode + " " + reason);
            callback.succeed();
        }

        void send(ProtocolMessage message) {
            session.sendText(ProtocolCodec.write(message), Callback.NOOP);
        }

        /** The next message of the type; those before it and the changes of the folder are skipped. */
        <T extends ProtocolMessage> T next(Class<T> type) throws InterruptedException {
            while (true) {
                String frame = frames.poll(5, TimeUnit.SECONDS);
                assertThat(frame).as("waiting for " + type.getSimpleName()).isNotNull();
                ProtocolMessage message = ProtocolCodec.read(frame);
                if (type.isInstance(message) && !(message instanceof ProtocolMessage.ChangesChanged)) {
                    return type.cast(message);
                }
            }
        }
    }
}
