package io.github.artemdbondarenko.crawdad.service.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the fake agent lists of the folder it works in, and when it refuses to. */
class FakeConfigurationTest {

    @TempDir
    Path temp;

    private Path folder;
    private Path outside;

    @BeforeEach
    void makeFolders() throws IOException {
        folder = Files.createDirectory(temp.toRealPath().resolve("project"));
        outside = Files.createDirectory(temp.toRealPath().resolve("elsewhere"));
    }

    @Test
    @Tag("FAKE-11")
    @Tag("ADAPTER-41")
    void aFolderWithoutItsFilesHasAnEmptyList() throws Exception {
        Files.writeString(folder.resolve("README.md"), "not mine");
        Files.createDirectory(folder.resolve("FAKE.md"));

        assertThat(list()).isEmpty();
    }

    @Test
    @Tag("FAKE-11")
    @Tag("ADAPTER-44")
    void listsTheHooksTheOtherLinesAndTheInstructions() throws Exception {
        write("fake-hooks.txt", "lint: ./lint.sh --all\n\ncolor=red\n  \n test : make: test\nsize=2\n");
        write("FAKE.md", "Be brief.\n");

        assertThat(list()).containsExactly(
                item("fake-hooks.txt", Kind.HOOK, "lint", "lint: ./lint.sh --all", null),
                item("fake-hooks.txt", Kind.HOOK, "test", " test : make: test", null),
                item("fake-hooks.txt", Kind.SETTINGS, null, "color=red\nsize=2\n", null),
                item("FAKE.md", Kind.INSTRUCTIONS, null, "Be brief.\n", "Be brief.\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"lint:./lint.sh", "lint: ", ": ./lint.sh", "lint"})
    @Tag("FAKE-11")
    void aLineThatIsNoHookIsStillListed(String line) throws Exception {
        write("fake-hooks.txt", line);

        assertThat(list()).containsExactly(item("fake-hooks.txt", Kind.SETTINGS, null, line + "\n", null));
    }

    @Test
    @Tag("ADAPTER-42")
    void everyChangeOfAByteChangesTheFingerprint() throws Exception {
        // Neither is UTF-8: decoded, both would be the same replacement character.
        for (String file : List.of("FAKE.md", "fake-hooks.txt")) {
            Files.write(folder.resolve(file), new byte[] {'a', ':', ' ', (byte) 0xFE});
            String before = list().getFirst().fingerprint();
            Files.write(folder.resolve(file), new byte[] {'a', ':', ' ', (byte) 0xFF});

            assertThat(list().getFirst().fingerprint()).as(file).isNotEqualTo(before);
            Files.delete(folder.resolve(file));
        }
    }

    @Test
    @Tag("ADAPTER-42")
    void aLinkGivesTheContentOfItsTargetAndWhereItLeads() throws Exception {
        Files.writeString(outside.resolve("notes.md"), "From outside.");
        Files.createSymbolicLink(folder.resolve("FAKE.md"), outside.resolve("notes.md"));
        write("hooks", "lint: ./lint.sh");
        Files.createSymbolicLink(folder.resolve("fake-hooks.txt"), Path.of("hooks"));

        assertThat(list()).containsExactly(
                new ConfigurationItem("fake-hooks.txt", Kind.HOOK, "lint", print("lint: ./lint.sh"), Link.INSIDE, true,
                        null),
                new ConfigurationItem("FAKE.md", Kind.INSTRUCTIONS, null, print("From outside."), Link.OUTSIDE, true,
                        "From outside."));
    }

    @Test
    @Tag("ADAPTER-42")
    void aFolderBehindALinkIsNotEnteredAndNotChecked() throws Exception {
        Files.createSymbolicLink(folder.resolve("FAKE.md"), outside);
        Files.createDirectory(folder.resolve("hooks"));
        Files.createSymbolicLink(folder.resolve("fake-hooks.txt"), Path.of("hooks"));

        assertThat(list()).containsExactly(
                new ConfigurationItem("fake-hooks.txt", Kind.HOOK, null, print(folder.resolve("hooks").toString()),
                        Link.INSIDE, false, null),
                new ConfigurationItem("FAKE.md", Kind.INSTRUCTIONS, null, print(outside.toString()), Link.OUTSIDE, false,
                        null));
    }

    @Test
    @Tag("ADAPTER-42")
    void aLinkThatLeadsNowhereGivesNothingAndALoopIsRefused() throws Exception {
        Files.createSymbolicLink(folder.resolve("FAKE.md"), outside.resolve("missing"));
        assertThat(list()).isEmpty();

        Files.createSymbolicLink(folder.resolve("fake-hooks.txt"), Path.of("fake-hooks.txt"));
        assertRefused("fake-hooks.txt in the working folder cannot be read");
    }

    @Test
    @Tag("ADAPTER-43")
    void aFileLargerThanOneMebibyteIsRefused() throws Exception {
        write("FAKE.md", "x".repeat(1024 * 1024));
        assertThat(list()).hasSize(1);

        write("FAKE.md", "x".repeat(1024 * 1024 + 1));
        assertRefused("FAKE.md in the working folder is larger than 1 MiB");
    }

    @Test
    @Tag("ADAPTER-43")
    void aFileThatCannotBeReadIsRefused() throws Exception {
        write("FAKE.md", "secret");
        Files.setPosixFilePermissions(folder.resolve("FAKE.md"), PosixFilePermissions.fromString("---------"));

        assertRefused("FAKE.md in the working folder cannot be read");
    }

    @Test
    @Tag("ADAPTER-43")
    void moreThanAThousandItemsAreRefused() throws Exception {
        write("fake-hooks.txt", "a: b\n".repeat(1000));
        assertThat(list()).hasSize(1000);

        write("FAKE.md", "one more");
        assertRefused("The configuration in the working folder has more than 1000 items");
    }

    private List<ConfigurationItem> list() throws RepositoryConfigurationException {
        return new FakeAgentAdapter(folder).repositoryConfiguration();
    }

    private void assertRefused(String why) {
        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class).hasMessage(why);
    }

    private void write(String file, String text) throws IOException {
        Files.writeString(folder.resolve(file), text);
    }

    private static ConfigurationItem item(String path, Kind kind, String name, String content, String text) {
        return new ConfigurationItem(path, kind, name, print(content), null, true, text);
    }

    private static String print(String content) {
        return ConfigurationItem.fingerprintOf(content.getBytes(StandardCharsets.UTF_8));
    }
}
