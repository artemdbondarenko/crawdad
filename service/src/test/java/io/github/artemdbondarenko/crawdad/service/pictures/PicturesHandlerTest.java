package io.github.artemdbondarenko.crawdad.service.pictures;

import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.png;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.OriginGuard;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.pairing.Site;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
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
import org.junit.jupiter.params.provider.ValueSource;

/** The handler on a server of its own. */
@Timeout(60)
class PicturesHandlerTest {

    private static final String CHAT = "3f2b9c1e-0000-4000-8000-000000000001";
    private static final String HIDDEN_CHAT = "3f2b9c1e-0000-4000-8000-000000000002";
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final byte[] PICTURE = png(40, 30);

    @TempDir
    Path temp;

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
    private final Logger log = Logger.getLogger(PicturesHandler.class.getName());

    private volatile boolean diskFails;
    private volatile long diskFree = Long.MAX_VALUE;
    private Path pictures;
    private PictureStore store;
    private DeviceRegistry devices;
    private String laptopId;
    private String laptop;
    private Server server;
    private ServerConnector connector;

    @BeforeEach
    void start() throws Exception {
        log.addHandler(collect);
        devices = DeviceRegistry.open(new DataDirectory(temp.resolve("data"), temp.resolve("run")), Clock.systemUTC());
        DeviceRegistry.NewDevice paired = devices.add("laptop", Listener.LOOPBACK);
        laptopId = paired.device().id();
        laptop = paired.key();
        pictures = temp.resolve("pictures");
        store = PictureStore.open(pictures, Set.of(), 10_000, (task, delay) -> {}, new PictureStore.Disk() {
            @Override
            public void write(Path file, byte[] content) throws IOException {
                if (diskFails) {
                    throw new IOException("Cannot write " + file);
                }
                REAL.write(file, content);
            }

            @Override
            public long free(Path directory) {
                return diskFree;
            }
        });
        devices.whenRevoked(at -> store.revoke(devices::isActive));
        server = new Server();
        connector = new ServerConnector(server);
        connector.setHost("127.0.0.1");
        connector.setIdleTimeout(1000);
        server.addConnector(connector);
        server.setHandler(new PicturesHandler(new org.eclipse.jetty.server.Handler.Abstract() {
            @Override
            public boolean handle(Request request, Response response, Callback callback) {
                response.setStatus(299);
                callback.succeeded();
                return true;
            }
        }, store, CHAT::equals, devices, any -> new Site(
                new OriginGuard("http", "127.0.0.1", connector.getLocalPort()), Listener.LOOPBACK, false,
                connector.getLocalPort())));
        server.start();
    }

    @AfterEach
    void stop() throws Exception {
        log.removeHandler(collect);
        server.stop();
    }

    private record Answer(int status, String head, byte[] body) {}

    /** Sends the start of a request; the rest and the answer are up to the test. */
    private Socket send(String method, String path, String origin, String key, String more, byte[] body)
            throws IOException {
        String authority = "127.0.0.1:" + connector.getLocalPort();
        Socket socket = new Socket("127.0.0.1", connector.getLocalPort());
        socket.setSoTimeout(20_000);
        String head = method + " " + path + " HTTP/1.1\r\nHost: " + authority + "\r\n"
                + (origin == null ? "" : "Origin: " + origin + "\r\n")
                + "Cookie: crawdad_device_" + connector.getLocalPort() + "=" + key + "\r\n" + more
                + "Connection: close\r\n\r\n";
        socket.getOutputStream().write(PictureFiles.join(head, body));
        return socket;
    }

    private static Answer answer(Socket sent) throws IOException {
        try (sent) {
            byte[] raw = sent.getInputStream().readAllBytes();
            String text = new String(raw, StandardCharsets.ISO_8859_1);
            int end = text.indexOf("\r\n\r\n");
            assertThat(end).as("a complete answer: " + text).isPositive();
            return new Answer(Integer.parseInt(text.split(" ")[1]), text.substring(0, end).toLowerCase(Locale.ROOT),
                    Arrays.copyOfRange(raw, end + 4, raw.length));
        }
    }

    private String origin() {
        return "http://127.0.0.1:" + connector.getLocalPort();
    }

    private Answer put(String id, byte[] content) throws IOException {
        return answer(send("PUT", "/pictures/" + id, origin(), laptop,
                "Content-Length: " + content.length + "\r\n", content));
    }

    /** As a page shows a picture of its own address: without {@code Origin}. */
    private Answer get(String path) throws IOException {
        return answer(send("GET", path, null, laptop, "", new byte[0]));
    }

    private static void assertError(Answer answer, int status, String error) {
        assertThat(answer.status()).isEqualTo(status);
        assertThat(new String(answer.body(), StandardCharsets.UTF_8)).isEqualTo("{\"error\":\"" + error + "\"}");
        assertThat(answer.head()).contains("cache-control: no-store").contains("content-type: application/json");
    }

