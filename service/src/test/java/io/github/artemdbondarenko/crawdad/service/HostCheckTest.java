package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** {@code HTTP-5} on a real server: the page and its files are served only to the {@code Host} of the site. */
class HostCheckTest {

    private static final String CSP = "Content-Security-Policy: default-src 'self'; script-src 'self'; "
            + "connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'";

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
    // Held in fields: java.util.logging keeps loggers only weakly.
    private final Logger hostCheckLog = Logger.getLogger(HostCheck.class.getName());
    private final Logger pairingLog = Logger.getLogger(
            io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler.class.getName());

    private CrawdadServer server;
    private String authority;

    @BeforeEach
    void startServer() throws Exception {
        hostCheckLog.addHandler(collect);
        pairingLog.addHandler(collect);
        server = CrawdadServer.start(new ServiceConfig("127.0.0.1", 0), "static/");
        authority = server.address().getAuthority();
    }

    @AfterEach
    void stopServer() throws Exception {
        hostCheckLog.removeHandler(collect);
        pairingLog.removeHandler(collect);
        server.stop();
    }

    @Test
    @Tag("HTTP-5")
    @Tag("HTTP-3")
    void refusesThePageAndItsFilesToAForeignHost() throws Exception {
        for (String path : List.of("/", "/index.html", "/assets/app.js", "/assets/missing.js")) {
            String answer = get(path, "Host: rebound.example:" + server.address().getPort());
            assertThat(answer).as(path).startsWith("HTTP/1.1 403");
            assertThat(answer).as(path).contains(CSP);
        }
    }

    @Test
    @Tag("HTTP-5")
    void refusesAnotherNameOfTheSameMachine() throws Exception {
        assertThat(get("/", "Host: localhost:" + server.address().getPort())).startsWith("HTTP/1.1 403");
        assertThat(get("/", "Host: 127.0.0.1")).startsWith("HTTP/1.1 403");
    }

    @Test
    @Tag("HTTP-5")
    void refusesAForeignOrigin() throws Exception {
        assertThat(get("/", "Host: " + authority, "Origin: https://evil.example")).startsWith("HTTP/1.1 403");
        assertThat(get("/assets/app.js", "Host: " + authority, "Origin: null")).startsWith("HTTP/1.1 403");
    }

    @Test
    @Tag("HTTP-5")
    void servesTheSiteHostWithOrWithoutItsOrigin() throws Exception {
        assertThat(get("/", "Host: " + authority)).startsWith("HTTP/1.1 200");
        assertThat(get("/assets/app.js", "Host: " + authority)).startsWith("HTTP/1.1 200");
        assertThat(get("/assets/app.js", "Host: " + authority, "Origin: http://" + authority))
                .startsWith("HTTP/1.1 200");
        // A missing file of the right site is still the 404 of HTTP-1, not a refusal.
        assertThat(get("/assets/missing.js", "Host: " + authority)).startsWith("HTTP/1.1 404");
        assertThat(records).isEmpty();
    }

    @Test
    @Tag("HTTP-5")
    @Tag("WS-3")
    void ignoresLetterCase() throws Exception {
        assertThat(get("/", "Host: " + authority, "Origin: HTTP://" + authority)).startsWith("HTTP/1.1 200");
    }

    @Test
    @Tag("HTTP-5")
    @Tag("LOG-2")
    @Tag("LOG-5")
    void writesRepeatedRefusalsFromOneAddressAsOneWarning() throws Exception {
        get("/", "Host: rebound.example");
        get("/assets/app.js", "Host: rebound.example");
        get("/", "Host: " + authority, "Origin: https://evil.example");

        assertThat(warnings()).containsExactly(
                "GET refused: path=/, Origin=null, Host=rebound.example (from 127.0.0.1)");
    }

    @Test
    @Tag("HTTP-5")
    @Tag("KEY-6")
    void leavesTheDeviceCheckToItsOwnEvent() throws Exception {
        assertThat(get("/device", "Host: rebound.example")).startsWith("HTTP/1.1 403");

        assertThat(warnings()).containsExactly(
                "Device check refused: Origin=null, Host=rebound.example (from 127.0.0.1)");
    }

    private List<String> warnings() {
        return records.stream().filter(record -> record.getLevel() == Level.WARNING)
                .map(LogRecord::getMessage).toList();
    }

    private String get(String path, String... headers) throws IOException {
        StringBuilder head = new StringBuilder("GET " + path + " HTTP/1.1\r\n");
        for (String header : headers) {
            head.append(header).append("\r\n");
        }
        head.append("Connection: close\r\n\r\n");
        try (Socket socket = new Socket(server.address().getHost(), server.address().getPort())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(head.toString().getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            try {
                socket.getInputStream().transferTo(received);
            } catch (SocketException reset) {
                // A server that refuses a request may reset the connection after its answer.
            }
            return received.toString(StandardCharsets.ISO_8859_1);
        }
    }
}
