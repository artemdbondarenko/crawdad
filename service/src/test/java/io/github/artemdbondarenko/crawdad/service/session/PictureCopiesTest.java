package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Attempt;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Copied;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PictureCopiesTest {

    private static final String CHAT = "00000000-0000-4000-8000-000000000001";
    private static final Copied MISSING = Copied.not(PictureProblem.MISSING);

    @TempDir
    Path temp;

    private final AgentPictureFile files = new AgentPictureFile(List.of());
    private final BlockingQueue<Copied> told = new LinkedBlockingQueue<>();
    private final List<Duration> delays = new CopyOnWriteArrayList<>();
    private final List<Runnable> timeouts = new CopyOnWriteArrayList<>();
    /** Holds every read back until it is let go. */
    private final CountDownLatch disk = new CountDownLatch(1);
    private DataDirectory data;
    private PictureStore pictures;

    @BeforeEach
    void start() throws IOException {
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        pictures = PictureStore.in(data, Set.of(CHAT));
        Files.write(temp.resolve("shot.png"), PictureFiles.png(40, 30));
    }

    @AfterEach
    void letGo() throws InterruptedException {
        disk.countDown();
        for (Thread reader : reading()) {
            reader.join(Duration.ofSeconds(5));
        }
    }

    private static List<Thread> reading() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("crawdad-picture")).toList();
    }

    private PictureCopies copies(PictureCopies.Files reader) {
        return new PictureCopies(reader, pictures, (delay, task) -> {
            delays.add(delay);
            timeouts.add(task);
        });
    }

    private AgentPictureFile.Outcome readSlowly(String path, Path folder) {
        try {
            disk.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return files.read(path, folder);
    }

    private List<Path> kept() throws IOException {
        Path folder = data.data().resolve("pictures").resolve(CHAT).resolve("agent");
        if (!Files.exists(folder)) {
            return List.of();
        }
        try (Stream<Path> found = Files.list(folder)) {
            return found.toList();
        }
    }

    private Copied outcome() throws InterruptedException {
        return told.poll(5, TimeUnit.SECONDS);
    }

    @Test
    @Tag("PIC-22")
    @Tag("PIC-24")
    void aFileIsCopiedIntoTheChatFromTheFolderOrHasAReason() throws Exception {
        Files.writeString(temp.resolve("notes.png"), "text");
        Files.write(temp.resolve("huge.png"), PictureFiles.png(5000, 30));
        PictureCopies copies = copies(files::read);

        copies.copy(CHAT, "shot.png", temp, told::add);
        Picture picture = outcome().picture();
        assertThat(picture).returns("image/png", Picture::type).returns(40, Picture::width)
                .returns(30, Picture::height);
        for (String path : List.of("nothing.png", "notes.png", "huge.png")) {
            copies.copy(CHAT, path, temp, told::add);
            assertThat(outcome().problem()).isEqualTo(switch (path) {
                case "nothing.png" -> PictureProblem.MISSING;
                case "notes.png" -> PictureProblem.UNSUPPORTED;
                default -> PictureProblem.TOO_LARGE;
            });
        }

        assertThat(kept()).singleElement().satisfies(file -> {
            assertThat(file).hasFileName(picture.id()).hasBinaryContent(PictureFiles.png(40, 30));
        });
        // The time is over by now for all of them, and changes nothing.
        timeouts.forEach(Runnable::run);
        assertThat(told).isEmpty();
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-25")
    void aFileThatIsNotReadInFiveSecondsIsMissingAndIsNotKeptLater() throws Exception {
        CountDownLatch read = new CountDownLatch(1);
        PictureCopies copies = copies((path, folder) -> {
            AgentPictureFile.Outcome content = readSlowly(path, folder);
            read.countDown();
            return content;
        });

        copies.copy(CHAT, "shot.png", temp, told::add);
        assertThat(delays).containsExactly(Duration.ofSeconds(5));
        assertThat(told).isEmpty();
        timeouts.getFirst().run();
        assertThat(outcome()).isEqualTo(MISSING);

        disk.countDown();
        assertThat(read.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(told.poll(100, TimeUnit.MILLISECONDS)).isNull();
        assertThat(kept()).isEmpty();
    }

    @Test
    @Tag("PIC-25")
    void nothingIsToldOfACopyThatWasGivenUp() throws Exception {
        Attempt attempt = copies(this::readSlowly).copy(CHAT, "shot.png", temp, told::add);

        attempt.giveUp();
        disk.countDown();
        timeouts.getFirst().run();

        assertThat(told.poll(100, TimeUnit.MILLISECONDS)).isNull();
        assertThat(kept()).isEmpty();
    }

    @Test
    @Tag("PIC-25")
    void aDiskThatDoesNotAnswerHoldsOnlySoManyThreads() throws Exception {
        PictureCopies copies = copies(this::readSlowly);
        BlockingQueue<Copied> held = new LinkedBlockingQueue<>();
        for (int read = 0; read < PictureCopies.MAX_READS; read++) {
            copies.copy(CHAT, "nothing.png", temp, held::add);
        }

        copies.copy(CHAT, "shot.png", temp, told::add);

        assertThat(outcome()).isEqualTo(MISSING);
        assertThat(held).isEmpty();
        // Once the disk answers, files are read again.
        disk.countDown();
        for (int read = 0; read < PictureCopies.MAX_READS; read++) {
            assertThat(held.poll(5, TimeUnit.SECONDS)).isEqualTo(MISSING);
        }
        copies.copy(CHAT, "shot.png", temp, told::add);
        assertThat(outcome().picture()).isNotNull();
    }

    @Test
    @Tag("PIC-24")
    @Tag("PIC-25")
    void aPictureThatCannotBeKeptHasNoSpaceAndALateOneCanBeDropped() throws Exception {
        PictureCopies copies = copies(files::read);
        copies.copy(CHAT, "shot.png", temp, told::add);
        copies.drop(CHAT, outcome().picture());
        assertThat(kept()).isEmpty();

        Path folder = data.data().resolve("pictures").resolve(CHAT).resolve("agent");
        Files.delete(folder);
        Files.createFile(folder);
        copies.copy(CHAT, "shot.png", temp, told::add);

        assertThat(outcome()).isEqualTo(Copied.not(PictureProblem.NO_SPACE));
    }
}
