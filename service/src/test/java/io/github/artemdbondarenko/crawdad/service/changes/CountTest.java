package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Change;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Content;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Executable;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Counts in repositories made with the git of the machine, some of them as a hostile agent would leave them. */
@Tag("CHG-1")
@Timeout(60)
class CountTest {

    @TempDir
    Path temp;

    private Path real;
    private Path home;
    private Map<String, String> environment;
    private Count count;
    private TestRepository repository;

    @BeforeEach
    void repository() throws Exception {
        real = temp.toRealPath();
        home = Files.createDirectory(real.resolve("home"));
        environment = new HashMap<>(Map.of("PATH", System.getenv("PATH"), "HOME", home.toString()));
        count = count(List.of(), Count.TIME);
        repository = TestRepository.create(real.resolve("work")).write("a.txt", "one\n").write("b.sh", "echo\n")
                .commit();
    }

    private Count count(List<Path> closed, Duration time) {
        return new Count(new RepositoryFinder(home, closed, NativeFiles.user()), environment, own(), time, InstantSource.system());
    }

    private Path own() {
        return real.resolve("own");
    }

    private CountResult ready(Path folder) {
        CountResult result = count.count(folder);
        assertThat(result.state()).isEqualTo(ChangesState.READY);
        return result;
    }

    private CountResult ready() {
        return ready(repository.root());
    }

    /** The changed files in short, such as {@code CHANGED a.txt}. */
    private static List<String> changes(CountResult result) {
        return result.files().stream().map(file -> file.change() + " " + file.path()
                + (file.oldPath() == null ? "" : " from " + file.oldPath())).toList();
    }

    private static ChangedFile only(CountResult result) {
        assertThat(result.files()).hasSize(1);
        return result.files().getFirst();
    }

