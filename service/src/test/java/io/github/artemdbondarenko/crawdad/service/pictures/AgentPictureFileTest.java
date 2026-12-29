package io.github.artemdbondarenko.crawdad.service.pictures;

import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.jpeg;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.png;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.webp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile.Content;
import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile.Outcome;
import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile.Problem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(20)
class AgentPictureFileTest {

    private static final byte[] PICTURE = png(40, 30);

    @TempDir
    Path temp;

    private Path working;
    private Path keys;
    private AgentPictureFile files;

    @BeforeEach
    void folders() throws IOException {
        working = Files.createDirectory(temp.resolve("work"));
        keys = Files.createDirectory(temp.resolve("keys"));
        files = new AgentPictureFile(List.of(keys, temp.resolve("not there")));
    }

    private Outcome read(String path) {
        return files.read(path, working);
    }

    private void assertShown(String path, byte[] content) {
        assertThat(read(path)).as(path).isInstanceOfSatisfying(Content.class, read -> {
            assertThat(read.bytes()).isEqualTo(content);
            assertThat(read.header()).isEqualTo(PictureHeader.read(content).orElseThrow());
        });
    }

    @ParameterizedTest
    @CsvSource({
        "/tmp/a.png, /tmp/a.png",
        "a.png, a.png",
        "../a.png, ../a.png",
        "file:///tmp/a.png, /tmp/a.png",
        "a%20b.png, a b.png",
        "%D0%BA.png, \u043a.png",
        "%2fa%2Fb, /a/b",
        "100%.png, 100%.png",
        "a%2, a%2",
        "a%zz, a%zz",
        "%2520, %20",
        "shot\\(1.png, shot(1.png",
        "a\\b.png, a\\b.png",
        "a\\\\(b, a\\(b",
        "./a:b.png, ./a:b.png",
        "file%3A//x, file://x"
    })
    @Tag("PIC-22")
    void aDestinationNamesAPath(String source, String path) {
        assertThat(AgentPictureFile.pathOf(source)).contains(path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "//server/a.png", "#part", "https://example.com/a.png", "HTTP://example.com/a.png",
        "data:image/png;base64,AAAA", "file://server/a.png", "file:a.png", "file:", "javascript:x", "C:\\a.png",
        "\\#part", "https\\://example.com/a.png", "file:////server/a.png"})
    @Tag("PIC-22")
    void aDestinationMayNameNoFile(String source) {
        assertThat(AgentPictureFile.pathOf(source)).isEmpty();
    }

    @Test
    @Tag("PIC-22")
    @Tag("PIC-23")
    void aPictureIsReadWhateverItsName() throws IOException {
        Files.write(working.resolve("photo.txt"), PICTURE);
        Files.write(working.resolve("a b \u043a.png"), jpeg(3, 4, new byte[0]));
        Files.write(temp.resolve("c.png"), webp("VP8X", 10, 10));

        assertShown("photo.txt", PICTURE);
        assertShown(working.resolve("photo.txt").toString(), PICTURE);
        assertShown("a b \u043a.png", Files.readAllBytes(working.resolve("a b \u043a.png")));
        assertShown("../c.png", Files.readAllBytes(temp.resolve("c.png")));
    }

    @Test
    @Tag("PIC-23")
    void aLinkToAPictureIsFollowed() throws IOException {
        Path elsewhere = Files.createDirectories(temp.resolve("deep/er"));
        Files.write(temp.resolve("deep/a.png"), PICTURE);
        Files.createSymbolicLink(working.resolve("link.png"), temp.resolve("deep/a.png"));
        Files.createSymbolicLink(working.resolve("folder"), elsewhere);

        assertShown("link.png", PICTURE);
        // The folder above the one the link leads to, not above the link.
        assertShown("folder/../a.png", PICTURE);
    }

    @Test
    @Tag("PIC-23")
    @Tag("PIC-24")
    void nothingIsReadFromAClosedFolder() throws IOException {
        Path key = Files.write(Files.createDirectory(keys.resolve("Default")).resolve("a.png"), PICTURE);
        Files.createSymbolicLink(working.resolve("link.png"), key);
        Files.createSymbolicLink(working.resolve("folder"), keys);
        Files.createSymbolicLink(working.resolve("second"), working.resolve("folder"));
        Files.createSymbolicLink(working.resolve("within"), keys.resolve("Default"));

        for (String path : List.of(key.toString(), "../keys/Default/a.png", "link.png", "folder/Default/a.png",
                "second/Default/a.png", "within/../Default/a.png",
                working + "/.././keys//Default/a.png")) {
            assertThat(read(path)).as(path).isEqualTo(Problem.MISSING);
        }
    }

    @Test
    @Tag("PIC-23")
    void aClosedFolderMayBeALinkOrBeUnderOne() throws IOException {
        Path real = Files.createDirectories(temp.resolve("disk/browser"));
        Files.write(real.resolve("a.png"), PICTURE);
        Files.createSymbolicLink(temp.resolve("config"), temp.resolve("disk"));
        Files.createSymbolicLink(temp.resolve("profile"), real);

        for (Path closed : List.of(temp.resolve("config/browser"), temp.resolve("profile"))) {
            files = new AgentPictureFile(List.of(closed));

            assertThat(read(real.resolve("a.png").toString())).isEqualTo(Problem.MISSING);
            assertThat(read(closed.resolve("a.png").toString())).isEqualTo(Problem.MISSING);
        }
    }