    private String wholeLog() {
        SimpleFormatter formatter = new SimpleFormatter();
        return String.join("\n", records.stream().map(formatter::format).toList());
    }

    private static String id(int number) {
        return String.format("%032x", number);
    }

    private Path fresh(String id) {
        return pictures.resolve("new").resolve(id);
    }

    @Test
    @Tag("PIC-9")
    @Tag("PIC-15")
    void aPictureThatWasSentIsShownInItsChat() throws Exception {
        Answer sent = put(ID, PICTURE);
        assertThat(sent.status()).isEqualTo(204);
        assertThat(sent.head()).contains("cache-control: no-store");
        store.attach(store.hold(laptopId, List.of(ID)).orElseThrow(), CHAT);

        Answer shown = get("/pictures/" + CHAT + "/" + ID);

        assertThat(shown.status()).isEqualTo(200);
        assertThat(shown.body()).isEqualTo(PICTURE);
        assertThat(shown.head()).contains("content-type: image/png", "cache-control: no-store",
                "cross-origin-resource-policy: same-origin", "content-length: " + PICTURE.length);
    }

    @Test
    @Tag("PIC-15")
    void aPictureLargerThanABufferArrivesWhole() throws Exception {
        byte[] large = Arrays.copyOf(PICTURE, 9_000);
        large[8_999] = 42;
        put(ID, large);
        store.attach(store.hold(laptopId, List.of(ID)).orElseThrow(), CHAT);

        assertThat(get("/pictures/" + CHAT + "/" + ID).body()).isEqualTo(large);
    }

    @Test
    @Tag("PIC-15")
    void onlyPicturesOfChatsAClientMaySeeAreFound() throws Exception {
        put(ID, PICTURE);
        for (String path : List.of("new/" + ID, CHAT + "/" + ID, CHAT + "/", CHAT + "/" + ID + "/x",
                CHAT + "/..%2fnew%2f" + ID)) {
            assertThat(get("/pictures/" + path).status()).as(path).isIn(400, 404);
        }
        store.attach(store.hold(laptopId, List.of(ID)).orElseThrow(), HIDDEN_CHAT);

        assertThat(get("/pictures/" + HIDDEN_CHAT + "/" + ID).status()).isEqualTo(404);
    }

    @Test
    @Tag("PIC-15")
    @Tag("LOG-10")
    void aFileThatCannotBeReadIsNotFoundAndOnlyItsKindIsLogged() throws Exception {
        Files.createDirectory(pictures.resolve(CHAT));
        Files.writeString(pictures.resolve(CHAT).resolve(ID), "<html>");

        assertThat(get("/pictures/" + CHAT + "/" + ID).status()).isEqualTo(404);
        assertThat(wholeLog()).contains("A picture cannot be read: chat " + CHAT + ": IOException")
                .doesNotContain(ID);
    }

    @Test
    @Tag("PIC-10")
    @Tag("PIC-11")
    @Tag("LOG-5")
    void aForeignPageIsRefusedBeforeAnythingElse() throws Exception {
        for (int i = 0; i < 3; i++) {
            // Neither the key nor the id nor the length is right; no body is sent.
            assertError(answer(send("PUT", "/pictures/x", "http://evil.example", "wrong", "", new byte[0])), 403,
                    "forbidden");
        }
        assertError(answer(send("PUT", "/pictures/" + ID, null, laptop, "Content-Length: 5\r\n", new byte[0])), 403,
                "forbidden");
        assertError(answer(send("GET", "/pictures/" + CHAT + "/" + ID, "http://evil.example", laptop, "",
                new byte[0])), 403, "forbidden");
        // The repeats are counted, not written one by one.
        assertThat(records).hasSize(1);
        assertThat(wholeLog()).contains("evil.example").doesNotContain(ID);
    }

    @Test
    @Tag("PIC-10")
    @Tag("PIC-11")
    void aRequestWithoutAValidKeyIsRefusedBeforeItsIdAndBody() throws Exception {
        assertError(answer(send("PUT", "/pictures/x", origin(), "wrong", "Content-Length: 9999999\r\n",
                new byte[0])), 401, "not_paired");
        assertError(answer(send("GET", "/pictures/" + CHAT + "/" + ID, null, "wrong", "", new byte[0])), 401,
                "not_paired");
        assertThat(wholeLog()).contains("no valid device key");
    }

