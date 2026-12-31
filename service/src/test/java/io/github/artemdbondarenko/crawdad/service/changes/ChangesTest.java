package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFile;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFilePage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesList;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesPage;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** When the changes are counted, and who is told what, with a git that writes down how it is called. */
class ChangesTest {

    private static final Duration POLL = Duration.ofMillis(200);

    @TempDir
    Path temp;

    private final List<String> logged = new CopyOnWriteArrayList<>();
    private final Handler collect = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(record.getLevel() + " " + new SimpleFormatter().formatMessage(record));
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };
    // Held in a field: java.util.logging keeps loggers only weakly.
    private final Logger log = Logger.getLogger(Changes.class.getName());
    private Path real;
    private Path calls;
    private Path hold;
    private TestRepository repository;
    private Changes changes;

    @BeforeEach
    void start() throws Exception {
        real = temp.toRealPath();
        calls = Files.createFile(real.resolve("calls"));
        hold = real.resolve("hold");
        repository = TestRepository.create(real.resolve("work")).write("a.txt", "one\n").commit();
        // It is as new as the repository, and would be a recent change of the rules.
        Files.delete(repository.root().resolve(".git/info/exclude"));
        Path git = GitProgram.find(System.getenv("PATH"), repository.root()).orElseThrow();
        Path program = Files.createDirectory(real.resolve("bin")).resolve("git");
        Files.writeString(program, """
                #!/bin/sh
                echo "$*" >> %s
                while [ -e %s ]; do sleep 0.02; done
                exec %s "$@"
                """.formatted(calls, hold, git));
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwx------"));
        changes = changes(repository.root(), InstantSource.system());
        log.addHandler(collect);
    }

    @AfterEach
    void stop() throws IOException {
        log.removeHandler(collect);
        Files.deleteIfExists(hold);
        changes.close();
    }

    private Changes changes(Path folder, InstantSource clock) throws IOException {
        Path home = Files.createDirectories(real.resolve("home/owner"));
        Map<String, String> environment = Map.of("PATH", real.resolve("bin") + ":" + System.getenv("PATH"), "HOME",
                home.toString());
        Count count = new Count(new RepositoryFinder(home, List.of(), NativeFiles.user()), environment, own(),
                Count.TIME, clock);
        return new Changes(folder, count, clock, POLL);
    }

    private Path own() {
        return real.resolve("own");
    }

    /** How often the folder was compared. */
    private long counts() throws IOException {
        return Files.readAllLines(calls).stream().filter(call -> call.contains("status --porcelain")).count();
    }

    /** Waits until git has been called with {@code argument} so many times. */
    private void awaitCalls(String argument, int times) throws Exception {
        await(() -> {
            try {
                return Files.readAllLines(calls).stream().filter(call -> call.contains(argument)).count() >= times;
            } catch (IOException e) {
                return false;
            }
        });
    }

    private static void await(BooleanSupplier holds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!holds.getAsBoolean()) {
            assertThat(System.nanoTime()).as("within 5 s").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    /** A connection and what it got. */
    private final class Client implements ChangesClient {

        private final BlockingQueue<ProtocolMessage> received = new LinkedBlockingQueue<>();
        private final String name;
        private volatile boolean isGone;

        private Client(String name) {
            this.name = name;
        }

        @Override
        public Device device() {
            return new Device(name, name, "hash", Listener.LOOPBACK, Instant.EPOCH, null, null, null, null);
        }

        @Override
        public boolean gone() {
            return isGone;
        }

        @Override
        public void send(ProtocolMessage message) {
            received.add(message);
        }

        private ProtocolMessage next() throws InterruptedException {
            ProtocolMessage message = received.poll(5, TimeUnit.SECONDS);
            assertThat(message).as("a message within 5 s").isNotNull();
            return message;
        }

        /** The next message says {@code state}. */
        private ChangesChanged told(String state) throws InterruptedException {
            ChangesChanged changed = (ChangesChanged) next();
            assertThat(changed.state()).isEqualTo(state);
            return changed;
        }

        private void nothing() throws InterruptedException {
            assertThat(received.poll(300, TimeUnit.MILLISECONDS)).isNull();
        }

        private List<ChangesEntry> list(String revision) throws InterruptedException {
            changes.list(this, new ChangesList(revision, null));
            return ((ChangesPage) next()).entries();
        }

        private ProtocolMessage file(String revision, String file) throws InterruptedException {
            changes.file(this, new ChangesFile(revision, file, null));
            return next();
        }
    }

    private Client connect(String name) {
        Client client = new Client(name);
        changes.connected(client);
        return client;
    }

    /** A client that has been told of the first count. */
    private Client counted() throws InterruptedException {
        changes.trustChanged(true);
        Client client = connect("laptop");
        client.told("counting");
        client.told("ready");
        return client;
    }

    private static ProtocolMessage.Error error(ProtocolMessage message) {
        return (ProtocolMessage.Error) message;
    }

    @Test
    @Tag("CHG-4")
    @Tag("CHG-11")
    void theFirstClientStartsACountAndEveryOneIsToldAnotherResultOnly() throws Exception {
        repository.write("b.txt", "1\n2\n");
        changes.trustChanged(true);
        Client laptop = connect("laptop");
        assertThat(laptop.told("counting").revision()).isNull();
        ChangesChanged first = laptop.told("ready");
        assertThat(first).isEqualTo(new ChangesChanged(first.revision(), "ready", 1, 1, 0, 0, 0, 0, 0));
        Client phone = connect("phone");
        assertThat(phone.next()).isEqualTo(first);

        // Nothing has changed: a count, but no message.
        changes.workEnded();
        awaitCalls("status --porcelain", 2);
        laptop.nothing();
        assertThat(counts()).isEqualTo(2);

        repository.append("a.txt", "two\n");
        changes.workEnded();
        ChangesChanged second = laptop.told("ready");
        assertThat(second.files()).isEqualTo(2);
        assertThat(second.revision()).isNotEqualTo(first.revision());
        assertThat(phone.next()).isEqualTo(second);
    }

    @Test
    @Tag("CHG-4")
    void eventsDuringACountCauseOneMoreAfterIt() throws Exception {
        changes.trustChanged(true);
        Files.createFile(hold);
        Client laptop = connect("laptop");
        awaitCalls("", 1);
        for (int i = 0; i < 20; i++) {
            changes.workEnded();
        }
        Files.delete(hold);
        laptop.told("counting");
        laptop.told("ready");
        awaitCalls("status --porcelain", 2);
        laptop.nothing();
        assertThat(counts()).isEqualTo(2);
    }

    @Test
    @Tag("CHG-4")
    void nothingIsCountedWithoutAClient() throws Exception {
        changes.trustChanged(true);
        changes.workEnded();
        Thread.sleep(300);
        assertThat(calls).isEmptyFile();

        Client laptop = connect("laptop");
        laptop.told("counting");
        laptop.told("ready");
        changes.watch(laptop, true);
        changes.disconnected(laptop);
        repository.write("b.txt", "1\n");
        changes.workEnded();
        Thread.sleep(3 * POLL.toMillis());
        assertThat(counts()).isEqualTo(1);
        laptop.nothing();

        // It is not known what has happened meanwhile.
        Client phone = connect("phone");
        assertThat(phone.told("ready").files()).isZero();
        assertThat(phone.told("ready").files()).isEqualTo(1);
    }

    @Test
    @Tag("CHG-4")
    void changesOfTheOwnerShowUpWhileAClientShowsThem() throws Exception {
        Client laptop = counted();
        repository.write("b.txt", "1\n");
        Thread.sleep(3 * POLL.toMillis());
        assertThat(counts()).isEqualTo(1);

        changes.watch(laptop, true);
        assertThat(laptop.told("ready").files()).isEqualTo(1);
        repository.write("c.txt", "1\n");
        assertThat(laptop.told("ready").files()).isEqualTo(2);

        changes.watch(laptop, false);
        Thread.sleep(POLL.toMillis());
        long before = counts();
        Thread.sleep(3 * POLL.toMillis());
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    @Tag("CHG-9")
    void thePauseIsAsLongAsTheCountAndLongerWhenNothingHappenedOrCountsFail() {
        assertThat(Changes.pause(7, 0, 0)).isEqualTo(7);
        assertThat(Changes.pause(7, 1, 0)).isEqualTo(7);
        assertThat(Changes.pause(7, 2, 0)).isEqualTo(70);
        assertThat(Changes.pause(7, 0, 3)).isEqualTo(70);
        assertThat(Changes.pause(7, 2, 100)).isEqualTo(100);
    }

    @Test
    @Tag("CHG-1")
    @Tag("CHG-13")
    void anUntrustedFolderAndTheHomeFolderAreNotLookedAt() throws Exception {
        Client laptop = connect("laptop");
        assertThat(laptop.told("untrusted").revision()).isNull();
        changes.workEnded();
        changes.watch(laptop, true);
        changes.list(laptop, new ChangesList("r", null));
        assertThat(error(laptop.next()).code()).isEqualTo(ErrorCode.FOLDER_UNTRUSTED);
        assertThat(error(laptop.file("r", "0")).code()).isEqualTo(ErrorCode.FOLDER_UNTRUSTED);
        laptop.nothing();

        changes.close();
        // The folder above the home folder holds it.
        changes = changes(real.resolve("home"), InstantSource.system());
        Client atHome = connect("laptop");
        atHome.told("home_folder");
        changes.trustChanged(true);
        changes.workEnded();
        atHome.nothing();
        assertThat(calls).isEmptyFile();
        assertThat(own()).doesNotExist();
    }

    @Test
    @Tag("CHG-13")
    @Tag("CHG-15")
    void trustTakenBackEndsTheCountAndDeletesWhatWasFound() throws Exception {
        repository.write("b.txt", "1\n");
        Client laptop = counted();
        String revision = revisionOf(laptop);
        assertThat(own()).isNotEmptyDirectory();
        Files.createFile(hold);
        repository.write("c.txt", "1\n");
        long before = Files.readAllLines(calls).size();
        changes.workEnded();
        awaitCalls("", (int) before + 1);

        long start = System.nanoTime();
        changes.trustChanged(false);
        assertThat(laptop.told("untrusted").revision()).isNull();
        await(() -> Files.notExists(own()));
        // Git was ended; the count did not wait for it.
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        changes.list(laptop, new ChangesList(revision, null));
        assertThat(error(laptop.next()).code()).isEqualTo(ErrorCode.FOLDER_UNTRUSTED);
        Files.delete(hold);
        laptop.nothing();

        changes.trustChanged(true);
        laptop.told("counting");
        ChangesChanged again = laptop.told("ready");
        assertThat(again.files()).isEqualTo(2);
        changes.list(laptop, new ChangesList(revision, null));
        assertThat(error(laptop.next()).code()).isEqualTo(ErrorCode.UNKNOWN_REVISION);
    }

    /** The current revision, as a new client is told it. */
    private String revisionOf(Client client) throws InterruptedException {
        Client other = connect(client.name);
        String revision = other.told("ready").revision();
        changes.disconnected(other);
        return revision;
    }

    @Test
    @Tag("CHG-12")
    void aClientReadsTheFilesOfARevision() throws Exception {
        repository.write("b.txt", "1\n2").write("c.bin", "a\0b").append("a.txt", "two\n");
        Client laptop = counted();
        String revision = revisionOf(laptop);
        assertThat(laptop.list(revision)).containsExactly(
                new ChangesEntry.File("a.txt", null, "0", "changed", null, null, "text", 8L, null, null),
                new ChangesEntry.File("b.txt", null, "1", "new", true, null, "text", 3L, null, null),
                new ChangesEntry.File("c.bin", null, "2", "new", true, null, "binary", 3L, null, null));
        ChangesFilePage page = (ChangesFilePage) laptop.file(revision, "0");
        assertThat(page).isEqualTo(new ChangesFilePage(revision, "0", List.of(
                new ProtocolMessage.ChangedLine("same", "one", null),
                new ProtocolMessage.ChangedLine("added", "two", null)), null));

        assertThat(error(laptop.file(revision, "2")).code()).isEqualTo(ErrorCode.CHANGE_UNAVAILABLE);
        assertThat(error(laptop.file(revision, "3")).code()).isEqualTo(ErrorCode.UNKNOWN_REVISION);
        assertThat(error(laptop.file(revision, "../a.txt")).code()).isEqualTo(ErrorCode.UNKNOWN_REVISION);
        assertThat(error(laptop.file("r", "0")).code()).isEqualTo(ErrorCode.UNKNOWN_REVISION);
        changes.file(laptop, new ChangesFile(revision, "0", "1"));
        assertThat(error(laptop.next()).code()).isEqualTo(ErrorCode.UNKNOWN_CURSOR);
        changes.list(laptop, new ChangesList(revision, "3"));
        assertThat(error(laptop.next()).code()).isEqualTo(ErrorCode.UNKNOWN_CURSOR);
        changes.list(laptop, new ChangesList("r", null));
        assertThat(error(laptop.next()).code()).isEqualTo(ErrorCode.UNKNOWN_REVISION);
    }

    @Test
    @Tag("CHG-13")
    void anotherFileEndsTheOneBeforeAndADeviceThatIsGoneGetsNothing() throws Exception {
        repository.write("a.txt", "1\n").write("b.txt", "2\n").write("c.txt", "3\n");
        Client laptop = counted();
        String revision = revisionOf(laptop);
        long before = Files.readAllLines(calls).size();
        Files.createFile(hold);
        changes.file(laptop, new ChangesFile(revision, "0", null));
        awaitCalls("", (int) before + 1);
        changes.file(laptop, new ChangesFile(revision, "1", null));
        changes.file(laptop, new ChangesFile(revision, "2", null));
        // The one before the last was over before it called git.
        awaitCalls("", (int) before + 2);
        Files.delete(hold);
        assertThat(((ChangesFilePage) laptop.next()).fileId()).isEqualTo("2");
        laptop.nothing();

        Files.createFile(hold);
        changes.file(laptop, new ChangesFile(revision, "0", null));
        laptop.isGone = true;
        Files.delete(hold);
        changes.list(laptop, new ChangesList(revision, null));
        changes.file(laptop, new ChangesFile(revision, "0", null));
        laptop.nothing();
    }

    @Test
    @Tag("CHG-8")
    void theEndOfTheHourIsToldWithoutACount() throws Exception {
        repository.write(".gitignore", "*.log\n").commit();
        Instant changed = ((FileTime) Files.getAttribute(
                repository.root().resolve(".gitignore"), "unix:ctime")).toInstant();
        // A second after the change its hour is over.
        Duration ahead = RecentChanges.TOLD.minusSeconds(1).minus(Duration.between(changed, Instant.now()));
        changes.close();
        changes = changes(repository.root(), () -> Instant.now().plus(ahead));
        changes.trustChanged(true);
        Client laptop = connect("laptop");
        laptop.told("counting");
        ChangesChanged first = laptop.told("ready");
        assertThat(first.recent()).isEqualTo(1);
        assertThat(laptop.told("ready").recent()).isZero();
        assertThat(counts()).isEqualTo(1);
        // The revision before, which lists it, is still there.
        assertThat(laptop.list(first.revision())).singleElement().isInstanceOf(ChangesEntry.Recent.class);
    }

    @Test
    @Tag("CHG-14")
    @Tag("LOG-11")
    void theLogHoldsNumbersAndTheDeviceButNoPath() throws Exception {
        repository.write("private.txt", "secret\n");
        Client laptop = counted();
        String revision = revisionOf(laptop);
        laptop.file(revision, "0");
        laptop.file(revision, "0");
        laptop.file(revision, "0");
        // A minute later, and another one in which nothing was read.
        changes.logMinute(laptop.device());
        changes.logMinute(laptop.device());
        repository.write("other.txt", "secret\n");
        changes.workEnded();
        laptop.told("ready");
        Files.move(repository.root().resolve(".git/HEAD"), repository.root().resolve(".git/OLD"));
        changes.workEnded();
        laptop.told("unreadable");
        Files.move(repository.root().resolve(".git/OLD"), repository.root().resolve(".git/HEAD"));
        changes.workEnded();
        laptop.told("ready");

        assertThat(logged).map(line -> line.replaceAll("[0-9]+ ms", "N ms")).containsExactly(
                "INFO The changes in the working folder can be counted: 1 files, N ms",
                "INFO Device laptop reads changed files: 1",
                "INFO Device laptop reads changed files: 2",
                "WARNING The changes in the working folder cannot be counted: unreadable, N ms",
                "INFO The changes in the working folder can be counted: 2 files, N ms");
    }

    @Test
    @Tag("CHG-15")
    void aStopEndsTheCountAndLeavesNothingOnTheDisk() throws Exception {
        repository.write("b.txt", "1\n");
        Client laptop = counted();
        assertThat(own()).isNotEmptyDirectory();
        Files.createFile(hold);
        long before = Files.readAllLines(calls).size();
        changes.workEnded();
        awaitCalls("", (int) before + 1);
        long start = System.nanoTime();
        changes.close();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(own()).doesNotExist();
        laptop.nothing();
        // Late events of a service that stops.
        changes.workEnded();
        changes.trustChanged(false);
        changes.connected(laptop);
        laptop.nothing();
        assertThat(own()).doesNotExist();
    }

    @Test
    @Tag("CHG-15")
    void contentsThatNoRevisionNeedsAreDeletedAfterACount() throws Exception {
        repository.write("b.txt", "0\n");
        Client laptop = counted();
        for (int i = 1; i < 6; i++) {
            repository.write("b.txt", i + "\n");
            changes.workEnded();
            laptop.told("ready");
        }
        // Those of the current revision and of the one before it.
        await(() -> objects() == 2);
    }

    /** How many contents are kept. */
    private long objects() {
        try (var all = Files.walk(own().resolve("git/objects"))) {
            return all.filter(path -> path.getFileName().toString().matches("[0-9a-f]{38,}")).count();
        } catch (IOException | UncheckedIOException e) {
            return -1;
        }
    }

    @Test
    @Tag("CHG-15")
    @Tag("FILE-4")
    void nobodyElseReadsWhatIsKept() throws Exception {
        repository.write("b.txt", "1\n");
        counted();
        // The same content with another time: git may write its index anew.
        repository.write("a.txt", "one\n");
        changes.workEnded();
        awaitCalls("status --porcelain", 2);
        Thread.sleep(200);
        try (var all = Files.walk(own())) {
            assertThat(all.toList()).hasSizeGreaterThan(5).allSatisfy(path -> assertThat(
                    PosixFilePermissions.toString(Files.getPosixFilePermissions(path))).endsWith("------"));
        }
    }
}
