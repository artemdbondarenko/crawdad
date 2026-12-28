package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.RevokeTest.Inbox;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles;
import io.github.artemdbondarenko.crawdad.service.speech.Speech;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The requests with pictures on the whole server. */
@Timeout(60)
class PicturesServerTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final byte[] PICTURE = PictureFiles.png(40, 30);

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final HttpClient http = HttpClient.newHttpClient();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private DataDirectory data;
    private DeviceRegistry devices;
    private DeviceRegistry.NewDevice laptop;
    private CrawdadServer.ChatStores stores;
    private CrawdadServer server;

    @BeforeEach
    void start() throws Exception {
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        devices = DeviceRegistry.open(data, Clock.systemUTC());
        laptop = devices.add("laptop", Listener.LOOPBACK);
        FakeAgentAdapter adapter = new FakeAgentAdapter();
        stores = CrawdadServer.ChatStores.in(data);
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", adapter, Optional.empty(), devices,
                connections, new PairingCodes(), CrawdadServer.Heartbeat.DEFAULT, Optional.empty(),
                Endpoints.safeModes(adapter), CrawdadServer.trustedFolder(), stores, Speech.in(data.data()));
        webSocketClient.start();
    }

    @AfterEach
    void stop() throws Exception {
        webSocketClient.stop();
        http.close();
        server.stop();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://" + server.address().getAuthority() + path))
                .header("Cookie", "crawdad_device_" + server.address().getPort() + "=" + laptop.key());
    }

    private HttpResponse<byte[]> put() throws Exception {
        return http.send(request("/pictures/" + ID).header("Origin", "http://" + server.address().getAuthority())
                .PUT(BodyPublishers.ofByteArray(PICTURE)).build(), BodyHandlers.ofByteArray());
    }

    /** Creates a chat with the picture alone and returns its id. */
    private String newChatWithThePicture() throws Exception {
        String authority = server.address().getAuthority();
        ClientUpgradeRequest upgrade = new ClientUpgradeRequest(URI.create("ws://" + authority + "/ws"));
        upgrade.setHeader("Origin", "http://" + authority);
        upgrade.setCookies(List.of(new HttpCookie("crawdad_device_" + server.address().getPort(), laptop.key())));
        Inbox chat = new Inbox();
        chat.session = webSocketClient.connect(chat, upgrade).get(5, TimeUnit.SECONDS);
        chat.send(new UserMessage(null, "draft", "", "ask", List.of(ID)));
        assertThat(chat.answerText()).isEqualTo("You said: \nPictures: image/png " + PICTURE.length + " bytes");
        return stores.registry().snapshot().getFirst().sessionId();
    }

    @Test
    @Tag("HTTP-1")
    @Tag("HTTP-3")
    @Tag("PIC-9")
    @Tag("PIC-15")
    @Tag("PIC-13")
    @Tag("PIC-19")
    @Tag("FAKE-13")
    void aPictureOfAChatIsServedWithTheHeadersOfThePage() throws Exception {
        HttpResponse<byte[]> sent = put();
        String chat = newChatWithThePicture();

        HttpResponse<byte[]> shown = http.send(request("/pictures/" + chat + "/" + ID).build(),
                BodyHandlers.ofByteArray());
        HttpResponse<byte[]> missing = http.send(request("/pictures/" + chat + "/" + ID.replace('0', '1')).build(),
                BodyHandlers.ofByteArray());

        assertThat(List.of(sent.statusCode(), shown.statusCode(), missing.statusCode()))
                .containsExactly(204, 200, 404);
        assertThat(shown.body()).isEqualTo(PICTURE);
        for (HttpResponse<byte[]> answer : List.of(sent, shown, missing)) {
            assertThat(answer.headers().firstValue("Content-Security-Policy")).isPresent();
            assertThat(answer.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
            assertThat(answer.headers().allValues("Cache-Control")).containsExactly("no-store");
        }
    }

    @Test
    @Tag("PIC-14")
    void revokingADeviceDeletesWhatItSentWithoutAMessage() throws Exception {
        put();
        Path fresh = data.data().resolve("pictures").resolve("new");
        assertThat(fresh.resolve(ID)).exists();

        devices.revoke("laptop", connections);

        assertThat(fresh).isEmptyDirectory();
    }

    @Test
    @Tag("PIC-14")
    @Tag("PIC-16")
    void aStartKeepsThePicturesOfItsChatsOnly() throws Exception {
        put();
        String chat = newChatWithThePicture();
        put();
        server.stop();

        CrawdadServer.ChatStores.in(data);

        Path pictures = data.data().resolve("pictures");
        assertThat(pictures.resolve(chat).resolve(ID)).hasBinaryContent(PICTURE);
        assertThat(pictures.resolve("new")).isEmptyDirectory();
    }
}
