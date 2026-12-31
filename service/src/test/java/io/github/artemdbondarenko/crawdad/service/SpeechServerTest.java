package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.RevokeTest.Inbox;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.changes.Changes;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.speech.StandInSpeech;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Voice input on the whole server, with a stand-in for the recognizer that is a real child process. */
@Timeout(90)
class SpeechServerTest {

    private static final String ID = "0123456789abcdef";

    @TempDir
    Path temp;

    private final WebSocketClient webSocketClient = new WebSocketClient();
    private final HttpClient http = HttpClient.newHttpClient();
    private final ConnectionRegistry connections = new ConnectionRegistry();
    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Handler collect = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };
    // The whole service; held in a field, since java.util.logging keeps loggers only weakly.
    private final Logger log = Logger.getLogger("io.github.artemdbondarenko.crawdad");

    private DeviceRegistry devices;
    private CrawdadServer server;
    private String laptop;
    private String phone;

    @BeforeEach
    void start() throws Exception {
        log.addHandler(collect);
        DataDirectory data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        devices = DeviceRegistry.open(data, Clock.systemUTC());
        laptop = devices.add("laptop", Listener.LOOPBACK).key();
        phone = devices.add("phone", Listener.LOOPBACK).key();
        FakeAgentAdapter adapter = new FakeAgentAdapter();
        NewChatMode newChats = Endpoints.safeModes(adapter);
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/", adapter, Optional.empty(), devices,
                connections, new PairingCodes(), CrawdadServer.Heartbeat.DEFAULT, Optional.empty(), newChats,
                CrawdadServer.trustedFolder(), CrawdadServer.ChatStores.in(data), StandInSpeech.in(data.data()),
                Changes.none());
        webSocketClient.start();
    }

    @AfterEach
    void stop() throws Exception {
        log.removeHandler(collect);
        webSocketClient.stop();
        http.close();
        server.stop();
    }

    private String cookie(String key) {
        return "crawdad_device_" + server.address().getPort() + "=" + key;
    }

    /** Sends a recording; what its "sound" says is what {@code StandInRecognizer} does with it. */
    private CompletableFuture<HttpResponse<String>> dictate(String key, String sound) {
        String even = sound.length() % 2 == 0 ? sound : sound + " ";
        String authority = server.address().getAuthority();
        return http.sendAsync(HttpRequest.newBuilder(URI.create("http://" + authority + "/speech/" + ID))
                .header("Origin", "http://" + authority).header("Cookie", cookie(key))
                .header("Content-Type", "application/octet-stream")
                .PUT(BodyPublishers.ofString(even, StandardCharsets.UTF_8)).build(), BodyHandlers.ofString());
    }

    private static HttpResponse<String> answer(CompletableFuture<HttpResponse<String>> sent) throws Exception {
        return sent.get(30, TimeUnit.SECONDS);
    }

    private String wholeLog() {
        SimpleFormatter formatter = new SimpleFormatter();
        return String.join("\n", records.stream().map(formatter::format).toList());
    }

    @Test
    @Tag("SPEECH-13")
    @Tag("SPEECH-9")
    @Tag("LOG-9")
    void aCrashOfTheRecognizerLeavesTheChatsAloneAndTheNextRecordingWorks() throws Exception {
        String authority = server.address().getAuthority();
        ClientUpgradeRequest upgrade = new ClientUpgradeRequest(URI.create("ws://" + authority + "/ws"));
        upgrade.setHeader("Origin", "http://" + authority);
        upgrade.setCookies(List.of(new HttpCookie("crawdad_device_" + server.address().getPort(), laptop)));
        Inbox chat = new Inbox();
        chat.session = webSocketClient.connect(chat, upgrade).get(5, TimeUnit.SECONDS);

        HttpResponse<String> failed = answer(dictate(laptop, "crash"));
        chat.send(UserMessage.ofDraft("draft", "still here", "ask"));
        HttpResponse<String> next = answer(dictate(laptop, "after the crash"));

        assertThat(failed.statusCode()).isEqualTo(500);
        assertThat(failed.body()).isEqualTo("{\"error\":\"failed\"}");
        assertThat(chat.answerText()).isEqualTo("You said: still here");
        assertThat(next.statusCode()).isEqualTo(200);
        assertThat(next.body()).isEqualTo("{\"text\":\"16 bytes\"}");
        assertThat(wholeLog()).contains("Recording not recognized: laptop, 0.0 s of sound: the recognizer ended")
                .contains("Recording recognized: laptop").doesNotContain(ID).doesNotContain("16 bytes");
    }

    @Test
    @Tag("SPEECH-6")
    @Tag("SPEECH-8")
    @Tag("SPEECH-12")
    void eachDeviceGetsItsOwnTextAndARevokedOneGetsNone() throws Exception {
        CompletableFuture<HttpResponse<String>> first = dictate(laptop, "of the laptop");
        CompletableFuture<HttpResponse<String>> second = dictate(phone, "the longer one of the phone");
        assertThat(answer(first).body()).isEqualTo("{\"text\":\"14 bytes\"}");
        assertThat(answer(second).body()).isEqualTo("{\"text\":\"28 bytes\"}");

        // S-VOICE-5: the phone is revoked while its recording is recognized, and the laptop waits behind it.
        CompletableFuture<HttpResponse<String>> revoked = dictate(phone, "until-cancelled");
        Thread.sleep(300);
        CompletableFuture<HttpResponse<String>> waiting = dictate(laptop, "of the laptop");
        devices.revoke("phone", connections);

        assertThat(answer(revoked).statusCode()).isEqualTo(401);
        assertThat(answer(revoked).body()).isEqualTo("{\"error\":\"not_paired\"}");
        assertThat(answer(waiting).body()).isEqualTo("{\"text\":\"14 bytes\"}");
    }

    @Test
    @Tag("HTTP-3")
    @Tag("SPEECH-1")
    void theAnswersCarryTheHeadersOfThePage() throws Exception {
        for (String key : List.of(laptop, "forged")) {
            HttpResponse<String> answer = answer(dictate(key, "words"));

            assertThat(answer.headers().firstValue("Content-Security-Policy")).isPresent();
            assertThat(answer.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
            assertThat(answer.headers().allValues("Cache-Control")).containsExactly("no-store");
        }
    }

    @Test
    @Tag("SPEECH-11")
    void theRecognizerEndsWithTheService() throws Exception {
        String text = answer(dictate(laptop, "pid")).body();
        ProcessHandle process = ProcessHandle.of(Long.parseLong(text.replaceAll("[^0-9]", ""))).orElseThrow();

        server.stop();

        process.onExit().get(10, TimeUnit.SECONDS);
        assertThat(process.isAlive()).isFalse();
    }
}