    /** Whether the service kept {@code text} in any object of its own. */
    private boolean isStored(String text) throws IOException {
        try (Stream<Path> objects = Files.walk(own().resolve("git/objects"))) {
            for (Path object : objects.filter(Files::isRegularFile).filter(path -> !path.endsWith("alternates"))
                    .toList()) {
                try (var content = new InflaterInputStream(Files.newInputStream(object))) {
                    if (new String(content.readAllBytes(), StandardCharsets.ISO_8859_1).contains(text)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Test
    void comparesWithTheLastCommitWhateverIsStaged() throws Exception {
        assertThat(ready().with(List.of()))
                .isEqualTo(new CountResult(ChangesState.READY, List.of(), 0, 0, 0, 0, 0, List.of(), 0, List.of()));
        repository.append("a.txt", "two\n").write("new.txt", "n\n").write("staged.txt", "s\n");
        repository.git("add", "staged.txt");
        repository.write("intent.txt", "i\n").git("add", "-N", "intent.txt");
        Files.delete(repository.root().resolve("b.sh"));

        CountResult result = ready();
        assertThat(changes(result)).containsExactly("CHANGED a.txt", "DELETED b.sh", "NEW intent.txt", "NEW new.txt",
                "NEW staged.txt");
        assertThat(result.files().stream().filter(ChangedFile::untracked).map(ChangedFile::path))
                .containsExactly("new.txt");
        assertThat(result.untracked()).isEqualTo(1);
        assertThat(result.files().getFirst().size()).isEqualTo(8);
        assertThat(result.files()).allMatch(file -> file.content() == Content.TEXT);

        repository.commit();
        assertThat(ready().files()).isEmpty();
    }

    @Test
    void aFileOnlyTakenOutOfTheIndexIsStillComparedWithTheLastCommit() throws Exception {
        repository.git("rm", "-q", "--cached", "a.txt", "b.sh");
        assertThat(ready().files()).isEmpty();
        repository.append("a.txt", "two\n");
        assertThat(changes(ready())).containsExactly("CHANGED a.txt");
        assertThat(ready().untracked()).isZero();
    }

    @Test
    void withoutACommitEveryFileIsNew() throws Exception {
        TestRepository empty = TestRepository.create(real.resolve("empty")).write("a", "1").write("b", "2");
        empty.git("add", "a");
        assertThat(changes(ready(empty.root()))).containsExactly("NEW a", "NEW b");
    }

    @Test
    void aCommitThatIsMissingIsNotNoCommit() throws Exception {
        repository.write(".git/refs/heads/main", "1".repeat(40) + "\n");
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.UNREADABLE);
    }

    @Test
    void worksWithNamesOfObjectsInSha256() throws Exception {
        TestRepository other = TestRepository.create(real.resolve("sha256"), "--object-format=sha256")
                .write("a", "1").write("old", "one\ntwo\nthree\n").commit().write("a", "2");
        Files.move(other.root().resolve("old"), other.root().resolve("new"));
        assertThat(changes(ready(other.root()))).containsExactly("CHANGED a", "RENAMED new from old");
        assertThat(ready(other.root()).files().getFirst().newObject()).hasSize(64);
        // The same count goes on with a repository of the other kind.
        repository.append("a.txt", "two\n");
        assertThat(only(ready()).newObject()).hasSize(40);
    }

    @Test
    void readsASplitIndex() throws Exception {
        repository.git("update-index", "--split-index");
        repository.write("n", "n\n").git("add", "n");
        repository.append("a.txt", "two\n");
        CountResult result = ready();
        assertThat(changes(result)).containsExactly("CHANGED a.txt", "NEW n");
        assertThat(result.untracked()).isZero();
    }

    @Test
    @Tag("CHG-2")
    void countsInALinkedWorktree() throws Exception {
        Path tree = real.resolve("tree");
        repository.git("worktree", "add", "-q", tree.toString());
        Files.writeString(tree.resolve("a.txt"), "two\n");
        assertThat(changes(ready(tree))).containsExactly("CHANGED a.txt");
        assertThat(ready().files()).isEmpty();
    }

    @Test
    @Tag("CHG-2")
    void onlyTheWorkingFolderOfALargerRepositoryIsCounted() throws Exception {
        repository.write("sub/deep/f", "1").write("sub/moved", "one\ntwo\n").write("subway", "1").commit();
        repository.write("sub/deep/f", "2").write("subway", "2").write("sub/n", "n").append("a.txt", "x");
        Files.move(repository.root().resolve("sub/moved"), repository.root().resolve("sub/deep/moved"));
        assertThat(changes(ready(repository.root().resolve("sub")))).containsExactly("CHANGED deep/f",
                "RENAMED deep/moved from moved", "NEW n");
    }

    @Test
    void aFolderThatALargerRepositoryHidesHasNoRepository() throws Exception {
        repository.write(".gitignore", "build/\n").write("build/sub/f", "1").commit();
        Path sub = repository.root().resolve("build/sub");
        assertThat(count.count(sub).state()).isEqualTo(ChangesState.NO_REPOSITORY);
        repository.git("add", "-f", "build/sub/f");
        assertThat(changes(ready(sub))).containsExactly("NEW f");
    }

    @Test
    void borrowsTheObjectsOfAnotherRepository() throws Exception {
        Path clone = real.resolve("clone");
        repository.git("clone", "-q", "--shared", repository.root().toString(), clone.toString());
        Files.writeString(clone.resolve("a.txt"), "two\n");
        ChangedFile file = only(ready(clone));
        assertThat(file.content()).isEqualTo(Content.TEXT);
        assertThat(file.oldObject()).isNotNull();
    }

    @Test
    void thePathOfTheRepositoryMayHoldAnyCharacter() throws Exception {
        TestRepository odd = TestRepository.create(real.resolve("a \"b\\c:d\ne")).write("f", "1\n").commit()
                .write("f", "2\n");
        assertThat(only(ready(odd.root())).content()).isEqualTo(Content.TEXT);
    }

    @Test
    void findsRenamedFilesWithAndWithoutGit() throws Exception {
        String text = IntStream.range(0, 30).mapToObj(i -> "line " + i + "\n").collect(Collectors.joining());
        repository.write("x", text).write("y", text.toUpperCase()).write("ends", text.repeat(2)).commit();
        repository.git("mv", "x", "x2");
        Files.move(repository.root().resolve("y"), repository.root().resolve("y2"));
        Files.delete(repository.root().resolve("ends"));
        repository.append("y2", "more\n").write("ends2", text.repeat(2).replace("\n", "\r\n"));
        Files.setPosixFilePermissions(repository.root().resolve("y2"), PosixFilePermissions.fromString("rwx------"));

        CountResult result = ready();
        assertThat(changes(result)).containsExactly("RENAMED ends2 from ends", "RENAMED x2 from x",
                "RENAMED y2 from y");
        assertThat(result.files().stream().map(ChangedFile::content)).containsExactly(Content.LINE_ENDS,
                Content.TEXT, Content.TEXT);
        ChangedFile moved = result.files().getLast();
        assertThat(moved.untracked()).isFalse();
        assertThat(moved.executable()).isEqualTo(Executable.ADDED);
        assertThat(moved.oldObject()).isNotNull().isNotEqualTo(moved.newObject());
        assertThat(result.fileCount()).isEqualTo(3);
        assertThat(result.untracked()).isZero();
    }

    @Test
    void tellsWhatCanBeShownOfAFile() throws Exception {
        repository.write("zero", "a\0b").write("ends", "1\n2\n").write("latin", "x\n").write("deleted", "a\0")
                .write("crossed", "a\nb").commit();
        repository.write("zero", "a\0c").write("ends", "1\r\n2\r\n").write("crossed", "a\r\nb\r");
        Files.write(repository.root().resolve("latin"), new byte[] {(byte) 0xe9, '\n'});
        Files.delete(repository.root().resolve("deleted"));
        Files.createSymbolicLink(repository.root().resolve("link"), Path.of("/etc/passwd"));
        repository.write("lines", "\n".repeat(Contents.MAX_LINES + 1)).write("fits", "\n".repeat(Contents.MAX_LINES));
        try (RandomAccessFile big = new RandomAccessFile(repository.root().resolve("big").toFile(), "rw")) {
            big.setLength(3L << 30);
        }
        Files.setPosixFilePermissions(repository.root().resolve("b.sh"),
                PosixFilePermissions.fromString("rwxr-xr-x"));

        Map<String, ChangedFile> files = ready().files().stream()
                .collect(Collectors.toMap(ChangedFile::path, file -> file));
        Map<String, Content> contents = files.values().stream()
                .collect(Collectors.toMap(ChangedFile::path, ChangedFile::content));
        assertThat(contents).containsExactlyInAnyOrderEntriesOf(Map.of("zero", Content.BINARY, "ends",
                Content.LINE_ENDS, "latin", Content.TEXT, "deleted", Content.BINARY, "crossed", Content.TEXT, "link",
                Content.LINK, "lines", Content.TOO_LARGE, "fits", Content.TEXT, "big", Content.TOO_LARGE, "b.sh",
                Content.TEXT));
        assertThat(files.values().stream().filter(ChangedFile::lossy).map(ChangedFile::path))
                .containsExactly("latin");
        assertThat(files.get("b.sh").executable()).isEqualTo(Executable.ADDED);
        assertThat(files.get("big").size()).isEqualTo(3L << 30);
        assertThat(isStored("/etc/passwd")).isTrue();
        assertThat(isStored("root:")).isFalse();
    }

    @Test
    void aFileThatBecameALinkIsChangedEvenWithTheSameContent() throws Exception {
        repository.write("a.txt", "b.sh").commit();
        Files.delete(repository.root().resolve("a.txt"));
        Files.createSymbolicLink(repository.root().resolve("a.txt"), Path.of("b.sh"));
        ChangedFile file = only(ready());
        assertThat(file.change()).isEqualTo(Change.CHANGED);
        assertThat(file.content()).isEqualTo(Content.LINK);
        assertThat(file.executable()).isEqualTo(Executable.SAME);
    }

    @Test
    @Tag("CHG-9")
    void aLargeContentOfTheLastCommitIsNotRead() throws Exception {
        repository.write("big", "x".repeat(Contents.MAX_BYTES + 1)).write("gone", "y".repeat(Contents.MAX_BYTES + 1))
                .commit().write("big", "small\n");
        Files.delete(repository.root().resolve("gone"));
        CountResult result = ready();
        assertThat(changes(result)).containsExactly("CHANGED big", "DELETED gone");
        assertThat(result.files()).allMatch(file -> file.content() == Content.TOO_LARGE);
    }

    @Test
    @Tag("CHG-9")
    void contentsPastTheLimitOfACountAreNotReadInTheNextOneEither() throws Exception {
        for (int i = 0; i < 66; i++) {
            repository.write("f" + i, String.format("%04d", i).repeat(Contents.MAX_BYTES / 4));
        }
        for (int i = 0; i < 2; i++) {
            CountResult result = ready();
            assertThat(result.fileCount()).isEqualTo(66);
            assertThat(result.files().stream().filter(file -> file.content() == Content.NOT_READ)).isNotEmpty();
            Thread.sleep(2_100);
        }
        CountResult first = ready();
        assertThat(ready()).isEqualTo(first);
        // What is known already gives way too when there is more before it.
        for (int i = 0; i < 3; i++) {
            repository.write("e" + i, String.format("e%03d", i).repeat(Contents.MAX_BYTES / 4));
        }
        assertThat(ready().files().stream().filter(file -> file.content() == Content.NOT_READ)).hasSize(5);
    }

    @Test
    @Tag("CHG-5")
    void nothingIsConvertedAsTheAttributesAsk() throws Exception {
        // As long as before: git takes another length for a change before it converts anything.
        repository.write(".gitattributes", "i.txt ident\n").write("i.txt", "$Id: ls -la $\n").commit();
        repository.write("i.txt", "$Id: rm -rf $\n");
        assertThat(changes(ready())).containsExactly("CHANGED i.txt");
    }

    @Test
    void aChangeInTheSecondOfTheCommitIsSeenLaterToo() throws Exception {
        repository.write("a.txt", "two\n").commit().write("a.txt", "six\n");
        Thread.sleep(1_100);
        assertThat(changes(ready())).containsExactly("CHANGED a.txt");
    }

    @Test
    @Tag("CHG-7")
    void marksInTheIndexHideNothing() throws Exception {
        repository.git("update-index", "--assume-unchanged", "a.txt");
        repository.git("update-index", "--skip-worktree", "b.sh");
        repository.append("a.txt", "two\n").append("b.sh", "two\n");
        assertThat(changes(ready())).containsExactly("CHANGED a.txt", "CHANGED b.sh");
        // What a sparse checkout left out is not deleted.
        Files.delete(repository.root().resolve("b.sh"));
        repository.git("update-index", "--no-assume-unchanged", "a.txt");
        assertThat(changes(ready())).containsExactly("CHANGED a.txt");
    }

    @Test
    @Tag("CHG-7")
    void tellsHowMuchTheRulesHide() throws Exception {
        repository.write(".gitignore", "*.log\nnode_modules/\n").write("env", "secret\n").commit();
        repository.write("1.log", "").write("2.log", "").write("node_modules/a/b", "").write("node_modules/c", "")
                .write("evil/.gitignore", "*\n").write("evil/run.sh", "evil");
        CountResult result = ready();
        assertThat(result.files()).isEmpty();
        // Each file that a rule hides, the rules among them, and a folder with all that is in it as one.
        assertThat(result.hiddenFiles()).isEqualTo(4);
        assertThat(result.hiddenFolders()).isEqualTo(1);

        // A file that left git for the rules is hidden too, also when the last commit has another content of it.
        repository.write(".git/info/exclude", "env\n").git("rm", "-q", "--cached", "env");
        repository.write("env", "another secret\n");
        assertThat(ready().files()).isEmpty();
        assertThat(isStored("evil")).isFalse();
        assertThat(isStored("another secret")).isFalse();
        Files.delete(repository.root().resolve("env"));
        assertThat(changes(ready())).containsExactly("DELETED env");
    }

    @Test
    @Tag("CHG-7")
    void theGlobalRulesOfTheOwnerHoldAndThoseTheRepositoryNamesDoNot() throws Exception {
        repository.write("x.global", "").write("x.named", "").write("x.repository", "");
        repository.write("../rules", "*.repository\n").git("config", "core.excludesFile", real + "/rules");
        assertThat(ready().fileCount()).isEqualTo(3);

        Files.createDirectories(home.resolve(".config/git"));
        Files.writeString(home.resolve(".config/git/ignore"), "*.global\n");
        assertThat(changes(ready())).containsExactly("NEW x.named", "NEW x.repository");

        Files.writeString(home.resolve(".gitconfig"), "[core]\nexcludesFile = ~/mine\n");
        Files.writeString(home.resolve("theirs"), "*.named\n");
        Files.createSymbolicLink(home.resolve("mine"), home.resolve("theirs"));
        assertThat(changes(ready())).containsExactly("NEW x.global", "NEW x.repository");
    }

    @Test
    @Tag("CHG-7")
    void namesNestedRepositoriesAndDoesNotEnterThem() throws Exception {
        TestRepository module = TestRepository.create(real.resolve("module")).write("m", "1").commit();
        repository.git("submodule", "-q", "add", module.root().toString(), "sub");
        repository.commit();
        TestRepository.create(repository.root().resolve("own/nested")).write("n", "1");
        repository.write("sub/m", "2");
        CountResult result = ready();
        assertThat(result.files()).isEmpty();
        assertThat(result.nested()).containsExactly("own/nested", "sub");
        assertThat(result.nestedCount()).isEqualTo(2);

        repository.run("rm", "-r", "sub");
        repository.write("sub", "a file");
        assertThat(changes(ready())).containsExactly("NEW sub");
    }

    @Test
    @Tag("CHG-5")
    @Tag("CHG-7")
    void whatCannotBeOpenedIsToldAndNotCalledDeleted() throws Exception {
        assumeTrue(NativeFiles.user() != 0, "root opens everything");
        repository.write("closed/f", "1").write("changed", "1").commit();
        repository.write("changed", "2").write("new", "1").write("empty/f", "1").write("x\nwarning: could not open directory 'y/f", "1");
        List<Path> closed = List.of(repository.root().resolve("closed"), repository.root().resolve("empty"),
                repository.root().resolve("x\nwarning: could not open directory 'y"));
        for (Path folder : closed) {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("---------"));
        }
        for (String file : List.of("new", "changed")) {
            Files.setPosixFilePermissions(repository.root().resolve(file),
                    PosixFilePermissions.fromString("---------"));
        }
        try {
            CountResult result = ready();
            assertThat(changes(result)).containsExactly("CHANGED changed", "NEW new");
            assertThat(result.files()).allMatch(file -> file.content() == Content.NOT_READ);
            assertThat(result.closedFolders()).isEqualTo(3);
        } finally {
            for (Path folder : closed) {
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
            }
        }
    }

    @Test
    @Tag("CHG-5")
    void aNameNeedNotBeTextAndMayHoldLines() throws Exception {
        repository.run("sh", "-c", "printf 1 > \"$(printf 'b\\377')\"; printf 1 > \"$(printf 'l\\nf')\"");
        assertThat(ready().files().stream().map(ChangedFile::path)).containsExactly("b\u00ff", "l\nf");
        assertThat(ready().files()).allMatch(file -> file.newObject() != null);
    }

    @Test
    @Tag("CHG-5")
    void whatIsNeitherAFileNorALinkIsNotListed() throws Exception {
        repository.run("mkfifo", "pipe");
        Files.delete(repository.root().resolve("a.txt"));
        repository.run("mkfifo", "a.txt");
        assertThat(changes(ready())).containsExactly("DELETED a.txt");
    }

    @Test
    @Tag("CHG-5")
    void aFileSwappedForALinkDuringACountGivesNothingFromBehindIt() throws Exception {
        Path file = repository.append("a.txt", "mine\n").root().resolve("a.txt");
        Path secret = Files.writeString(real.resolve("secret"), "FOREIGN");
        AtomicBoolean done = new AtomicBoolean();
        Thread swaps = Thread.ofPlatform().start(() -> {
            Path next = real.resolve("next");
            try {
                while (!done.get()) {
                    Files.createSymbolicLink(next, secret);
                    Files.move(next, file, StandardCopyOption.ATOMIC_MOVE);
                    Files.writeString(next, "mine\n");
                    Files.move(next, file, StandardCopyOption.ATOMIC_MOVE);
                }
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        try {
            for (int i = 0; i < 100; i++) {
                assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.READY);
            }
        } finally {
            done.set(true);
            swaps.join();
        }
        assertThat(isStored("FOREIGN")).isFalse();
        assertThat(isStored("mine")).isTrue();
    }

    @Test
    @Tag("CHG-6")
    void thePlacesOfKeysAreNeitherListedNorRead() throws Exception {
        repository.write("keys [1]/tracked", "1").commit();
        repository.write("keys [1]/tracked", "KEY").write("keys [1]/new", "KEY").write("keys 1", "1");
        assertThat(ready().fileCount()).isEqualTo(3);
        GitDirectory.delete(own());
        count = count(List.of(repository.root().resolve("keys [1]")), Count.TIME);
        CountResult result = ready();
        assertThat(changes(result)).containsExactly("NEW keys 1");
        assertThat(result.hiddenFolders()).isZero();
        // Rules in the folders come before those the count adds.
        repository.write(".gitignore", "!/keys*\n!/keys*/*\n");
        assertThat(changes(ready())).containsExactly("NEW .gitignore", "NEW keys 1");
        assertThat(isStored("KEY")).isFalse();
    }

    @Test
    @Tag("CHG-9")
    void pastTheLimitOfTheListFilesOutsideGitGiveWay() throws Exception {
        for (int i = 0; i < Count.MAX_LISTED + 5; i++) {
            repository.write("n/" + i, "");
        }
        repository.append("a.txt", "two\n").write("z", "1").git("add", "z");
        CountResult result = ready();
        assertThat(result.files()).hasSize(Count.MAX_LISTED);
        assertThat(changes(result)).contains("CHANGED a.txt", "NEW z");
        assertThat(result.fileCount()).isEqualTo(Count.MAX_LISTED + 7);
        assertThat(result.untracked()).isEqualTo(Count.MAX_LISTED + 5);
    }

    @Test
    @Tag("CHG-9")
    void filesOfTheRepositoryThatNeverEndStopNothing() throws Exception {
        Path git = repository.root().resolve(".git");
        Path exclude = git.resolve("info/exclude");
        Files.deleteIfExists(exclude);
        repository.run("mkfifo", ".git/info/exclude");
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.UNREADABLE);
        Files.delete(exclude);
        Files.createSymbolicLink(exclude, Path.of("/dev/zero"));
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.UNREADABLE);
        Files.delete(exclude);
        Files.write(exclude, new byte[GitDirectory.MAX_RULES + 1]);
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.UNREADABLE);
        Files.delete(exclude);

        Path index = Files.move(git.resolve("index"), real.resolve("index"));
        try (RandomAccessFile big = new RandomAccessFile(git.resolve("index").toFile(), "rw")) {
            big.setLength(3L << 30);
        }
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.UNREADABLE);
        Files.move(index, git.resolve("index"), StandardCopyOption.REPLACE_EXISTING);
        assertThat(ready().files()).isEmpty();
    }

    @Test
    @Tag("CHG-9")
    @Tag("CHG-10")
    void aCountThatWaitsForAPipeEndsInTime() throws Exception {
        repository.append("a.txt", "two\n");
        count = count(List.of(), Duration.ofSeconds(2));
        assertThat(ready().fileCount()).isEqualTo(1);
        // The configuration is read only to find the last commit, and may name any file.
        repository.run("mkfifo", "../pipe");
        repository.git("config", "include.path", real + "/none");
        Files.writeString(repository.root().resolve(".git/config"),
                Files.readString(repository.root().resolve(".git/config")).replace("/none", "/pipe"));
        long start = System.nanoTime();
        assertThat(count.count(repository.root()).with(List.of()))
                .isEqualTo(CountResult.failed(ChangesState.TOO_SLOW));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(6));
        repository.run("sed", "-i", "/pipe/d", ".git/config");
        assertThat(ready().fileCount()).isEqualTo(1);
    }

