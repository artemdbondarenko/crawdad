package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.Archive;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.FileSet;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.InstalledFile;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpeechFilesTest {

    @TempDir
    Path data;

    private SpeechFiles files;

    @BeforeEach
    void install() throws IOException {
        files = new SpeechFiles(data, set("2"));
        Files.createDirectories(files.folder());
        Files.writeString(files.folder().resolve("engine.so"), "engine");
        Files.writeString(files.folder().resolve("model.onnx"), "model");
    }

    private static FileSet set(String version) {
        return new FileSet(version, List.of(
                new Archive("the engine", URI.create("https://example.com/engine"), 1, "",
                        List.of(file("engine.so", "engine"))),
                new Archive("the model", URI.create("https://example.com/model"), 1, "",
                        List.of(file("model.onnx", "model")))));
    }

    private static InstalledFile file(String name, String content) {
        return new InstalledFile(name, content.length(),
                HexFormat.of().formatHex(SpeechFiles.sha256().digest(content.getBytes())));
    }

    @Test
    @Tag("SPEECH-18")
    void theRightFilesAreInstalledInAFolderWithAFullPath() throws Exception {
        assertThat(files.folder()).isEqualTo(data.toAbsolutePath().resolve("speech/2"));
        assertThat(files.installed()).isTrue();
        assertThat(files.firstDamaged()).isEmpty();
        assertThat(new SpeechFiles(Path.of("data"), set("2")).folder()).isAbsolute();
    }

    @Test
    @Tag("SPEECH-18")
    void anEmptyFolderAMissingFileAndAnotherSizeAreNotInstalled() throws Exception {
        SpeechFiles nothing = new SpeechFiles(data.resolve("other"), set("2"));
        assertThat(nothing.installed()).isFalse();
        assertThat(nothing.firstDamaged()).contains("engine.so");

        Files.writeString(files.folder().resolve("model.onnx"), "longer model");
        assertThat(files.installed()).isFalse();
        assertThat(files.firstDamaged()).contains("model.onnx");

        Files.delete(files.folder().resolve("model.onnx"));
        assertThat(files.installed()).isFalse();
        assertThat(files.firstDamaged()).contains("model.onnx");
    }

    @Test
    @Tag("SPEECH-18")
    void aReplacedFileOfTheSameSizeIsFoundByItsChecksumAndNamed() throws Exception {
        Files.writeString(files.folder().resolve("model.onnx"), "MODEL");

        // The quick check does not read the files.
        assertThat(files.installed()).isTrue();
        assertThat(files.firstDamaged()).contains("model.onnx");
    }

    @Test
    @Tag("SPEECH-18")
    void aLinkInPlaceOfAFileIsNotInstalled() throws Exception {
        Path elsewhere = Files.writeString(data.resolve("elsewhere"), "model");
        Files.delete(files.folder().resolve("model.onnx"));
        Files.createSymbolicLink(files.folder().resolve("model.onnx"), elsewhere);

        assertThat(files.installed()).isFalse();
    }

    @Test
    @Tag("SPEECH-19")
    void filesOfAnotherVersionAreNotInstalled() {
        assertThat(new SpeechFiles(data, set("3")).installed()).isFalse();
    }

    @Test
    @Tag("SPEECH-19")
    void theEngineIsOfferedForLinuxOnX86Only() {
        assertThat(SpeechFiles.supported("Linux", "amd64")).isTrue();
        assertThat(SpeechFiles.supported("Linux", "x86_64")).isTrue();
        assertThat(SpeechFiles.supported("Linux", "aarch64")).isFalse();
        assertThat(SpeechFiles.supported("Mac OS X", "x86_64")).isFalse();
        assertThat(SpeechFiles.supported("Windows 11", "amd64")).isFalse();
        assertThat(SpeechFiles.supported()).isEqualTo(
                SpeechFiles.supported(System.getProperty("os.name"), System.getProperty("os.arch")));
    }

    @Test
    @Tag("SPEECH-17")
    void theListNamesHttpsAddressesChecksumsAndEachFileOnce() {
        FileSet current = SpeechFiles.CURRENT;

        assertThat(current.archives()).allSatisfy(archive -> {
            assertThat(archive.address().getScheme()).isEqualTo("https");
            assertThat(archive.sha256()).matches("[0-9a-f]{64}");
            assertThat(archive.size()).isPositive();
        });
        assertThat(current.files()).allSatisfy(file -> {
            assertThat(file.name()).matches("[A-Za-z0-9][A-Za-z0-9.-]*").doesNotEndWith(".sh").doesNotEndWith(".py");
            assertThat(file.sha256()).matches("[0-9a-f]{64}");
            assertThat(file.size()).isPositive();
        });
        assertThat(current.files().map(InstalledFile::name)).doesNotHaveDuplicates();
    }
}
