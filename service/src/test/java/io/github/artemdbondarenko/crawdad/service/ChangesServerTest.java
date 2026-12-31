package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangedLine;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFile;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFilePage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesList;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesWatch;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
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
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrust;
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrustStore;
import java.net.HttpCookie;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The changes in the working folder on a real server, with a repository and two devices. */
class ChangesServerTest {

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private Path folder;
    private DataDirectory data;
    private DeviceRegistry devices;
    private CrawdadServer server;
    private String laptopKey;
    private String phoneKey;

    @BeforeEach
    void start() throws Exception {
        folder = Files.createDirectory(temp.toRealPath().resolve("project"));
        Files.writeString(folder.resolve("a.txt"), "one\n");
        git("init", "-q", "-b", "main");
        commit();
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        devices = DeviceRegistry.open(data, Clock.systemUTC());
        laptopKey = devices.add("laptop", Listener.LOOPBACK).key();
        phoneKey = devices.add("phone", Listener.LOOPBACK).key();
        // An earlier run was killed.
        Files.createDirectories(kept().resolve("git"));
        Files.writeString(kept().resolve("git/left"), "secret");
        webSocketClient.start();
        FakeAgentAdapter agent = new FakeAgentAdapter(folder);
        NewChatMode newChats = new NewChatMode(new ModePolicy(agent.modes(), folder, data.data(), Path.of("/no/home")),
                NewChatModeStore.in(data), "fake", folder, InstantSource.system());
        FolderTrust trust = new FolderTrust("fake", agent, folder,
                FolderTrustStore.in(data, devices.lastRevocation()), Clock.systemUTC());
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", agent, Optional.empty(), devices,
                connections, new PairingCodes(), CrawdadServer.Heartbeat.DEFAULT, Optional.empty(), newChats, trust,
                CrawdadServer.ChatStores.in(data), Speech.in(data.data()), Changes.in(folder, data.data()));
    }

    @AfterEach
    void stop() throws Exception {
        webSocketClient.stop();
        server.stop();
    }

    /** Where the counts keep their files. */
    private Path kept() {
        return data.data().resolve("changes");
    }

    private void git(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(
                List.of("git", "-c", "user.name=a", "-c", "user.email=a@example.com"));
        command.addAll(List.of(arguments));
        assertThat(new ProcessBuilder(command).directory(folder.toFile()).start().waitFor()).isZero();
    }

    private void commit() throws Exception {
        git("add", "-A");
        git("commit", "-q", "-m", "c");
    }

    private void awaitNothingKept() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (Files.exists(kept())) {
            assertThat(System.nanoTime()).as("deleted within 5 s").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    @Test
    @Tag("CHG-4")
    @Tag("CHG-11")
    @Tag("CHG-12")
    @Tag("CHG-13")
    @Tag("CHG-15")
    void theClientsHearOfTheChangesWhileTheFolderIsTrusted() throws Exception {
        awaitNothingKept();
        Inbox laptop = connect(laptopKey);
        assertThat(laptop.any()).isInstanceOf(ServiceReady.class);
        assertThat(laptop.any()).isInstanceOfSatisfying(ChangesChanged.class,
                changed -> assertThat(changed.state()).isEqualTo("untrusted"));
        laptop.send(new ChangesList("r", null));
        assertThat(laptop.next(ProtocolMessage.Error.class).code()).isEqualTo(ErrorCode.FOLDER_UNTRUSTED);

        trust(laptop);
        assertThat(laptop.next(ChangesChanged.class).state()).isEqualTo("counting");
        assertThat(laptop.next(ChangesChanged.class)).returns("ready", ChangesChanged::state)
                .returns(0, ChangesChanged::files);

        // What an answer of the agent has changed.
        Files.writeString(folder.resolve("a.txt"), "one\ntwo\n");
        laptop.send(UserMessage.ofDraft("draft", "hello", "ask"));
        ChangesChanged changed = laptop.next(ChangesChanged.class);
        assertThat(changed.files()).isEqualTo(1);
        laptop.send(new ChangesList(changed.revision(), null));
        assertThat(laptop.next(ChangesPage.class).entries()).first().isEqualTo(
                new ChangesEntry.File("a.txt", null, "0", "changed", null, null, "text", 8L, null, null));
        laptop.send(new ChangesFile(changed.revision(), "0", null));
        assertThat(laptop.next(ChangesFilePage.class).lines()).containsExactly(
                new ChangedLine("same", "one", null), new ChangedLine("added", "two", null));

        // The owner commits, while a client shows the changes.
        Inbox phone = connect(phoneKey);
        assertThat(phone.next(ChangesChanged.class)).isEqualTo(changed);
        phone.send(new ChangesWatch(true));
        commit();
        assertThat(laptop.next(ChangesChanged.class).files()).isZero();
        assertThat(phone.next(ChangesChanged.class).files()).isZero();

        devices.revoke("phone", connections);
        assertThat(phone.closed.get(5, TimeUnit.SECONDS)).isEqualTo("4001 unpaired");
        assertThat(laptop.next(ChangesChanged.class).state()).isEqualTo("untrusted");
        awaitNothingKept();

        trust(laptop);
        assertThat(laptop.next(ChangesChanged.class).state()).isEqualTo("counting");
        assertThat(laptop.next(ChangesChanged.class).state()).isEqualTo("ready");
        assertThat(kept()).isNotEmptyDirectory();
        server.stop();
        assertThat(kept()).doesNotExist();
    }

    private static void trust(Inbox inbox) throws InterruptedException {
        inbox.send(new FolderTrustGet(null));
        FolderTrustPage page = inbox.next(FolderTrustPage.class);
        inbox.send(new FolderTrustGive(page.adapter(), page.folder(), page.fingerprint()));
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

    /** Collects what the service sends. Public because Jetty calls it. */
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

        ProtocolMessage any() throws InterruptedException {
            return next(ProtocolMessage.class);
        }

        /** The next message of the type; those before it are skipped. */
        <T extends ProtocolMessage> T next(Class<T> type) throws InterruptedException {
            while (true) {
                String frame = frames.poll(10, TimeUnit.SECONDS);
                assertThat(frame).as("waiting for " + type.getSimpleName()).isNotNull();
                ProtocolMessage message = ProtocolCodec.read(frame);
                if (type.isInstance(message)) {
                    return type.cast(message);
                }
            }
        }
    }
}
