package io.github.artemdbondarenko.crawdad.service.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StartFootprintTest {

    @TempDir
    Path temp;

    private static void refuse(StartFootprint footprint) {
        footprint.deleteAddedFiles();
        footprint.deleteAddedDirectories();
    }

    private Path installRecognizer() throws IOException {
        Path folder = Files.createDirectories(temp.resolve("data/speech/.installing-1"));
        return Files.writeString(folder.resolve("archive"), "half of it");
    }

    @Test
    @Tag("START-2")
    @Tag("SPEECH-16")
    void aRefusedStartLeavesTheRecognizerThatIsInstalledMeanwhile() throws Exception {
        DataDirectory data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        StartFootprint footprint = StartFootprint.of(data).orElseThrow();

        Path downloading = installRecognizer();
        Path created = Files.writeString(data.data().resolve("devices.json"), "{}");
        Path nested = Files.writeString(Files.createDirectories(data.data().resolve("tls")).resolve("ca.pem"), "");
        refuse(footprint);

        assertThat(downloading).hasContent("half of it");
        assertThat(created).doesNotExist();
        assertThat(nested.getParent()).doesNotExist();
    }

    @Test
    @Tag("START-2")
    @Tag("SPEECH-16")
    void theRecognizerIsLeftInADataDirectoryThatIsALinkToo() throws Exception {
        Path real = Files.createDirectory(temp.resolve("real"));
        Files.createSymbolicLink(temp.resolve("data"), real);
        DataDirectory data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        StartFootprint footprint = StartFootprint.of(data).orElseThrow();

        Path downloading = installRecognizer();
        Files.writeString(real.resolve("devices.json"), "{}");
        refuse(footprint);

        assertThat(downloading).exists();
        assertThat(real.resolve("devices.json")).doesNotExist();
    }
}