    @Test
    @Tag("PIC-11")
    void anotherMethodIsRefused() throws Exception {
        for (String method : List.of("POST", "DELETE", "HEAD")) {
            Answer answer = answer(send(method, "/pictures/" + ID, origin(), laptop, "", new byte[0]));
            assertThat(answer.status()).isEqualTo(405);
            assertThat(answer.head()).contains("allow: put");
        }
        Answer answer = answer(send("PUT", "/pictures/" + CHAT + "/" + ID, origin(), laptop, "", new byte[0]));
        assertThat(answer.status()).isEqualTo(405);
        assertThat(answer.head()).contains("allow: get");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "x", "0123456789ABCDEF0123456789ABCDEF", "0123456789abcdef0123456789abcde",
            "0123456789abcdef0123456789abcdef0"})
    @Tag("PIC-9")
    @Tag("PIC-11")
    void anotherIdIsRefused(String id) throws Exception {
        assertError(put(id, PICTURE), 400, "invalid");
    }

    @Test
    @Tag("PIC-10")
    @Tag("PIC-11")
    void theLengthIsCheckedBeforeTheBodyComes() throws Exception {
        assertError(answer(send("PUT", "/pictures/" + ID, origin(), laptop, "Transfer-Encoding: chunked\r\n",
                new byte[0])), 411, "invalid");
        assertError(answer(send("PUT", "/pictures/" + ID, origin(), laptop, "Content-Length: 7000001\r\n",
                new byte[0])), 413, "too_large");
    }

    @Test
    @Tag("PIC-11")
    @Tag("PIC-18")
    void onlyAPictureWithinTheLimitOfTheSideIsKept() throws Exception {
        assertError(put(ID, "GIF89a".getBytes(StandardCharsets.US_ASCII)), 400, "invalid");
        assertError(put(ID, new byte[0]), 400, "invalid");
        assertError(put(ID, png(3841, 1)), 413, "too_large");
        assertError(put(ID, png(1, 3841)), 413, "too_large");
        assertThat(fresh(ID)).doesNotExist();

        assertThat(put(ID, png(3840, 3840)).status()).isEqualTo(204);
    }

    @Test
    @Tag("PIC-11")
    @Tag("PIC-12")
    void anIdThatIsTakenIsRefusedAndTheFirstPictureStays() throws Exception {
        put(ID, PICTURE);

        assertError(put(ID, png(50, 50)), 409, "exists");
        assertThat(fresh(ID)).hasBinaryContent(PICTURE);
    }

    @Test
    @Tag("PIC-11")
    @Tag("PIC-18")
    @Tag("LOG-10")
    void theLimitsAreToldApart() throws Exception {
        assertThat(put(ID, Arrays.copyOf(PICTURE, 9_990)).status()).isEqualTo(204);
        assertError(put(id(1), PICTURE), 507, "full");
        store.revoke(device -> false);
        for (int number = 0; number < 10; number++) {
            assertThat(put(id(number), PICTURE).status()).isEqualTo(204);
        }
        assertError(put(ID, PICTURE), 429, "busy");

        assertThat(wholeLog()).contains("too many without a message", "all pictures together", "laptop")
                .doesNotContain(ID).doesNotContain(id(1));
    }

    @Test
    @Tag("PIC-11")
    @Tag("LOG-10")
    void aDiskThatFailsIsNotAFullOne() throws Exception {
        diskFails = true;
        assertError(put(ID, PICTURE), 500, "failed");
        diskFree = 1;
        assertError(put(ID, PICTURE), 507, "full");

        assertThat(wholeLog()).contains("A picture cannot be kept: laptop, " + PICTURE.length + " bytes: IOException")
                .contains("the disk is full").doesNotContain(ID);
        diskFails = false;
        assertThat(put(ID, PICTURE).status()).isEqualTo(204);
    }

    @Test
    @Tag("PIC-10")
    @Tag("PIC-14")
    void aDeviceRevokedWhileItSendsKeepsNothing() throws Exception {
        Socket sending = send("PUT", "/pictures/" + ID, origin(), laptop,
                "Content-Length: " + PICTURE.length + "\r\n", Arrays.copyOf(PICTURE, 10));
        while (!isTaken(ID)) {
            Thread.sleep(10);
        }
        devices.revoke("laptop", new ConnectionRegistry());
        sending.getOutputStream().write(PICTURE, 10, PICTURE.length - 10);

        assertError(answer(sending), 401, "not_paired");
        assertThat(pictures.resolve("new")).isEmptyDirectory();
    }

    /** Whether a request holds the id. */
    private boolean isTaken(String id) {
        try {
            store.release(store.reserve("somebody", id, 1));
            return false;
        } catch (PictureStore.RefusedException e) {
            return true;
        }
    }

    @Test
    @Tag("PIC-10")
    void aSenderThatStopsInTheMiddleGivesItsPlaceBack() throws Exception {
        Socket sending = send("PUT", "/pictures/" + ID, origin(), laptop,
                "Content-Length: " + PICTURE.length + "\r\n", Arrays.copyOf(PICTURE, 10));
        while (!isTaken(ID)) {
            Thread.sleep(10);
        }
        sending.close();
        while (isTaken(ID)) {
            Thread.sleep(10);
        }

        assertThat(put(ID, PICTURE).status()).isEqualTo(204);
    }

    @Test
    void everyOtherPathGoesOn() throws Exception {
        assertThat(get("/pictures").status()).isEqualTo(299);
        assertThat(get("/picturesque/" + ID).status()).isEqualTo(299);
    }
}