    @Test
    @Tag("PIC-23")
    void aFolderWithALongerNameIsNotClosed() throws IOException {
        Files.write(Files.createDirectory(temp.resolve("keys2")).resolve("a.png"), PICTURE);

        assertShown("../keys2/a.png", PICTURE);
    }

    @Test
    @Tag("PIC-23")
    @Tag("PIC-24")
    void whatIsNoRegularFileIsMissingAndIsNotWaitedFor() throws Exception {
        assertThat(new ProcessBuilder("mkfifo", working.resolve("pipe").toString()).start().waitFor()).isZero();
        Files.createSymbolicLink(working.resolve("to-pipe"), working.resolve("pipe"));
        Files.createSymbolicLink(working.resolve("nowhere"), working.resolve("gone.png"));
        Files.createSymbolicLink(working.resolve("loop"), working.resolve("loop"));
        Files.write(working.resolve("a.png"), PICTURE);

        for (String path : List.of("pipe", "to-pipe", "/dev/zero", "/dev/stdin", ".", "", "gone.png", "nowhere", "loop",
                "a.png/", "a.png/b", "a.png\0", "x".repeat(300), "x/".repeat(3000))) {
            assertThat(read(path)).as(path).isEqualTo(Problem.MISSING);
        }
    }

    /** Behind such a link a closed folder can have another path, as in the container of another program. */
    @Test
    @Tag("PIC-23")
    void aLinkOfTheSystemToTheFilesOfAProcessIsNotFollowed() throws IOException {
        Path file = Files.write(working.resolve("a.png"), PICTURE);
        Files.createSymbolicLink(working.resolve("root"), Path.of("/proc/self/root"));

        assertThat(read("/proc/self/root" + file)).isEqualTo(Problem.MISSING);
        assertThat(read("root" + file)).isEqualTo(Problem.MISSING);
        assertShown(file.toString(), PICTURE);
    }

    @Test
    @Tag("PIC-23")
    void aFileThatAnotherProgramHoldsIsNotWaitedFor() throws Exception {
        Files.write(working.resolve("a.png"), PICTURE);
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/python3")));
        Process holder = new ProcessBuilder("/usr/bin/python3", "-I", "-c", """
                import fcntl, signal, sys, time
                signal.signal(signal.SIGIO, signal.SIG_IGN)
                file = open(sys.argv[1], "r+b")
                fcntl.fcntl(file, fcntl.F_SETLEASE, fcntl.F_WRLCK)
                print("held", flush=True)
                time.sleep(60)
                """, working.resolve("a.png").toString()).start();
        try {
            assertThat(holder.inputReader().readLine()).isEqualTo("held");
            long start = System.nanoTime();

            assertThat(read("a.png")).isEqualTo(Problem.MISSING);

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        } finally {
            holder.destroyForcibly().waitFor();
        }
        assertShown("a.png", PICTURE);
    }

    @Test
    @Tag("PIC-24")
    void aFileThatMayNotBeReadIsMissing() throws IOException {
        Path file = Files.write(working.resolve("a.png"), PICTURE);
        assertThat(file.toFile().setReadable(false)).isTrue();

        // The administrator reads every file.
        if (!Files.isReadable(file)) {
            assertThat(read("a.png")).isEqualTo(Problem.MISSING);
        }
    }

    static Stream<byte[]> others() {
        return Stream.of(new byte[0], "text".getBytes(), "<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(),
                "GIF89a\1\0\1\0".getBytes(), Arrays.copyOf(PICTURE, 12));
    }

    @ParameterizedTest
    @MethodSource("others")
    @Tag("PIC-24")
    void anotherContentIsUnsupportedWhateverItsNameAndSize(byte[] content) throws IOException {
        Files.write(working.resolve("fake.png"), content);
        assertThat(read("fake.png")).isEqualTo(Problem.UNSUPPORTED);

        Files.write(working.resolve("fake.png"), new byte[PictureStore.MAX_BYTES + 1]);
        assertThat(read("fake.png")).isEqualTo(Problem.UNSUPPORTED);
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-24")
    void aPictureIsReadUpToTheLimits() throws IOException {
        Files.write(working.resolve("a.png"), Arrays.copyOf(png(3840, 3840), PictureStore.MAX_BYTES));
        Files.write(working.resolve("long.png"), Arrays.copyOf(PICTURE, PictureStore.MAX_BYTES + 1));
        Files.write(working.resolve("wide.png"), png(3841, 1));
        Files.write(working.resolve("high.png"), png(1, 3841));

        assertThat(read("a.png")).isInstanceOf(Content.class);
        assertThat(read("long.png")).isEqualTo(Problem.TOO_LARGE);
        assertThat(read("wide.png")).isEqualTo(Problem.TOO_LARGE);
        assertThat(read("high.png")).isEqualTo(Problem.TOO_LARGE);
    }

    @Test
    void noFileStaysOpen() throws IOException {
        Files.write(working.resolve("a.png"), PICTURE);
        for (int i = 0; i < 50; i++) {
            read("a.png");
            read(".");
            read(keys.toString());
        }

        try (Stream<Path> open = Files.list(Path.of("/proc/self/fd"))) {
            assertThat(open.filter(descriptor -> leadsTo(descriptor, temp))).isEmpty();
        }
    }

    private static boolean leadsTo(Path descriptor, Path folder) {
        try {
            return Files.readSymbolicLink(descriptor).startsWith(folder);
        } catch (IOException e) {
            // Closed meanwhile.
            return false;
        }
    }
}
