package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.Archive;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.FileSet;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.InstalledFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallCommandTest {

    private static final URI ADDRESS = URI.create("https://example.com/engine.tar.bz2");
    private static final byte[] ENGINE = "engine".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path data;

    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
    private byte[] archive;
    private SpeechFiles files;

    @BeforeEach
    void pack() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new BZip2CompressorOutputStream(bytes))) {
            TarArchiveEntry entry = new TarArchiveEntry("lib/engine.so");
            entry.setSize(ENGINE.length);
            tar.putArchiveEntry(entry);
            tar.write(ENGINE);
            tar.closeArchiveEntry();
        }
        archive = bytes.toByteArray();
        files = new SpeechFiles(data, new FileSet("1", List.of(new Archive("the engine (MIT)", ADDRESS,
                archive.length, sha256(archive), List.of(new InstalledFile("engine.so", ENGINE.length,
                        sha256(ENGINE)))))));
    }

    private static String sha256(byte[] content) {
        return HexFormat.of().formatHex(SpeechFiles.sha256().digest(content));
    }

    private String said() {
        return outBytes.toString(StandardCharsets.UTF_8);
    }

    private String failed() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    @Tag("SPEECH-16")
    void saysWhatItDownloadsBeforeItDoes() {
        StringBuilder before = new StringBuilder();

        boolean done = InstallCommand.install(files, address -> {
            before.append(said());
            return new ByteArrayInputStream(archive);
        }, out, err);

        assertThat(done).isTrue();
        assertThat(before.toString()).contains("the engine (MIT), 0.0 MB").contains(ADDRESS.toString())
                .contains(data.resolve("speech").toString()).doesNotContain("ready");
        assertThat(said()).endsWith("Voice input is ready." + System.lineSeparator());
        assertThat(failed()).isEmpty();
    }

    @Test
    @Tag("SPEECH-16")
    void aServiceThatLooksAtTheSameFilesSeesThemWithoutARestart() {
        SpeechFiles ofTheService = new SpeechFiles(data, files.set());
        assertThat(ofTheService.installed()).isFalse();

        InstallCommand.install(files, address -> new ByteArrayInputStream(archive), out, err);

        assertThat(ofTheService.installed()).isTrue();
    }

    @Test
    @Tag("SPEECH-19")
    void saysThatEverythingIsInPlaceAndDownloadsNothing() {
        InstallCommand.install(files, address -> new ByteArrayInputStream(archive), out, err);
        outBytes.reset();

        boolean done = InstallCommand.install(files, address -> {
            throw new IOException("nothing may be downloaded");
        }, out, err);

        assertThat(done).isTrue();
        assertThat(said()).isEqualTo("Voice input is ready: everything is in place, nothing was downloaded."
                + System.lineSeparator());
    }

    @Test
    @Tag("SPEECH-17")
    @Tag("CMD-10")
    void saysInOneLineWhyItFailed() {
        archive[archive.length - 1] ^= 1;

        assertThat(InstallCommand.install(files, address -> new ByteArrayInputStream(archive), out, err)).isFalse();

        assertThat(failed()).isEqualTo("The checksum of " + ADDRESS + " is wrong: it is not the file Crawdad expects"
                + System.lineSeparator());
        assertThat(said()).doesNotContain("ready");
    }

    @Test
    @Tag("CMD-10")
    void aFolderThatCannotBeUsedIsSaidInOneLineToo() throws Exception {
        Files.writeString(data.resolve("speech"), "a file where the folder should be");

        assertThat(InstallCommand.install(files, address -> new ByteArrayInputStream(archive), out, err)).isFalse();

        assertThat(failed()).startsWith("crawdad speech install failed: ").hasLineCount(1);
    }

    @Test
    @Tag("SPEECH-19")
    void saysOnWhichSystemItIsOffered() {
        assertThat(InstallCommand.unsupported(err)).isFalse();

        assertThat(failed()).contains("Linux on x86-64").hasLineCount(1);
    }

    @Test
    @Tag("SPEECH-16")
    void namesTheLicensesOfWhatItReallyDownloads() {
        assertThat(SpeechFiles.CURRENT.archives()).extracting(Archive::contents)
                .satisfiesExactly(
                        engine -> assertThat(engine).contains("Apache-2.0").contains("MIT").contains("MPL-2.0"),
                        model -> assertThat(model).contains("MIT"));
    }
}
