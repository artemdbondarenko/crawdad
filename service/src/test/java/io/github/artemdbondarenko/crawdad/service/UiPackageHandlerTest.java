package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.ui.UiPackageHandler;
import io.github.artemdbondarenko.crawdad.service.ui.UiPackages.OwnPackage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code GET /ui/} on a real server ({@code UIPKG-4}–{@code UIPKG-8}): the owner's package in a temporary data
 * directory, and {@code static-ui-fixture/ui/} of the test class path as the built-in {@code default}.
 */
class UiPackageHandlerTest {

    private static final String CSP = "default-src 'self'; script-src 'self'; connect-src 'self'; "
            + "object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'";
    private static final String DEFAULT_STYLE = "/* style of the default fixture */\n";
    private static final String OWN_STYLE = "body { background: black; }\n";
    private static final String SECRET = "the device registry, never served";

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
    private final Logger handlerLog = Logger.getLogger(UiPackageHandler.class.getName());

    private Path own;
    private DeviceRegistry devices;
    private String laptopKey;
    private String networkKey;
    private CrawdadServer server;

    /** A valid package {@code current} next to the device registry, a device paired on each listener. */
    @BeforeEach
    void startServer() throws Exception {
        handlerLog.addHandler(collect);
        DataDirectory data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        devices = DeviceRegistry.open(data, Clock.systemUTC());
        laptopKey = devices.add("laptop", Listener.LOOPBACK).key();
        networkKey = devices.add("phone", Listener.NETWORK).key();
        Files.writeString(data.data().resolve("secret.json"), SECRET);
        own = Files.createDirectories(data.ui().resolve("current"));
        Files.copy(Path.of("src/test/resources/static-ui-fixture/ui/layout.json"), own.resolve("layout.json"));
        Files.writeString(own.resolve("style.css"), OWN_STYLE);
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static-ui-fixture/",
                new FakeAgentAdapter(), Optional.empty(), devices, new ConnectionRegistry(), new PairingCodes(),
                Optional.of(new OwnPackage("current", own)));
    }

    @AfterEach
    void stopServer() throws Exception {
        handlerLog.removeHandler(collect);
        server.stop();
    }

    @Test
    @Tag("UIPKG-4")
    void servesTheOwnPackageOnlyToADevicePairedOnThisAddress() throws Exception {
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(OWN_STYLE);
        // No key: a new device on its pairing screen gets the built-in package (S-UIPKG-2).
        assertThat(get("/ui/style.css", null).body()).isEqualTo(DEFAULT_STYLE);
        // A key paired on the network address does not work on the loopback one.
        assertThat(get("/ui/style.css", networkKey).body()).isEqualTo(DEFAULT_STYLE);
        assertThat(get("/ui/style.css", "not-a-key").body()).isEqualTo(DEFAULT_STYLE);
    }

    @Test
    @Tag("UIPKG-4")
    void servesTheBuiltInPackageWhenTheOwnerHasNone() throws Exception {
        server.stop();
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static-ui-fixture/",
                new FakeAgentAdapter(), Optional.empty(), devices, new ConnectionRegistry(), new PairingCodes(),
                Optional.empty());

        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(DEFAULT_STYLE);
        assertThat(get("/ui/missing.css", laptopKey).status()).isEqualTo(404);
    }

    @Test
    @Tag("UIPKG-4")
    void answers404WithoutABuiltInPackage() throws Exception {
        server.stop();
        // static/ of the built client now holds default; this root has no ui/.
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static-without-ui/", new FakeAgentAdapter(),
                Optional.empty(), devices, new ConnectionRegistry(), new PairingCodes(),
                Optional.of(new OwnPackage("current", own)));

        assertThat(get("/ui/style.css", null).status()).isEqualTo(404);
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(OWN_STYLE);
    }

    @Test
    @Tag("UIPKG-2")
    void showsAChangedFileAtTheNextRequest() throws Exception {
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(OWN_STYLE);

        // S-UIPKG-1, step 4: the owner changes a colour; no restart.
        Files.writeString(own.resolve("style.css"), "body { background: navy; }\n");

        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo("body { background: navy; }\n");
    }

    @ParameterizedTest(name = "{0}")
    @Tag("UIPKG-5")
    @Tag("TLS-11")
    @ValueSource(strings = {"/ui//style.css", "/ui/./style.css", "/ui/fonts/../style.css", "/ui/style.css/",
        "/ui/a%2fstyle.css", "/ui/a%2Fstyle.css", "/ui/a%5cstyle.css", "/ui/a\\style.css", "/ui/style.css;x",
        "/ui/style%3b.css", "/ui/%2e/style.css", "/ui/%2e%2e/secret.json", "/ui/..%2f..%2fsecret.json",
        "/ui/..%2F..%2Fsecret.json", "/ui/%252e%252e/secret.json", "/ui/a%22b.css", "/ui/a\"b.css"})
    void answers404ToAPathThatIsNotPlain(String path) throws Exception {
        for (String key : new String[] {laptopKey, null}) {
            Answer answer = get(path, key);

            assertThat(answer.status()).as(path).isEqualTo(404);
            assertThat(answer.header("cache-control")).as(path).isEqualTo("no-store");
            assertThat(answer.header("content-security-policy")).as(path).isEqualTo(CSP);
            assertThat(answer.body()).as(path).doesNotContain(SECRET);
        }
    }

    @Test
    @Tag("UIPKG-5")
    @Tag("TLS-11")
    void neverServesAFileAboveTheRoot() throws Exception {
        // Jetty refuses a path that leaves the root, or is not UTF-8, before any handler sees it.
        for (String path : List.of("/ui/../../secret.json", "/ui/../secret.json", "/ui/%2e%2e/%2e%2e/secret.json",
                "/ui/st%ffyle.css")) {
            Answer answer = get(path, laptopKey);

            assertThat(answer.status()).as(path).isIn(400, 404);
            assertThat(answer.body()).as(path).doesNotContain(SECRET);
        }
    }

    @Test
    @Tag("UIPKG-5")
    @Tag("LOG-2")
    @Tag("LOG-5")
    void answers404AndWarnsForALinkToAFile() throws Exception {
        Files.delete(own.resolve("style.css"));
        Files.createSymbolicLink(own.resolve("style.css"), Path.of("../../secret.json"));

        // S-UIPKG-4: nothing of the device registry is sent.
        Answer answer = get("/ui/style.css", laptopKey);
        get("/ui/style.css", laptopKey);

        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.body()).doesNotContain(SECRET);
        // The repeat from the same address is counted, not written.
        assertThat(warnings()).containsExactly(
                "UI package file refused: package=current, path=style.css, a symbolic link (from 127.0.0.1)");
        assertThat(get("/ui/..%2f..%2fsecret.json", laptopKey).status()).isEqualTo(404);
    }

    @Test
    @Tag("UIPKG-5")
    @Tag("LOG-2")
    void answers404AndWarnsForALinkToAFolderOnThePath() throws Exception {
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.writeString(outside.resolve("body.woff2"), SECRET);
        Files.createSymbolicLink(own.resolve("fonts"), outside);

        Answer answer = get("/ui/fonts/body.woff2", laptopKey);

        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.body()).doesNotContain(SECRET);
        assertThat(warnings()).containsExactly(
                "UI package file refused: package=current, path=fonts/body.woff2, a symbolic link (from 127.0.0.1)");
    }

    @Test
    @Tag("UIPKG-5")
    @Tag("LOG-2")
    void answers404AndWarnsForAFileLargerThan4MiB() throws Exception {
        Files.write(own.resolve("exact.png"), new byte[4 * 1024 * 1024]);
        Files.write(own.resolve("large.png"), new byte[4 * 1024 * 1024 + 1]);

        assertThat(get("/ui/exact.png", laptopKey).status()).isEqualTo(200);
        assertThat(get("/ui/large.png", laptopKey).status()).isEqualTo(404);
        assertThat(warnings()).containsExactly(
                "UI package file refused: package=current, path=large.png, larger than 4 MiB (from 127.0.0.1)");
    }

    @Test
    @Tag("UIPKG-6")
    void answers403WithoutAListingToADirectory() throws Exception {
        Files.createDirectories(own.resolve("fonts"));
        Files.writeString(own.resolve("fonts/body.woff2"), "font");

        for (String key : new String[] {laptopKey, null}) {
            for (String path : List.of("/ui/", "/ui/fonts", "/ui/fonts/")) {
                Answer answer = get(path, key);

                assertThat(answer.status()).as(path).isEqualTo(403);
                assertThat(answer.body()).as(path).isEmpty();
                assertThat(answer.header("cache-control")).as(path).isEqualTo("no-store");
            }
        }
        // A file followed by a slash names nothing.
        assertThat(get("/ui/fonts/body.woff2/", laptopKey).status()).isEqualTo(404);
    }

    @ParameterizedTest(name = "{0} is {1}")
    @Tag("UIPKG-7")
    @Tag("HTTP-3")
    @CsvSource({"a.css, text/css", "a.json, application/json", "a.woff2, font/woff2", "a.woff, font/woff",
        "a.ttf, font/ttf", "a.otf, font/otf", "a.png, image/png", "a.jpg, image/jpeg", "a.jpeg, image/jpeg",
        "a.gif, image/gif", "a.webp, image/webp", "a.avif, image/avif", "a.ico, image/x-icon",
        "A.CSS, text/css", "a.js, application/octet-stream", "a.html, application/octet-stream",
        "a.svg, application/octet-stream", "a.mjs, application/octet-stream", "noextension, application/octet-stream",
        "a.css.html, application/octet-stream"})
    void setsTheTypeByTheExtension(String file, String type) throws Exception {
        Files.writeString(own.resolve(file), "content");

        Answer answer = get("/ui/" + file, laptopKey);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.header("content-type")).isEqualTo(type);
        assertThat(answer.header("cache-control")).isEqualTo("no-store");
        assertThat(answer.header("content-security-policy")).isEqualTo(CSP);
        assertThat(answer.header("x-content-type-options")).isEqualTo("nosniff");
        assertThat(answer.header("referrer-policy")).isEqualTo("no-referrer");
        assertThat(answer.header("cross-origin-opener-policy")).isEqualTo("same-origin");
        assertThat(answer.body()).isEqualTo("content");
    }

    @Test
    @Tag("UIPKG-7")
    void marksEveryAnswerNoStore() throws Exception {
        assertThat(get("/ui/layout.json", null).header("content-type")).isEqualTo("application/json");
        assertThat(get("/ui/layout.json", null).header("cache-control")).isEqualTo("no-store");
        assertThat(get("/ui/missing.css", laptopKey).header("cache-control")).isEqualTo("no-store");
        Answer post = send("POST /ui/style.css HTTP/1.1\r\nHost: " + server.address().getAuthority()
                + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        assertThat(post.status()).isEqualTo(404);
        assertThat(post.header("cache-control")).isEqualTo("no-store");
    }

    @Test
    @Tag("UIPKG-8")
    @Tag("LOG-2")
    @Tag("LOG-5")
    void servesTheBuiltInPackageAndWarnsWhileTheLayoutIsNotValid() throws Exception {
        // S-UIPKG-3: the owner names a widget that the client does not have.
        String layout = Files.readString(own.resolve("layout.json"));
        Files.writeString(own.resolve("layout.json"), layout.replace("\"conversation\"", "\"chat-lst\""));

        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(DEFAULT_STYLE);
        assertThat(get("/ui/layout.json", laptopKey).body()).doesNotContain("chat-lst");
        assertThat(warnings()).singleElement().isEqualTo("UI package layout not valid: package=current,"
                + " file=style.css, reason=variants[0].root.slots[1].screens.chat[0] is not a widget the client"
                + " has (from 127.0.0.1)");

        // The owner fixes the name; the package is used again.
        Files.writeString(own.resolve("layout.json"), layout);
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(OWN_STYLE);
    }

    @Test
    @Tag("UIPKG-8")
    void servesTheBuiltInPackageWithoutALayoutOrWithALinkedOne() throws Exception {
        Files.move(own.resolve("layout.json"), temp.resolve("layout.json"));
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(DEFAULT_STYLE);

        Files.createSymbolicLink(own.resolve("layout.json"), temp.resolve("layout.json"));
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(DEFAULT_STYLE);

        Files.delete(own.resolve("layout.json"));
        Files.createDirectory(own.resolve("layout.json"));
        assertThat(get("/ui/style.css", laptopKey).body()).isEqualTo(DEFAULT_STYLE);
        assertThat(warnings()).singleElement().asString().contains("reason=layout.json is missing");
    }

    @Test
    @Tag("HTTP-5")
    void refusesAForeignHostBeforeThePackage() throws Exception {
        Answer answer = send("GET /ui/style.css HTTP/1.1\r\nHost: rebound.example\r\nCookie: " + cookie(laptopKey)
                + "\r\nConnection: close\r\n\r\n");

        assertThat(answer.status()).isEqualTo(403);
        assertThat(answer.body()).doesNotContain(OWN_STYLE);
    }

    private List<String> warnings() {
        return records.stream().filter(record -> record.getLevel() == Level.WARNING)
                .map(LogRecord::getMessage).toList();
    }

    private String cookie(String key) {
        return "crawdad_device_" + server.address().getPort() + "=" + key;
    }

    private Answer get(String path, String key) throws IOException {
        return send("GET " + path + " HTTP/1.1\r\nHost: " + server.address().getAuthority() + "\r\n"
                + (key == null ? "" : "Cookie: " + cookie(key) + "\r\n") + "Connection: close\r\n\r\n");
    }

    private Answer send(String request) throws IOException {
        try (Socket socket = new Socket(server.address().getHost(), server.address().getPort())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            try {
                socket.getInputStream().transferTo(received);
            } catch (SocketException reset) {
                // A server that refuses a request may reset the connection after its answer.
            }
            return Answer.of(received.toString(StandardCharsets.ISO_8859_1));
        }
    }

    /** The status, the headers by lowercase name and the body of an answer. */
    private record Answer(int status, Map<String, String> headers, String body) {

        static Answer of(String raw) {
            int end = raw.indexOf("\r\n\r\n");
            String[] head = raw.substring(0, end).split("\r\n");
            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < head.length; i++) {
                int colon = head[i].indexOf(':');
                headers.put(head[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        head[i].substring(colon + 1).trim());
            }
            return new Answer(Integer.parseInt(head[0].split(" ")[1]), headers, raw.substring(end + 4));
        }

        String header(String name) {
            return headers.get(name);
        }
    }
}
