package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.Archive;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.FileSet;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.InstalledFile;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechInstaller.InstallException;
import io.github.artemdbondarenko.crawdad.service.storage.InstanceLock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class SpeechInstallerTest {

    private static final Runnable NOTHING = () -> {};

    @TempDir
    Path data;

    private final Map<String, byte[]> served = new LinkedHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final CountDownLatch ended = new CountDownLatch(1);
    private HttpServer server;
    private byte[] engine;
    private byte[] model;

    @BeforeEach
    void serve() throws IOException {
        engine = archive(Map.of("engine-1/lib/engine.so", "engine", "engine-1/lib/unused.so", "unused"));
        model = archive(Map.of("model-1/model.onnx", "model", "model-1/LICENSE", "license",
                "model-1/run.sh", "script", "../../escaped", "escaped", "/absolute", "absolute"));
        served.put("/engine", engine);
        served.put("/model", model);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            byte[] content = served.get(path);
            if (path.equals("/moved")) {
                exchange.getResponseHeaders().add("Location", "/engine");
                exchange.sendResponseHeaders(302, -1);
            } else if (content == null) {
                exchange.sendResponseHeaders(404, -1);
            } else if (path.equals("/silent")) {
                // Sends a part, then nothing, and keeps the connection.
                exchange.sendResponseHeaders(200, content.length);
                exchange.getResponseBody().write(content, 0, 10);
                exchange.getResponseBody().flush();
                awaitEnd();
            } else if (path.equals("/broken")) {
                // Says more than it sends, then the connection ends.
                exchange.sendResponseHeaders(200, content.length + 1);
                exchange.getResponseBody().write(content);
                exchange.getResponseBody().flush();
            } else {
                exchange.sendResponseHeaders(200, content.length);
                exchange.getResponseBody().write(content);
            }
            exchange.close();
        });
        server.start();
    }

    private void awaitEnd() {
        try {
            ended.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @AfterEach
    void stop() {
        ended.countDown();
        server.stop(0);
    }

    private static byte[] archive(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new BZip2CompressorOutputStream(bytes))) {
            // A link with the name of a file of the list is not that file.
            TarArchiveEntry link = new TarArchiveEntry("links/model.onnx", TarConstants.LF_SYMLINK);
            link.setLinkName("/etc/passwd");
            tar.putArchiveEntry(link);
            tar.closeArchiveEntry();
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                byte[] content = entry.getValue().getBytes(StandardCharsets.UTF_8);
                TarArchiveEntry header = new TarArchiveEntry(entry.getKey(), true);
                header.setSize(content.length);
                tar.putArchiveEntry(header);
                tar.write(content);
                tar.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static String sha256(byte[] content) {
        return HexFormat.of().formatHex(SpeechFiles.sha256().digest(content));
    }

    private static InstalledFile file(String name, String content) {
        return new InstalledFile(name, content.length(), sha256(content.getBytes(StandardCharsets.UTF_8)));
    }

    private Archive archive(String path, byte[] content, InstalledFile... files) {
        return new Archive(path, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path), content.length,
                sha256(content), List.of(files));
    }

    private SpeechFiles files(String version, Archive... archives) {
        return new SpeechFiles(data, new FileSet(version, List.of(archives)));
    }

    private SpeechFiles files(String version) {
        return files(version, archive("/engine", engine, file("engine.so", "engine")),
                archive("/model", model, file("model.onnx", "model"), file("LICENSE", "license")));
    }

    private static SpeechInstaller installer(SpeechFiles files) {
        return new SpeechInstaller(files, SpeechInstaller::get);
    }

    /** Everything in the data directory, as paths in it, without the file of the lock. */
    private List<String> onDisk() throws IOException {
        try (Stream<Path> all = Files.walk(data)) {
            return all.filter(path -> !path.endsWith(InstanceLock.FILE_NAME) && !path.equals(data))
                    .map(path -> data.relativize(path).toString()).sorted().toList();
        }
    }

    @Test
    @Tag("SPEECH-17")
    void installsOnlyTheFilesOfTheListAndTheLicensesForTheOwnerOnly() throws Exception {
        SpeechFiles files = files("1");

        assertThat(installer(files).install(NOTHING)).isTrue();

        assertThat(files.firstDamaged()).isEmpty();
        assertThat(onDisk()).containsExactlyInAnyOrder("speech", "speech/1", "speech/1/engine.so",
                "speech/1/model.onnx", "speech/1/LICENSE", "speech/1/sherpa-onnx-LICENSE.txt",
                "speech/1/onnxruntime-LICENSE.txt", "speech/1/onnxruntime-ThirdPartyNotices.txt");
        assertThat(data.getParent().resolve("escaped")).doesNotExist();
        assertThat(files.folder().resolve("sherpa-onnx-LICENSE.txt")).content().contains("Apache License");
        assertThat(files.folder().resolve("onnxruntime-LICENSE.txt")).content().contains("MIT License");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(files.root()))).isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(files.folder())))
                .isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(
                files.folder().resolve("engine.so")))).isEqualTo("rw-------");
    }

    @Test
    @Tag("SPEECH-19")
    void downloadsNothingWhenEverythingIsInPlace() throws Exception {
        installer(files("1")).install(NOTHING);
        requests.set(0);

        assertThat(installer(files("1")).install(NOTHING)).isFalse();

        assertThat(requests).hasValue(0);
    }

    @Test
    @Tag("SPEECH-19")
    void replacesAnOlderVersionAndADamagedFile() throws Exception {
        installer(files("1")).install(NOTHING);

        SpeechFiles newer = files("2");
        assertThat(installer(newer).install(NOTHING)).isTrue();
        assertThat(onDisk()).contains("speech/2/engine.so").noneMatch(path -> path.startsWith("speech/1"));

        Files.writeString(newer.folder().resolve("model.onnx"), "MODEL");
        assertThat(installer(newer).install(NOTHING)).isTrue();
        assertThat(newer.firstDamaged()).isEmpty();
        assertThat(onDisk()).noneMatch(path -> path.contains(".installing"));
    }

    @Test
    @Tag("SPEECH-17")
    void aWrongChecksumOfAnArchiveIsNamedAndLeavesTheOlderVersion() throws Exception {
        installer(files("1")).install(NOTHING);
        List<String> before = onDisk();
        SpeechFiles newer = files("2");
        byte[] changed = engine.clone();
        changed[changed.length - 1] ^= 1;
        served.put("/engine", changed);

        assertThatThrownBy(() -> installer(newer).install(NOTHING)).isInstanceOf(InstallException.class)
                .hasMessageContaining("/engine").hasMessageContaining("checksum");

        assertThat(onDisk()).isEqualTo(before);
        assertThat(files("1").firstDamaged()).isEmpty();
    }

    @Test
    @Tag("SPEECH-17")
    void aLongerOrShorterArchiveIsNotAccepted() throws Exception {
        SpeechFiles files = files("1");
        served.put("/engine", Arrays.copyOf(engine, engine.length + 100_000));
        assertThatThrownBy(() -> installer(files).install(NOTHING)).isInstanceOf(InstallException.class)
                .hasMessageContaining("checksum");

        served.put("/engine", Arrays.copyOf(engine, engine.length - 1));
        assertThatThrownBy(() -> installer(files).install(NOTHING)).isInstanceOf(InstallException.class)
                .hasMessageContaining("checksum");
        assertThat(onDisk()).containsExactly("speech");
    }

    @Test
    @Tag("SPEECH-17")
    void aWrongOrMissingFileInAnArchiveIsNamedAndLeavesNothing() throws Exception {
        assertThatThrownBy(() -> installer(files("1", archive("/engine", engine, file("engine.so", "ENGINE"))))
                .install(NOTHING)).isInstanceOf(InstallException.class).hasMessageContaining("engine.so")
                .hasMessageContaining("checksum");
        // Only a link has this name in the archive of the engine.
        assertThatThrownBy(() -> installer(files("1", archive("/engine", engine, file("model.onnx", "model"))))
                .install(NOTHING)).isInstanceOf(InstallException.class).hasMessageContaining("does not contain model.onnx");
        assertThat(onDisk()).containsExactly("speech");
    }

    @Test
    @Tag("SPEECH-17")
    void aBrokenDownloadSaysWhichAndLeavesNothing() throws Exception {
        served.put("/broken", engine);
        assertThatThrownBy(() -> installer(files("1", archive("/broken", engine, file("engine.so", "engine"))))
                .install(NOTHING)).isInstanceOf(InstallException.class).hasMessageContaining("Could not download")
                .hasMessageContaining("/broken");
        assertThatThrownBy(() -> installer(files("1", archive("/missing", engine, file("engine.so", "engine"))))
                .install(NOTHING)).isInstanceOf(InstallException.class).hasMessageContaining("answered 404");
        assertThat(onDisk()).containsExactly("speech");
    }

    @Test
    @Timeout(20)
    @Tag("SPEECH-17")
    void aDownloadThatStallsWithoutBreakingOffFails() throws Exception {
        served.put("/silent", engine);
        SpeechFiles files = files("1", archive("/silent", engine, file("engine.so", "engine")));

        assertThatThrownBy(() -> new SpeechInstaller(files,
                address -> SpeechInstaller.get(address, Duration.ofSeconds(1))).install(NOTHING))
                .isInstanceOf(InstallException.class).hasMessageContaining("Could not download")
                .hasMessageContaining("/silent").hasMessageContaining("sent nothing for 1 seconds");

        assertThat(onDisk()).containsExactly("speech");
    }

    @Test
    @Tag("SPEECH-17")
    void followsARedirectButDownloadsOverHttpsOnly() throws Exception {
        SpeechFiles files = files("1", archive("/moved", engine, file("engine.so", "engine")));
        assertThatThrownBy(() -> new SpeechInstaller(files, SpeechInstaller::overHttps).install(NOTHING))
                .isInstanceOf(InstallException.class).hasMessageContaining("not https");
        assertThat(requests).hasValue(0);

        assertThat(installer(files).install(NOTHING)).isTrue();
        assertThat(files.firstDamaged()).isEmpty();
    }

    @Test
    @Tag("SPEECH-17")
    void removesWhatAKilledInstallationLeft() throws Exception {
        Path left = Files.createDirectories(data.resolve("speech/.installing-123"));
        Files.writeString(left.resolve("archive"), "half");

        installer(files("1")).install(NOTHING);

        assertThat(left).doesNotExist();
    }

    @Test
    @Tag("SPEECH-17")
    void refusesToRunNextToAnotherInstallation() throws Exception {
        SpeechFiles files = files("1");
        try (InstanceLock other = InstanceLock.acquire(files.root())) {
            assertThatThrownBy(() -> installer(files).install(NOTHING)).isInstanceOf(InstallException.class)
                    .hasMessage("Another installation of the recognizer is running");
        }
        assertThat(requests).hasValue(0);

        assertThat(installer(files).install(NOTHING)).isTrue();
    }
}
