package io.github.artemdbondarenko.crawdad.service.pictures;

import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Attached;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Held;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Opened;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Place;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Refusal;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.RefusedException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PictureStoreTest {

    private static final String CHAT = "3f2b9c1e-0000-4000-8000-000000000001";
    private static final String OTHER_CHAT = "3f2b9c1e-0000-4000-8000-000000000002";
    private static final byte[] PICTURE = png(40, 30);
    private static final PictureHeader HEADER = new PictureHeader("image/png", 40, 30);

    @TempDir
    Path temp;

    private final List<Runnable> terms = new ArrayList<>();
    private final TestDisk disk = new TestDisk();
    private Path directory;
    private PictureStore store;

    /** A disk that can fail, be full, or do something while a file is written. */
    private static final class TestDisk implements PictureStore.Disk {

        private boolean fails;
        private long free = Long.MAX_VALUE;
        private Runnable meanwhile = () -> {};

        @Override
        public void write(Path file, byte[] content) throws IOException {
            PictureStore.Disk.REAL.write(file, content);
            meanwhile.run();
            if (fails) {
                throw new IOException("no more");
            }
        }

        @Override
        public long free(Path directory) {
            return free;
        }
    }

    @BeforeEach
    void open() throws IOException {
        directory = temp.resolve("pictures");
        store = open(10_000, Set.of());
    }

    private PictureStore open(long limit, Set<String> chats) throws IOException {
        return PictureStore.open(directory, chats, limit, (task, delay) -> {
            assertThat(delay).isEqualTo(Duration.ofMinutes(10));
            terms.add(task);
        }, disk);
    }

    private static String id(int number) {
        return String.format("%032x", number);
    }

    private void keep(String device, int number) throws Exception {
        Place place = store.reserve(device, id(number), PICTURE.length);
        assertThat(store.keep(place, HEADER, PICTURE)).isTrue();
        store.release(place);
    }

    /** Puts the pictures into the chat as a message that need not wait does. */
    private Optional<List<Attached>> attach(String device, List<String> ids, String chat) throws IOException {
        Optional<Held> held = store.hold(device, ids);
        if (held.isEmpty()) {
            return Optional.empty();
        }
        try {
            return store.attach(held.get(), chat);
        } finally {
            store.release(held.get());
        }
    }

    private Path fresh(int number) {
        return directory.resolve("new").resolve(id(number));
    }

    private Path inChat(int number) {
        return directory.resolve(CHAT).resolve(id(number));
    }

    private void assertRefused(String device, int number, long bytes, Refusal refusal) {
        assertThatThrownBy(() -> store.reserve(device, id(number), bytes)).isInstanceOfSatisfying(
                RefusedException.class, refused -> assertThat(refused.refusal()).isEqualTo(refusal));
    }

    @Test
    @Tag("PIC-16")
    @Tag("PIC-15")
    void aPictureOfAChatIsReadAsItWasSent() throws Exception {
        keep("laptop", 1);
        keep("laptop", 2);

        assertThat(attach("laptop", List.of(id(2), id(1)), CHAT))
                .contains(List.of(new Attached(id(2), HEADER), new Attached(id(1), HEADER)));

        Opened opened = store.read(CHAT, id(1)).orElseThrow();
        try (var content = Channels.newInputStream(opened.content())) {
            assertThat(content.readAllBytes()).isEqualTo(PICTURE);
        }
        assertThat(opened.type()).isEqualTo("image/png");
        assertThat(opened.bytes()).isEqualTo(PICTURE.length);
        assertThat(fresh(1)).doesNotExist();
        assertThat(store.read(OTHER_CHAT, id(1))).isEmpty();
        assertThat(store.read(CHAT, id(3))).isEmpty();
    }

    @Test
    @Tag("FILE-3")
    @Tag("FILE-4")
    void onlyTheOwnerOfTheServiceCanReadTheFiles() throws Exception {
        keep("laptop", 1);
        keep("laptop", 2);
        attach("laptop", List.of(id(1)), CHAT);

        for (Path folder : List.of(directory, directory.resolve("new"), directory.resolve(CHAT))) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder))).isEqualTo("rwx------");
        }
        for (Path file : List.of(inChat(1), fresh(2))) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        }
    }

    @Test
    @Tag("PIC-15")
    void neitherAPictureWithoutAMessageNorAPathIsRead() throws Exception {
        keep("laptop", 1);

        assertThat(store.read("new", id(1))).isEmpty();
        assertThat(store.read(CHAT, id(1))).isEmpty();
        assertThat(store.read(CHAT, "../new/" + id(1))).isEmpty();
        assertThat(store.read("..", id(1))).isEmpty();
    }

    @Test
    @Tag("PIC-12")
    void anIdIsTakenOnce() throws Exception {
        Place sending = store.reserve("laptop", id(1), PICTURE.length);
        assertRefused("phone", 1, 5, Refusal.EXISTS);
        assertThat(store.keep(sending, HEADER, PICTURE)).isTrue();

        assertRefused("laptop", 1, 5, Refusal.EXISTS);
        assertThat(fresh(1)).hasBinaryContent(PICTURE);
        assertThatThrownBy(() -> store.reserve("laptop", "../x", 5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("PIC-12")
    void aPictureOfAChatIsNotReplacedByAnotherWithItsId() throws Exception {
        keep("laptop", 1);
        attach("laptop", List.of(id(1)), CHAT);
        byte[] another = png(41, 30);
        Place place = store.reserve("phone", id(1), another.length);
        store.keep(place, new PictureHeader("image/png", 41, 30), another);

        assertThat(attach("phone", List.of(id(1)), CHAT)).isEmpty();

        assertThat(inChat(1)).hasBinaryContent(PICTURE);
    }

    @Test
    @Tag("PIC-13")
    void onlyTheDeviceThatSentAPictureCanNameItAndOnce() throws Exception {
        keep("laptop", 1);
        keep("phone", 2);
        store.reserve("laptop", id(3), 5);

        assertThat(attach("laptop", List.of(id(1), id(2)), CHAT)).isEmpty();
        assertThat(attach("laptop", List.of(id(1), id(1)), CHAT)).isEmpty();
        assertThat(attach("laptop", List.of(id(1), id(3)), CHAT)).isEmpty();
        assertThat(attach("laptop", List.of(id(1), id(4)), CHAT)).isEmpty();
        assertThat(directory.resolve(CHAT)).doesNotExist();

        assertThat(attach("laptop", List.of(id(1)), CHAT)).isPresent();
        assertThat(attach("laptop", List.of(id(1)), OTHER_CHAT)).isEmpty();
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-14")
    void aDeviceHasTenPicturesWithoutAMessageEachForItsTerm() throws Exception {
        for (int number = 0; number < 9; number++) {
            keep("laptop", number);
        }
        Place sending = store.reserve("laptop", id(9), 5);
        assertRefused("laptop", 10, 5, Refusal.TOO_MANY_NEW);
        keep("phone", 11);

        store.release(sending);
        keep("laptop", 10);
        assertRefused("laptop", 12, 5, Refusal.TOO_MANY_NEW);

        terms.getFirst().run();
        assertThat(fresh(0)).doesNotExist();
        assertThat(fresh(1)).exists();
        keep("laptop", 12);
    }

    @Test
    @Tag("PIC-14")
    void aMessageThatWaitsKeepsItsPicturesPastTheirTerm() throws Exception {
        keep("laptop", 1);
        keep("laptop", 2);
        Held waiting = store.hold("laptop", List.of(id(1))).orElseThrow();
        // Another message cannot name it now.
        assertThat(store.hold("laptop", List.of(id(2), id(1)))).isEmpty();

        terms.forEach(Runnable::run);

        assertThat(fresh(1)).exists();
        assertThat(fresh(2)).doesNotExist();
        assertThat(store.attach(waiting, CHAT)).isPresent();
        store.release(waiting);
        assertThat(store.content(CHAT, id(1))).isEqualTo(PICTURE);
    }

    @Test
    @Tag("PIC-14")
    void aMessageThatIsNotSentLetsGoOfItsPictures() throws Exception {
        keep("laptop", 1);
        store.release(store.hold("laptop", List.of(id(1))).orElseThrow());
        assertThat(fresh(1)).exists();

        Held late = store.hold("laptop", List.of(id(1))).orElseThrow();
        terms.getFirst().run();
        store.release(late);

        assertThat(fresh(1)).doesNotExist();
    }

    @Test
    @Tag("PIC-14")
    @Tag("PIC-13")
    void aMessageOfARevokedDeviceHasNoPicturesLeft() throws Exception {
        keep("phone", 1);
        Held waiting = store.hold("phone", List.of(id(1))).orElseThrow();

        store.revoke("laptop"::equals);

        assertThat(store.attach(waiting, CHAT)).isEmpty();
        store.release(waiting);
        assertThat(directory.resolve(CHAT)).doesNotExist();
    }

    @Test
    void aMessageWithoutPicturesTouchesNoFile() throws Exception {
        assertThat(attach("laptop", List.of(), CHAT)).contains(List.of());

        assertThat(directory.resolve(CHAT)).doesNotExist();
    }

    @Test
    @Tag("PIC-14")
    void theTermOfAPictureInAChatChangesNothing() throws Exception {
        keep("laptop", 1);
        attach("laptop", List.of(id(1)), CHAT);
        // The same id again, with a term of its own.
        keep("laptop", 1);

        terms.getFirst().run();

        assertThat(inChat(1)).exists();
        assertThat(fresh(1)).exists();
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-10")
    void theSpaceIsSetAsideAndFreeAgainAfterARefusalATermOrADeletion() throws Exception {
        store = open(PICTURE.length * 2L, Set.of());
        keep("laptop", 1);
        Place sending = store.reserve("laptop", id(2), PICTURE.length);
        assertRefused("phone", 3, 1, Refusal.NO_SPACE);

        store.release(sending);
        keep("phone", 3);
        store.release(sending);
        assertRefused("phone", 4, 1, Refusal.NO_SPACE);
        assertThat(fresh(1)).exists();

        terms.getFirst().run();
        attach("phone", List.of(id(3)), CHAT);
        keep("laptop", 5);
        assertRefused("phone", 4, 1, Refusal.NO_SPACE);
        store.deleteChat(CHAT);
        assertThat(directory.resolve(CHAT)).doesNotExist();
        keep("laptop", 6);
        assertRefused("phone", 4, 1, Refusal.NO_SPACE);
    }

    @Test
    @Tag("PIC-14")
    void revokingADeviceDeletesItsPicturesWithoutAMessage() throws Exception {
        keep("phone", 1);
        keep("phone", 2);
        keep("laptop", 3);
        attach("phone", List.of(id(1)), CHAT);

        store.revoke("laptop"::equals);

        assertThat(fresh(2)).doesNotExist();
        assertThat(fresh(3)).exists();
        assertThat(inChat(1)).exists();
        assertThat(attach("phone", List.of(id(2)), CHAT)).isEmpty();
    }

    @Test
    @Tag("PIC-14")
    @Tag("PIC-10")
    void aPictureWhoseDeviceIsRevokedWhileItIsWrittenIsNotKept() throws Exception {
        Place place = store.reserve("phone", id(1), PICTURE.length);
        disk.meanwhile = () -> store.revoke("laptop"::equals);

        assertThat(store.keep(place, HEADER, PICTURE)).isFalse();
        store.release(place);

        assertThat(fresh(1)).doesNotExist();
        assertThat(terms).isEmpty();
    }

    @Test
    @Tag("PIC-11")
    void aPictureIsKeptWholeOrNotAtAll() throws Exception {
        disk.fails = true;
        Place failed = store.reserve("laptop", id(1), PICTURE.length);
        assertThatThrownBy(() -> store.keep(failed, HEADER, PICTURE)).isInstanceOf(IOException.class);
        store.release(failed);

        disk.free = PICTURE.length - 1;
        Place full = store.reserve("laptop", id(1), PICTURE.length);
        assertThatThrownBy(() -> store.keep(full, HEADER, PICTURE)).isInstanceOfSatisfying(RefusedException.class,
                refused -> assertThat(refused.refusal()).isEqualTo(Refusal.DISK_FULL));
        store.release(full);

        assertThat(directory.resolve("new")).isEmptyDirectory();
        disk.fails = false;
        keep("laptop", 1);
    }

    @Test
    void aPictureOfAnotherLengthThanItsPlaceIsNotKept() throws Exception {
        Place place = store.reserve("laptop", id(1), PICTURE.length + 1);

        assertThatThrownBy(() -> store.keep(place, HEADER, PICTURE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("PIC-13")
    void picturesOfAMessageThatWasNotWrittenDoNotStay() throws Exception {
        store = open(PICTURE.length, Set.of());
        keep("laptop", 1);
        attach("laptop", List.of(id(1)), CHAT);

        store.detach(CHAT, List.of(id(1)));

        assertThat(inChat(1)).doesNotExist();
        keep("laptop", 2);
    }

    @Test
    @Tag("PIC-13")
    void whenOnePictureCannotBeMovedNoneIsInTheChat() throws Exception {
        keep("laptop", 1);
        keep("laptop", 2);
        Files.delete(fresh(2));

        assertThatThrownBy(() -> attach("laptop", List.of(id(1), id(2)), CHAT)).isInstanceOf(IOException.class);

        assertThat(directory.resolve(CHAT)).isEmptyDirectory();
    }

    @Test
    @Tag("PIC-14")
    @Tag("PIC-16")
    void aStartDeletesWhatNoMessageOfAChatHolds() throws Exception {
        keep("laptop", 1);
        keep("laptop", 2);
        keep("laptop", 3);
        attach("laptop", List.of(id(1)), CHAT);
        attach("laptop", List.of(id(2)), OTHER_CHAT);
        Path foreign = Files.createDirectory(directory.resolve("holiday"));

        store = open(PICTURE.length * 2L, Set.of(CHAT));

        assertThat(inChat(1)).hasBinaryContent(PICTURE);
        assertThat(directory.resolve(OTHER_CHAT)).doesNotExist();
        assertThat(directory.resolve("new")).isEmptyDirectory();
        assertThat(foreign).exists();
        // The picture that stayed counts.
        keep("laptop", 4);
        assertRefused("laptop", 5, 1, Refusal.NO_SPACE);
    }

    @Test
    @Tag("PIC-16")
    void aLinkIsNeverFollowed() throws Exception {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path secret = Files.write(outside.resolve(id(1)), PICTURE);
        Files.createSymbolicLink(directory.resolve(CHAT), outside);
        Path other = Files.createDirectory(directory.resolve(OTHER_CHAT));
        Files.createSymbolicLink(other.resolve(id(1)), secret);
        keep("laptop", 2);

        assertThat(store.read(CHAT, id(1))).isEmpty();
        assertThatThrownBy(() -> store.read(OTHER_CHAT, id(1))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> attach("laptop", List.of(id(2)), CHAT)).isInstanceOf(IOException.class);
        store = open(10_000, Set.of());

        assertThat(directory.resolve(CHAT)).doesNotExist();
        assertThat(other).doesNotExist();
        assertThat(secret).hasBinaryContent(PICTURE);
    }

    @Test
    @Tag("PIC-15")
    void aFileThatIsNoPictureIsNotGiven() throws Exception {
        Files.createDirectory(directory.resolve(CHAT));
        Files.writeString(inChat(1), "<html>");

        assertThatThrownBy(() -> store.read(CHAT, id(1))).isInstanceOf(IOException.class);
    }

    /** Puts a folder that is not empty in the place of a file, so that it cannot be deleted. */
    private static void block(Path file) throws IOException {
        Files.deleteIfExists(file);
        Files.createDirectories(file.resolve("inside"));
    }

    @Test
    @Tag("PIC-14")
    @Tag("PIC-18")
    void aPictureThatCannotBeDeletedKeepsItsSpaceAndCannotBeNamed() throws Exception {
        store = open(PICTURE.length, Set.of());
        keep("laptop", 1);
        block(fresh(1));

        terms.getFirst().run();

        assertRefused("laptop", 2, 1, Refusal.NO_SPACE);
        assertThat(attach("laptop", List.of(id(1)), CHAT)).isEmpty();
    }

    @Test
    @Tag("PIC-16")
    void aStartGoesOnWhenPicturesCannotBeDeleted() throws Exception {
        block(inChat(1));

        store = open(10_000, Set.of());

        keep("laptop", 2);
        assertThat(inChat(1)).exists();
        assertThatThrownBy(() -> store.deleteChat(CHAT)).isInstanceOf(IOException.class);
    }

    @Test
    @Tag("PIC-15")
    void aChatIsNamedOnlyByItsIdAsItIsWritten() throws Exception {
        assertThatThrownBy(() -> store.deleteChat(CHAT.toUpperCase(Locale.ROOT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.content("1-1-1-1-1", id(1)))
                .isInstanceOf(IOException.class);
    }

    /** Has the agent show a picture of so many bytes; returns its id. */
    private String agent(String chat, int bytes) throws Exception {
        return store.keepOfAgent(chat, HEADER, Arrays.copyOf(PICTURE, bytes), () -> true).orElseThrow().id();
    }

    private void assertAgentRefused(int bytes, Refusal refusal) {
        assertThatThrownBy(() -> agent(CHAT, bytes)).isInstanceOfSatisfying(RefusedException.class,
                refused -> assertThat(refused.refusal()).isEqualTo(refusal));
        assertThat(directory.resolve("new")).isEmptyDirectory();
    }

    @Test
    @Tag("PIC-15")
    @Tag("PIC-16")
    void aPictureOfTheAgentIsReadAsOneOfTheOwner() throws Exception {
        keep("laptop", 1);
        attach("laptop", List.of(id(1)), CHAT);
        Optional<Attached> kept = store.keepOfAgent(CHAT, HEADER, PICTURE, () -> true);
        String second = agent(CHAT, 100);

        assertThat(kept).hasValueSatisfying(picture -> {
            assertThat(picture.header()).isEqualTo(HEADER);
            assertThat(PictureStore.isId(picture.id())).isTrue();
        });
        assertThat(second).isNotEqualTo(kept.orElseThrow().id());
        assertThat(store.content(CHAT, kept.orElseThrow().id())).isEqualTo(PICTURE);
        assertThat(store.content(CHAT, second)).hasSize(100);
        assertThat(store.content(CHAT, id(1))).isEqualTo(PICTURE);
        assertThat(store.read(OTHER_CHAT, second)).isEmpty();
        assertThat(store.read(CHAT, "agent")).isEmpty();
        assertThat(directory.resolve("new")).isEmptyDirectory();
        Path folder = directory.resolve(CHAT).resolve("agent");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder))).isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(second))))
                .isEqualTo("rw-------");
    }

    @Test
    @Tag("PIC-18")
    void theAgentHasHalfOfTheSpaceAndLeavesTheRestToTheOwner() throws Exception {
        store = open(400, Set.of());
        agent(CHAT, 100);
        agent(OTHER_CHAT, 100);

        assertAgentRefused(1, Refusal.NO_SPACE);
        store.release(store.reserve("laptop", id(1), 200));
        assertRefused("laptop", 1, 201, Refusal.NO_SPACE);

        store.deleteChat(CHAT);
        assertThat(directory.resolve(CHAT)).doesNotExist();
        assertAgentRefused(101, Refusal.NO_SPACE);
        agent(CHAT, 100);
    }

    @Test
    @Tag("PIC-18")
    void theAgentGetsNoSpaceThatTheOwnerHasTaken() throws Exception {
        store = open(400, Set.of());
        store.reserve("laptop", id(1), 350);

        assertAgentRefused(51, Refusal.NO_SPACE);
        agent(CHAT, 50);
    }

    @Test
    @Tag("PIC-16")
    @Tag("PIC-18")
    void aStartCountsThePicturesOfTheAgentAndDeletesThoseOfOtherChats() throws Exception {
        store = open(400, Set.of());
        String kept = agent(CHAT, 100);
        agent(OTHER_CHAT, 100);

        store = open(400, Set.of(CHAT));

        assertThat(store.content(CHAT, kept)).hasSize(100);
        assertThat(directory.resolve(OTHER_CHAT)).doesNotExist();
        assertAgentRefused(101, Refusal.NO_SPACE);
        assertRefused("laptop", 1, 301, Refusal.NO_SPACE);
        store.release(store.reserve("laptop", id(1), 300));
        agent(CHAT, 100);
    }

    @Test
    @Tag("PIC-25")
    void nothingIsLeftInAChatThatIsDeletedWhileThePictureIsWritten() throws Exception {
        store = open(200, Set.of());
        boolean[] deleted = {false};
        disk.meanwhile = () -> {
            deleted[0] = true;
            try {
                store.deleteChat(CHAT);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };

        assertThat(store.keepOfAgent(CHAT, HEADER, new byte[100], () -> !deleted[0])).isEmpty();

        assertThat(directory.resolve(CHAT)).doesNotExist();
        assertThat(directory.resolve("new")).isEmptyDirectory();
        // Its space is free again.
        disk.meanwhile = () -> {};
        agent(CHAT, 100);
    }

    @Test
    @Tag("PIC-24")
    void aPictureOfTheAgentIsKeptWholeOrNotAtAll() throws Exception {
        store = open(200, Set.of());
        disk.fails = true;
        assertThatThrownBy(() -> agent(CHAT, 100)).isInstanceOf(IOException.class);
        disk.free = 99;
        assertAgentRefused(100, Refusal.DISK_FULL);
        disk.fails = false;
        // The folder of the chat, then that of the agent, is not the service's own.
        Path outside = Files.createDirectory(temp.resolve("elsewhere"));
        Files.createSymbolicLink(directory.resolve(CHAT), outside);
        assertThatThrownBy(() -> agent(CHAT, 100)).isInstanceOf(IOException.class);
        Files.delete(directory.resolve(CHAT));
        Files.createDirectory(directory.resolve(CHAT));
        Files.createSymbolicLink(directory.resolve(CHAT).resolve("agent"), outside);
        assertThatThrownBy(() -> agent(CHAT, 100)).isInstanceOf(IOException.class);
        Files.write(outside.resolve(id(1)), PICTURE);
        assertThat(store.read(CHAT, id(1))).isEmpty();
        store.deleteChat(CHAT);

        assertThat(outside.resolve(id(1))).exists();
        assertThat(directory.resolve("new")).isEmptyDirectory();
        String shown = agent(CHAT, 100);
        assertAgentRefused(100, Refusal.NO_SPACE);
        // One that came too late gives its space back.
        store.detachOfAgent(CHAT, shown);
        agent(CHAT, 100);
    }

    @Test
    @Tag("PIC-18")
    void aPictureOfTheAgentThatCannotBeDeletedKeepsItsSpace() throws Exception {
        store = open(200, Set.of());
        disk.fails = true;
        // A folder that is not empty takes the place of the file, so that it cannot be deleted.
        disk.meanwhile = () -> {
            try (var files = Files.list(directory.resolve("new"))) {
                block(files.findFirst().orElseThrow());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
        assertThatThrownBy(() -> agent(CHAT, 100)).isInstanceOf(IOException.class);
        disk.fails = false;
        disk.meanwhile = () -> {};

        assertThatThrownBy(() -> agent(CHAT, 1)).isInstanceOf(RefusedException.class);
    }

    @Test
    @Tag("PIC-12")
    void aDeviceCannotTakeTheIdOfAPictureOfTheAgentInTheChat() throws Exception {
        String shown = agent(CHAT, 100);
        Place place = store.reserve("laptop", shown, PICTURE.length);
        store.keep(place, HEADER, PICTURE);

        assertThat(attach("laptop", List.of(shown), CHAT)).isEmpty();
        assertThat(store.content(CHAT, shown)).hasSize(100);
    }

    @Test
    void aChatWithoutPicturesHasNothingToDelete() throws Exception {
        store.deleteChat(CHAT);

        assertThatThrownBy(() -> store.deleteChat("new")).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.read(CHAT, id(1))).isEqualTo(Optional.empty());
    }
}
