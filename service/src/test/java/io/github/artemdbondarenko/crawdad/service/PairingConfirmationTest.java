package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingClosed;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingNotice;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingRequest;
import io.github.artemdbondarenko.crawdad.service.RevokeTest.Inbox;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpCookie;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Confirming a new device on a real server: the clients of active devices are asked, the first answer decides, and
 * every client asked learns how the wait ended.
 */
class PairingConfirmationTest {

    private static final String CHECK = "KXRT";

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private final PairingCodes codes = new PairingCodes();

    private DeviceRegistry devices;
    private CrawdadServer server;
    private String laptopKey;
    private String phoneKey;

    @BeforeEach
    void start() throws Exception {
        devices = DeviceRegistry.open(new DataDirectory(temp.resolve("data"), temp.resolve("run")), Clock.systemUTC());
        laptopKey = devices.add("laptop", Listener.LOOPBACK).key();
        phoneKey = devices.add("phone", Listener.LOOPBACK).key();
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", new FakeAgentAdapter(),
                Optional.empty(), devices, connections, codes);
        webSocketClient.start();
    }

    @AfterEach
    void stop() throws Exception {
        webSocketClient.stop();
        server.stop();
    }

    @Test
    @Tag("MSG-22")
    @Tag("MSG-23")
    @Tag("MSG-24")
    @Tag("MSG-25")
    @Tag("PAIR-20")
    void everyClientIsAskedTheFirstAnswerDecidesAndEveryOneLearnsTheEnd() throws Exception {
        Inbox laptop = connect(laptopKey);
        Inbox phone = connect(phoneKey);
        // HTTP lets a header carry a tab, a control character all the same.
        String userAgent = "<b>Evil</b>\tMozilla " + "x".repeat(300);
        CompletableFuture<String> pairing = pairLater(codes.issue("tab\u0007let").code(), userAgent);

        PairingRequest asked = (PairingRequest) laptop.next();
        assertThat(phone.next()).isEqualTo(asked);
        assertThat(asked.name()).isEqualTo(LogText.safe("tab\u0007let"));
        assertThat(asked.name()).doesNotContain("\u0007");
        // Cut to 200 characters and escaped, as the terminal shows it.
        assertThat(asked.userAgent()).isEqualTo(LogText.safe(userAgent)).doesNotContain("x".repeat(250))
                .doesNotContain("\t");
        assertThat(asked.address()).isEqualTo("127.0.0.1");
        assertThat(asked.check()).isEqualTo(CHECK);
        assertThat(asked.expiresIn()).isBetween(1, 300);
        assertThat(asked.requestId()).hasSizeGreaterThanOrEqualTo(22);

        laptop.send(new PairingAnswer(asked.requestId(), true));

        assertThat(pairing.get(5, TimeUnit.SECONDS)).startsWith("HTTP/1.1 204");
        PairingClosed closed = new PairingClosed(asked.requestId(), "confirmed", "laptop");
        assertThat(laptop.next()).isEqualTo(closed);
        assertThat(phone.next()).isEqualTo(closed);
        PairingNotice notice = (PairingNotice) laptop.next();
        assertThat(notice.name()).isEqualTo(LogText.safe("tab\u0007let"));
        assertThat(notice.address()).isEqualTo("127.0.0.1");
        assertThat(Instant.parse(notice.at())).isBeforeOrEqualTo(Instant.now());
        assertThat(phone.next()).isEqualTo(notice);

        // The answer that came too late changes nothing.
        phone.send(new PairingAnswer(asked.requestId(), false));
        assertThat(phone.next()).isEqualTo(
                new ProtocolMessage.Error(null, ErrorCode.PAIRING_REQUEST_CLOSED,
                        "The request to confirm a new device is closed"));
        assertThat(devices.devices(false)).hasSize(3);
    }

    @Test
    @Tag("MSG-22")
    @Tag("MSG-23")
    @Tag("MSG-25")
    void aClientThatConnectsAfterTheWaitOpensIsNotAskedAndCannotAnswer() throws Exception {
        Inbox laptop = connect(laptopKey);
        CompletableFuture<String> pairing = pairLater(codes.issue("tablet").code(), null);
        PairingRequest asked = (PairingRequest) laptop.next();
        assertThat(asked.userAgent()).isNull();

        Inbox late = connect(phoneKey);
        late.send(new PairingAnswer(asked.requestId(), true));
        assertThat(late.next()).isEqualTo(
                new ProtocolMessage.Error(null, ErrorCode.PAIRING_REQUEST_CLOSED,
                        "The request to confirm a new device is closed"));
        assertThat(pairing).isNotDone();

        laptop.send(new PairingAnswer(asked.requestId(), false));
        assertThat(pairing.get(5, TimeUnit.SECONDS)).startsWith("HTTP/1.1 403");
        assertThat(laptop.next()).isEqualTo(new PairingClosed(asked.requestId(), "declined", "laptop"));
        // A declined device is no news for anyone.
        late.send(new ProtocolMessage.FolderTrustGet(null));
        assertThat(late.next()).isInstanceOf(ProtocolMessage.FolderTrustPage.class);
    }

    @Test
    @Tag("MSG-24")
    @Tag("PAIR-18")
    void revokingTheLastActiveDeviceEndsTheWaitWithNoConfirmer() throws Exception {
        devices.revoke("phone", connections);
        Inbox laptop = connect(laptopKey);
        CompletableFuture<String> pairing = pairLater(codes.issue("tablet").code(), null);
        laptop.next();

        devices.revoke("laptop", connections);

        assertThat(pairing.get(5, TimeUnit.SECONDS)).startsWith("HTTP/1.1 403")
                .endsWith("{\"error\":\"not_confirmed\"}");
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

    /** {@code POST /pair} from the loopback page; completes with the whole answer once the service gives it. */
    private CompletableFuture<String> pairLater(String code, String userAgent) {
        return CompletableFuture.supplyAsync(() -> {
            String authority = server.address().getAuthority();
            String body = "{\"code\":\"" + code + "\",\"check\":\"" + CHECK + "\"}";
            String request = "POST /pair HTTP/1.1\r\nHost: " + authority + "\r\nOrigin: http://" + authority + "\r\n"
                    + (userAgent == null ? "" : "User-Agent: " + userAgent + "\r\n")
                    + "Content-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body;
            try (Socket socket = new Socket("127.0.0.1", server.address().getPort())) {
                socket.setSoTimeout(20_000);
                socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
                return readAll(socket.getInputStream());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream received = new ByteArrayOutputStream();
        in.transferTo(received);
        return received.toString(StandardCharsets.UTF_8);
    }
}
