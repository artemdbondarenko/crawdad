package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.OriginGuard;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.pairing.Site;
import io.github.artemdbondarenko.crawdad.service.speech.FakeRecognizer.Call;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException.Kind;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.Callback;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The handler on a server of its own with two plain HTTP connectors, one of which stands for the network address, and
 * a recognizer whose answers the test gives.
 */
@Timeout(60)
class SpeechHandlerTest {

    private static final String ID = "0123456789abcdef";
    private static final String SECRET = "the words of the owner";

    @TempDir
    Path temp;

    private final FakeRecognizer recognizer = new FakeRecognizer();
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
    // Held in a field: java.util.logging keeps loggers only weakly.
    private final Logger log = Logger.getLogger(SpeechHandler.class.getName());

    private volatile boolean installed = true;
    private DeviceRegistry devices;
    private SpeechHandler handler;
    private Server server;
    private ServerConnector loopback;
    private ServerConnector network;
    private String laptop;
    private String phone;

    @BeforeEach
    void start() throws Exception {
        log.addHandler(collect);
        devices = DeviceRegistry.open(new DataDirectory(temp.resolve("data"), temp.resolve("run")), Clock.systemUTC());
        laptop = devices.add("laptop", Listener.LOOPBACK).key();
        phone = devices.add("phone", Listener.NETWORK).key();
        server = new Server();
        loopback = connector();
        network = connector();
        handler = new SpeechHandler(new org.eclipse.jetty.server.Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) {
                response.setStatus(299);
                callback.succeeded();
                return true;
            }
        }, new Speech(() -> installed, recognizer), devices, this::siteFor);
        devices.whenRevoked(at -> handler.dropRevoked());
        server.setHandler(handler);
        server.start();
    }

    @AfterEach
    void stop() throws Exception {
        log.removeHandler(collect);
        handler.close();
        server.stop();
    }

    private ServerConnector connector() {
        ServerConnector connector = new ServerConnector(server);
        connector.setHost("127.0.0.1");
        connector.setIdleTimeout(400);
        server.addConnector(connector);
        return connector;
    }

    private Site siteFor(Connector connector) {
        int port = ((ServerConnector) connector).getLocalPort();
        return connector == network
                ? new Site(new OriginGuard("https", "127.0.0.1", port), Listener.NETWORK, true, port)
                : new Site(new OriginGuard("http", "127.0.0.1", port), Listener.LOOPBACK, false, port);
    }

    /** A request that is sent; {@link #answer} waits for its answer. */
    private final class Sent implements AutoCloseable {

        private final Socket socket;

        Sent(ServerConnector connector, String head, byte[] body) throws IOException {
            socket = new Socket("127.0.0.1", connector.getLocalPort());
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().write(body);
            socket.getOutputStream().flush();
        }

        Answer answer() throws IOException {
            try (socket) {
                return Answer.parse(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private record Answer(int status, String head, String body) {

        static Answer parse(String raw) {
            int end = raw.indexOf("\r\n\r\n");
            assertThat(end).as("a complete answer: " + raw).isPositive();
            return new Answer(Integer.parseInt(raw.split(" ")[1]), raw.substring(0, end).toLowerCase(Locale.ROOT),
                    raw.substring(end + 4));
        }
    }

    /** The head of a request from the page of {@code connector} with {@code key}, up to {@code more}. */
    private String head(ServerConnector connector, String key, String method, String path, String... more) {
        Site site = siteFor(connector);
        String authority = "127.0.0.1:" + connector.getLocalPort();
        return method + " " + path + " HTTP/1.1\r\nHost: " + authority + "\r\nOrigin: "
                + (connector == network ? "https://" : "http://") + authority + "\r\nCookie: " + site.cookieName() + "="
                + key + "\r\nConnection: close\r\n" + String.join("", List.of(more).stream()
                .map(line -> line + "\r\n").toList()) + "\r\n";
    }

    private Sent put(ServerConnector connector, String key, String id, byte[] sound) throws IOException {
        return new Sent(connector, head(connector, key, "PUT", "/speech/" + id,
                "Content-Type: application/octet-stream", "Content-Length: " + sound.length), sound);
    }

    private Answer request(String method, String path, String... more) throws IOException {
        return new Sent(loopback, head(loopback, laptop, method, path, more), new byte[0]).answer();
    }

    private List<String> messages(Level level) {
        SimpleFormatter formatter = new SimpleFormatter();
        return records.stream().filter(record -> record.getLevel() == level).map(formatter::formatMessage).toList();
    }

    private String wholeLog() {
        SimpleFormatter formatter = new SimpleFormatter();
        return String.join("\n", records.stream().map(formatter::format).toList());
    }

    private static void assertError(Answer answer, int status, String error) {
        assertThat(answer.status()).isEqualTo(status);
        assertThat(answer.body()).isEqualTo("{\"error\":\"" + error + "\"}");
        assertThat(answer.head()).contains("cache-control: no-store");
    }

    @Test
    @Tag("SPEECH-1")
    @Tag("SPEECH-2")
    void askingIsAnsweredAtOnceAndPreparesTheRecognizer() throws Exception {
        Answer answer = request("POST", "/speech");

        assertThat(answer.status()).isEqualTo(204);
        assertThat(answer.head()).contains("cache-control: no-store");
        assertThat(recognizer.prepared).hasValue(1);
    }

    @Test
    @Tag("SPEECH-1")
    @Tag("SPEECH-3")
    @Tag("SPEECH-9")
    @Tag("LOG-9")
    void aRecordingIsAnsweredWithItsTextOnBothAddresses() throws Exception {
        for (ServerConnector connector : List.of(loopback, network)) {
            byte[] sound = new byte[3 * 32_000];
            sound[7] = 42;
            Sent sent = put(connector, connector == network ? phone : laptop, ID, sound);
            Call call = recognizer.next();
            assertThat(call.sound()).isEqualTo(sound);
            call.text().complete(SECRET + " \u043f\u0440\u0438\u0432\u0435\u0442");

            Answer answer = sent.answer();

            assertThat(answer.status()).isEqualTo(200);
            assertThat(answer.head()).contains("cache-control: no-store").contains("content-type: application/json");
            assertThat(answer.body()).isEqualTo("{\"text\":\"" + SECRET + " \u043f\u0440\u0438\u0432\u0435\u0442\"}");
        }
        assertThat(messages(Level.INFO)).hasSize(2);
        assertThat(messages(Level.INFO).getFirst())
                .matches("Recording recognized: laptop, 3\\.0 s of sound in [0-9]+ ms");
        assertThat(wholeLog()).doesNotContain(SECRET).doesNotContain(ID);
    }

    @Test
    @Tag("SPEECH-5")
    void noSpeechIsAnEmptyText() throws Exception {
        Sent sent = put(loopback, laptop, ID, new byte[2]);
        recognizer.next().text().complete("");

        assertThat(sent.answer().body()).isEqualTo("{\"text\":\"\"}");
    }

    @Test
    @Tag("SPEECH-10")
    void aRecordingInWorkOutlivesTheIdleTimeoutOfItsConnection() throws Exception {
        for (ServerConnector connector : List.of(loopback, network)) {
            Sent sent = put(connector, connector == network ? phone : laptop, ID, new byte[2]);
            Call call = recognizer.next();
            // Several times the idle timeout of the connectors.
            Thread.sleep(1500);
            call.text().complete("late");

            assertThat(sent.answer().body()).isEqualTo("{\"text\":\"late\"}");
        }
    }

    @Test
    @Tag("SPEECH-10")
    @Tag("SPEECH-6")
    void aSenderThatStopsInTheMiddleIsCutOffAndItsPlaceIsFree() throws Exception {
        Sent stalled = new Sent(loopback, head(loopback, laptop, "PUT", "/speech/" + ID,
                "Content-Type: application/octet-stream", "Content-Length: 1000"), new byte[10]);
        awaitStatus(429);

        assertThat(stalled.answer().status()).isEqualTo(400);

        awaitStatus(204);
        assertThat(recognizer.calls).isEmpty();
    }

    private void awaitStatus(int status) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        int last = 0;
        while (System.nanoTime() < end) {
            last = request("POST", "/speech").status();
            if (last == status) {
                return;
            }
            Thread.sleep(20);
        }
        assertThat(last).isEqualTo(status);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {
        "https://evil.example, own", "http://127.0.0.1:1, own", "none, own", "own, evil.example"
    })
    @Tag("SPEECH-4")
    @Tag("SPEECH-5")
    @Tag("LOG-5")
    void aForeignPageIsRefusedBeforeTheBodyAndTheWarningsAddUp(String origin, String host) throws Exception {
        String own = "127.0.0.1:" + loopback.getLocalPort();
        String sentHost = host.equals("own") ? own : host;
        String sentOrigin = "own".equals(origin) ? "http://" + own : origin;
        String common = " HTTP/1.1\r\nHost: " + sentHost + "\r\n"
                + (sentOrigin == null ? "" : "Origin: " + sentOrigin + "\r\n") + "Cookie: crawdad_device_"
                + loopback.getLocalPort() + "=" + laptop + "\r\nConnection: close\r\n";

        // The body never comes: the answer must not wait for it.
        assertError(new Sent(loopback, "PUT /speech/" + ID + common + "Content-Length: 1000\r\n\r\n", new byte[0])
                .answer(), 403, "forbidden");
        assertError(new Sent(loopback, "POST /speech" + common + "\r\n", new byte[0]).answer(), 403, "forbidden");
        assertError(new Sent(loopback, "DELETE /speech/" + ID + common + "\r\n", new byte[0]).answer(), 403,
                "forbidden");

        assertThat(recognizer.prepared).hasValue(0);
        assertThat(messages(Level.WARNING)).containsExactly(
                "Speech refused: Origin=" + sentOrigin + ", Host=" + sentHost + " (from 127.0.0.1)");
    }

    @Test
    @Tag("SPEECH-4")
    @Tag("KEY-2")
    void aRequestWithoutAKeyOfThisAddressIsRefusedBeforeTheBody() throws Exception {
        for (String key : List.of("forged", phone)) {
            assertError(new Sent(loopback, head(loopback, key, "PUT", "/speech/" + ID, "Content-Length: 1000"),
                    new byte[0]).answer(), 401, "not_paired");
        }
        assertError(new Sent(loopback, head(loopback, "", "POST", "/speech"), new byte[0]).answer(), 401, "not_paired");
        assertError(new Sent(loopback, head(loopback, "", "DELETE", "/speech/" + ID), new byte[0]).answer(), 401,
                "not_paired");

        assertThat(messages(Level.WARNING))
                .containsExactly("Speech refused: no valid device key (from 127.0.0.1)");
        assertThat(wholeLog()).doesNotContain(phone);
    }

    @Test
    @Tag("SPEECH-4")
    @Tag("SPEECH-5")
    void withoutTheRecognizerNothingIsReadOrPrepared() throws Exception {
        installed = false;

        assertError(request("POST", "/speech"), 503, "not_installed");
        // Installed is asked before the length.
        assertError(request("PUT", "/speech/" + ID, "Content-Length: 99999999"), 503, "not_installed");
        assertThat(recognizer.prepared).hasValue(0);

        // S-SPEECH-2: no restart is needed.
        installed = true;
        assertThat(request("POST", "/speech").status()).isEqualTo(204);
    }

    @ParameterizedTest
    @CsvSource({
        "0123456789abcdef, application/octet-stream, Content-Length: 9600002, 413",
        "0123456789abcdef, application/octet-stream, Transfer-Encoding: chunked, 411",
        "0123456789abcdef, application/octet-stream, Content-Length: 1001, 400",
        "0123456789abcdef, audio/wav, Content-Length: 1000, 400",
        "0123456789abcde, application/octet-stream, Content-Length: 1000, 400",
        "0123456789ABCDEF, application/octet-stream, Content-Length: 1000, 400",
        "0123456789abcdef/x, application/octet-stream, Content-Length: 1000, 400",
        "'', application/octet-stream, Content-Length: 1000, 400",
        "00000000001111111111222222222233333333334444444444555555555566666, application/octet-stream, "
                + "Content-Length: 1000, 400"
    })
    @Tag("SPEECH-3")
    @Tag("SPEECH-5")
    void aWrongRecordingIsRefusedBeforeTheBodyAndTakesNoPlace(String id, String type, String length, int status)
            throws Exception {
        assertError(request("PUT", "/speech/" + id, "Content-Type: " + type, length), status, "invalid");

        assertThat(request("POST", "/speech").status()).isEqualTo(204);
    }

    @Test
    @Tag("SPEECH-3")
    void aWholeRecordingOfFiveMinutesIsTaken() throws Exception {
        Sent sent = put(loopback, laptop, "f".repeat(64), new byte[Frames.MAX_CONTENT]);
        Call call = recognizer.next();
        assertThat(call.sound()).hasSize(Frames.MAX_CONTENT);
        call.text().complete("text");

        assertThat(sent.answer().status()).isEqualTo(200);
    }

    @Test
    @Tag("SPEECH-6")
    void aSecondRecordingOfTheDeviceIsRefusedBeforeItsBody() throws Exception {
        Sent first = put(loopback, laptop, ID, new byte[2]);
        Call call = recognizer.next();

        assertError(request("POST", "/speech"), 429, "busy");
        assertError(request("PUT", "/speech/fedcba9876543210", "Content-Type: application/octet-stream",
                "Content-Length: 1000"), 429, "busy");

        call.text().complete("text");
        assertThat(first.answer().status()).isEqualTo(200);
        assertThat(request("POST", "/speech").status()).isEqualTo(204);
    }

    @Test
    @Tag("SPEECH-7")
    @Tag("SPEECH-5")
    void aCancelledRecordingIsAnsweredSo() throws Exception {
        Sent sent = put(loopback, laptop, ID, new byte[2]);
        Call call = recognizer.next();

        // Another device cannot reach it.
        assertThat(new Sent(network, head(network, phone, "DELETE", "/speech/" + ID), new byte[0]).answer().status())
                .isEqualTo(204);
        assertThat(call.text()).isNotDone();
        assertThat(request("DELETE", "/speech/" + ID).status()).isEqualTo(204);

        assertError(sent.answer(), 409, "cancelled");
        assertThat(call.text()).isCancelled();
        assertThat(request("DELETE", "/speech/" + ID).status()).isEqualTo(204);
        assertError(request("DELETE", "/speech/x"), 400, "invalid");
        assertThat(records).isEmpty();
    }

    @Test
    @Tag("SPEECH-8")
    void aDeviceRevokedMeanwhileGetsNoText() throws Exception {
        Sent sent = put(loopback, laptop, ID, new byte[2]);
        Call call = recognizer.next();

        devices.revoke("laptop", new ConnectionRegistry());

        assertThat(call.text()).isCancelled();
        assertError(sent.answer(), 401, "not_paired");
        assertThat(messages(Level.INFO)).isEmpty();
    }

    @Test
    @Tag("SPEECH-5")
    @Tag("SPEECH-13")
    @Tag("LOG-9")
    void aFailureIsAnsweredAndLoggedByItsKindOnly() throws Exception {
        Sent sent = put(loopback, laptop, ID, new byte[32_000]);
        recognizer.next().text().completeExceptionally(new RecognizerException(Kind.TIME_LIMIT));
        assertError(sent.answer(), 500, "failed");

        sent = put(loopback, laptop, ID, new byte[2]);
        recognizer.next().text().completeExceptionally(new IllegalStateException(SECRET));
        assertError(sent.answer(), 500, "failed");

        assertThat(messages(Level.WARNING)).containsExactly(
                "Recording not recognized: laptop, 1.0 s of sound: the time limit passed",
                "Recording not recognized: laptop, 0.0 s of sound: IllegalStateException");
        assertThat(wholeLog()).doesNotContain(SECRET).doesNotContain(ID);
    }

    @Test
    @Tag("SPEECH-18")
    @Tag("LOG-5")
    void aDamagedFileCountsAsNotInstalledAndIsNamedInTheLogOnce() throws Exception {
        for (int i = 0; i < 2; i++) {
            Sent sent = put(loopback, laptop, ID, new byte[2]);
            recognizer.next().text().completeExceptionally(RecognizerException.damaged("encoder.int8.onnx"));
            assertError(sent.answer(), 503, "not_installed");
        }

        assertThat(messages(Level.WARNING)).containsExactly(
                "A file is missing or does not match its checksum: encoder.int8.onnx (from the recognizer)");
    }

    @Test
    @Tag("SPEECH-5")
    void otherMethodsAreNotAllowed() throws Exception {
        Answer ask = request("GET", "/speech");
        assertThat(ask.status()).isEqualTo(405);
        assertThat(ask.head()).contains("allow: post");
        assertThat(ask.body()).isEmpty();
        Answer recording = request("POST", "/speech/" + ID);
        assertThat(recording.status()).isEqualTo(405);
        assertThat(recording.head()).contains("allow: put, delete");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/speechless", "/pair"})
    @Tag("HTTP-1")
    void otherPathsGoOn(String path) throws Exception {
        assertThat(request("GET", path).status()).isEqualTo(299);
    }
}
