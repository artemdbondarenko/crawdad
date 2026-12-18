package io.github.artemdbondarenko.crawdad.service.mode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NewChatModeStoreTest {

    private static final Path PROJECT = Path.of("/src/a");
    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");
    private static final ChosenMode SANDBOX = new ChosenMode("sandbox", "d1", AT);
    private static final ChosenMode ASK = new ChosenMode("ask", null, AT.plusSeconds(1));

    @TempDir
    Path temp;

    private DataDirectory directory;
    private Path file;

    @BeforeEach
    void makeDirectory() {
        directory = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        file = directory.data().resolve("new-chat-modes.json");
    }

    @Test
    @Tag("SES-34")
    void aModeBelongsToItsAdapterAndFolderAndSurvivesARestart() throws IOException {
        NewChatModeStore store = NewChatModeStore.in(directory);
        assertThat(store.find("fake", PROJECT)).isEmpty();
        assertThat(file).doesNotExist();

        store.set("fake", PROJECT, SANDBOX);
        store.set("fake", Path.of("/src/b"), ASK);
        store.set("codex", PROJECT, ASK);

        for (NewChatModeStore read : new NewChatModeStore[] {store, NewChatModeStore.in(directory)}) {
            assertThat(read.find("fake", PROJECT)).contains(SANDBOX);
            assertThat(read.find("fake", Path.of("/src/b"))).contains(ASK);
            assertThat(read.find("codex", PROJECT)).contains(ASK);
            assertThat(read.find("codex", Path.of("/src/b"))).isEmpty();
        }
    }

    @Test
    @Tag("SES-34")
    @Tag("FILE-4")
    void aNewModeReplacesTheOldOneInAPrivateFile() throws IOException {
        NewChatModeStore store = NewChatModeStore.in(directory);
        store.set("fake", PROJECT, ASK);
        store.set("fake", PROJECT, SANDBOX);

        assertThat(file).hasContent("{\"version\":1,\"modes\":[{\"adapter\":\"fake\",\"workdir\":\"/src/a\","
                + "\"mode\":{\"id\":\"sandbox\",\"device\":\"d1\",\"at\":\"2026-12-12T10:00:00Z\"}}]}");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "", "null", "[]", "{}", "{\"version\":2,\"modes\":[]}", "{\"version\":1}",
        "{\"version\":1,\"modes\":[null]}",
        "{\"version\":1,\"modes\":[{\"adapter\":\"fake\",\"workdir\":\"/src/a\"}]}"})
    @Tag("SES-34")
    void aFileThatCannotBeUsedCountsAsMissingAndIsReplaced(String content) throws IOException {
        Files.createDirectories(directory.data());
        Files.writeString(file, content);

        NewChatModeStore store = NewChatModeStore.in(directory);
        assertThat(store.find("fake", PROJECT)).isEmpty();

        store.set("fake", PROJECT, SANDBOX);
        assertThat(NewChatModeStore.in(directory).find("fake", PROJECT)).contains(SANDBOX);
    }

    @Test
    @Tag("SES-34")
    void aModeThatCannotBeSavedIsNotSet() throws IOException {
        NewChatModeStore store = NewChatModeStore.in(directory);
        store.set("fake", PROJECT, ASK);
        Files.delete(file);
        // A folder in the place of the file: it cannot be replaced, also by root.
        Files.createDirectories(file.resolve("in-the-way"));

        assertThatThrownBy(() -> store.set("fake", PROJECT, SANDBOX)).isInstanceOf(IOException.class);
        assertThat(store.find("fake", PROJECT)).contains(ASK);
        assertThat(NewChatModeStore.in(directory).find("fake", PROJECT)).isEmpty();
    }
}
