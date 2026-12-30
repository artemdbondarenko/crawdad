package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.artemdbondarenko.crawdad.service.changes.FolderFiles.Content;
import io.github.artemdbondarenko.crawdad.service.changes.FolderFiles.Found;
import io.github.artemdbondarenko.crawdad.service.changes.FolderFiles.Link;
import io.github.artemdbondarenko.crawdad.service.changes.FolderFiles.Nothing;
import io.github.artemdbondarenko.crawdad.service.changes.FolderFiles.TooLarge;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("CHG-5")
@Timeout(20)
class FolderFilesTest {

    private static final int LIMIT = 100_000;

    @TempDir
    Path temp;

    private Path folder;
    private Path secret;
    private FolderFiles files;

    @BeforeEach
    void folders() throws IOException {
        Path real = temp.toRealPath();
        folder = Files.createDirectories(real.resolve("work/sub")).getParent();
        secret = Files.writeString(real.resolve("secret"), "secret");
        files = FolderFiles.open(folder);
    }

    @AfterEach
    void close() throws IOException {
        files.close();
    }

    private Found read(String path) {
        return files.read(path.getBytes(StandardCharsets.UTF_8), LIMIT);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void readsAFileWithWhatTheSystemKnowsAboutIt() throws IOException {
        Path file = Files.writeString(folder.resolve("sub/a.sh"), "one\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2020-01-02T03:04:05Z")));

        assertThat(read("sub/a.sh")).isInstanceOfSatisfying(Content.class, found -> {
            assertThat(found.bytes()).isEqualTo(bytes("one\n"));
            assertThat(found.status().size()).isEqualTo(4);
            assertThat(found.status().isExecutable()).isTrue();
            // The time of the status cannot be set back.
            assertThat(found.status().changed()).isAfter("2026-01-01T00:00:00Z");
            assertThat(attribute(file, "unix:ino")).isEqualTo(found.status().inode());
        });
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        assertThat(((Content) read("sub/a.sh")).status().isExecutable()).isFalse();
    }

    private static Object attribute(Path file, String name) {
        try {
            return Files.getAttribute(file, name);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aLinkIsItsTargetAndIsNotFollowed() throws IOException {
        Files.createSymbolicLink(folder.resolve("out"), secret);
        assertThat(read("out")).isInstanceOfSatisfying(Link.class,
                found -> assertThat(found.target()).isEqualTo(bytes(secret.toString())));
    }

    @Test
    void nothingIsReadThroughALinkInThePath() throws IOException {
        Files.createSymbolicLink(folder.resolve("up"), secret.getParent());
        Files.writeString(folder.resolve("sub/a"), "one");
        Files.createSymbolicLink(folder.resolve("inside"), folder.resolve("sub"));
        assertThat(read("up/secret")).isEqualTo(Nothing.MISSING);
        assertThat(read("inside/a")).isEqualTo(Nothing.MISSING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../secret", "sub/../../secret"})
    void aPathDoesNotLeaveTheFolder(String path) {
        assertThat(read(path)).isEqualTo(Nothing.NOT_READ);
        assertThat(files.read(bytes(secret.toString()), LIMIT)).isEqualTo(Nothing.NOT_READ);
    }

    @Test
    void tellsWhatIsMissingFromWhatIsNoFile() throws Exception {
        Files.writeString(folder.resolve("a"), "one");
        assertThat(read("none")).isEqualTo(Nothing.MISSING);
        assertThat(read("a/below")).isEqualTo(Nothing.MISSING);
        assertThat(read("a\0b")).isEqualTo(Nothing.MISSING);
        assertThat(read("sub")).isEqualTo(Nothing.NOT_A_FILE);
        // Opening a pipe to read it would wait for a writer.
        assertThat(new ProcessBuilder("mkfifo", folder.resolve("pipe").toString()).start().waitFor()).isZero();
        assertThat(read("pipe")).isEqualTo(Nothing.NOT_A_FILE);
    }

    @Test
    void aFileThatCannotBeOpenedIsNotMissing() throws IOException {
        assumeTrue(NativeFiles.user() != 0, "root opens every file");
        Path file = Files.writeString(folder.resolve("sub/a"), "one");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assertThat(read("sub/a")).isEqualTo(Nothing.NOT_READ);
        Files.setPosixFilePermissions(file.getParent(), PosixFilePermissions.fromString("---------"));
        try {
            assertThat(read("sub/a")).isEqualTo(Nothing.NOT_READ);
        } finally {
            Files.setPosixFilePermissions(file.getParent(), PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void aFileIsReadUpToTheLimit() throws IOException {
        Files.write(folder.resolve("full"), new byte[LIMIT]);
        Files.write(folder.resolve("over"), new byte[LIMIT + 1]);
        assertThat(read("full")).isInstanceOfSatisfying(Content.class,
                found -> assertThat(found.bytes()).hasSize(LIMIT));
        assertThat(read("over")).isInstanceOfSatisfying(TooLarge.class,
                found -> assertThat(found.status().size()).isEqualTo(LIMIT + 1));
    }

    @Test
    void aFileThatHasMoreThanItsSizeIsNotCutSilently() throws IOException {
        // The system tells the size 0 for this file, as a file would that grows after its size was asked.
        try (FolderFiles process = FolderFiles.open(Path.of("/proc", String.valueOf(ProcessHandle.current().pid())))) {
            assertThat(process.read(bytes("status"), 10)).isInstanceOf(TooLarge.class);
        }
    }

    @Test
    void aNameNeedNotBeText() throws Exception {
        assertThat(new ProcessBuilder("sh", "-c", "printf one > \"$(printf 'b\\377')\"").directory(folder.toFile())
                .start().waitFor()).isZero();
        assertThat(files.read(new byte[] {'b', (byte) 0xff}, LIMIT)).isInstanceOfSatisfying(Content.class,
                found -> assertThat(found.bytes()).isEqualTo(bytes("one")));
    }

    @Test
    void aFileSwappedForALinkNeverGivesWhatIsBehindIt() throws Exception {
        Path name = folder.resolve("a");
        Path file = Files.writeString(folder.resolve("file"), "mine");
        Files.copy(file, name);
        AtomicBoolean done = new AtomicBoolean();
        Thread swaps = Thread.ofPlatform().start(() -> {
            try {
                while (!done.get()) {
                    Path link = Files.createSymbolicLink(folder.resolve("next"), secret);
                    Files.move(link, name, StandardCopyOption.ATOMIC_MOVE);
                    Files.copy(file, folder.resolve("next"));
                    Files.move(folder.resolve("next"), name, StandardCopyOption.ATOMIC_MOVE);
                }
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        try {
            int links = 0;
            for (int i = 0; i < 5_000; i++) {
                switch (read("a")) {
                    case Content found -> assertThat(found.bytes()).isEqualTo(bytes("mine"));
                    case Link found -> links++;
                    case TooLarge found -> throw new AssertionError(found);
                    case Nothing found -> assertThat(found).isEqualTo(Nothing.NOT_READ);
                }
            }
            assertThat(links).isPositive();
        } finally {
            done.set(true);
            swaps.join();
        }
    }

    @Test
    void theFolderItselfIsAFolderAndNoLink() throws IOException {
        Path link = Files.createSymbolicLink(folder.resolveSibling("link"), folder);
        assertThatIOException().isThrownBy(() -> FolderFiles.open(link));
        assertThatIOException().isThrownBy(() -> FolderFiles.open(secret));
    }
}