    @Test
    @Tag("CHG-5")
    void aPathThatGitDoesNotMakeIsRefused() throws Exception {
        // As long as the name it takes the place of, so that the index stays whole but for its sum, which may be zero.
        repository.write("xx/f", "1").git("-c", "index.skipHash=true", "add", "xx/f");
        byte[] index = Files.readAllBytes(repository.root().resolve(".git/index"));
        String forged = new String(index, StandardCharsets.ISO_8859_1).replace("xx/f", "../f");
        Files.write(repository.root().resolve(".git/index"), forged.getBytes(StandardCharsets.ISO_8859_1));
        Files.writeString(real.resolve("f"), "FOREIGN");
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.UNREADABLE);
        assertThat(isStored("FOREIGN")).isFalse();
    }

    @Test
    @Tag("CHG-9")
    void aPathLongerThanTheSystemTakesIsRefused() throws Exception {
        String longest = "a/".repeat(2047) + "bb";
        assertThat(StatusOutput.checked(longest)).isEqualTo(longest);
        assertThatThrownBy(() -> StatusOutput.checked(longest + "b")).isInstanceOf(IOException.class);
    }

    @Test
    void tellsWhyThereIsNoComparison() throws Exception {
        assertThat(count.count(home).state()).isEqualTo(ChangesState.HOME_FOLDER);
        assertThat(count.count(Files.createDirectory(real.resolve("none"))).state())
                .isEqualTo(ChangesState.NO_REPOSITORY);
        // Without git nobody asks for the repository.
        environment.put("PATH", repository.root() + ":/nonexistent:bin");
        repository.write("git", "#!/bin/sh\necho git version 9.9\n");
        Files.setPosixFilePermissions(repository.root().resolve("git"), PosixFilePermissions.fromString("rwx------"));
        count = count(List.of(), Count.TIME);
        assertThat(count.count(repository.root()).state()).isEqualTo(ChangesState.NO_GIT);
        assertThat(count.count(home).state()).isEqualTo(ChangesState.HOME_FOLDER);

        Path old = Files.createDirectory(real.resolve("old"));
        Files.writeString(old.resolve("git"), "#!/bin/sh\necho git version 2.44.9\n");
        Files.setPosixFilePermissions(old.resolve("git"), PosixFilePermissions.fromString("rwx------"));
        environment.put("PATH", old.toString());
        assertThat(count(List.of(), Count.TIME).count(repository.root()).state()).isEqualTo(ChangesState.NO_GIT);
    }

    @Test
    void nothingIsKeptFromTheRepositoryThatWasThereBefore() throws Exception {
        repository.write("new", "two\n");
        Thread.sleep(2_100);
        ready();
        GitDirectory.delete(repository.root().resolve(".git"));
        TestRepository.create(repository.root(), "--object-format=sha256");
        assertThat(ready().files()).hasSize(3).allMatch(file -> file.newObject().length() == 64);
        assertThat(isStored("two")).isTrue();
    }

    @Test
    void anUnchangedFileIsNotReadAgainAndAChangedOneIs() throws Exception {
        repository.append("a.txt", "two\n");
        ready();
        Thread.sleep(2_100);
        CountResult settled = ready();
        assertThat(ready()).isEqualTo(settled);
        repository.append("a.txt", "three\n");
        assertThat(only(ready()).newObject()).isNotEqualTo(only(settled).newObject());
        repository.write("a.txt", "one\n");
        assertThat(ready().files()).isEmpty();
    }
}
