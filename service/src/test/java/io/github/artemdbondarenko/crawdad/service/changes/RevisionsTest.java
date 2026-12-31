package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIOException;

import io.github.artemdbondarenko.crawdad.service.changes.FileLine.Change;
import io.github.artemdbondarenko.crawdad.service.changes.Revisions.UnknownRevisionException;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Counts a repository made with the git of the machine and asks for the lines of its files. */
@Tag("CHG-12")
@Timeout(60)
class RevisionsTest {

    @TempDir
    Path temp;

    private Path real;
    private Count count;
    private Revisions revisions;
    private TestRepository repository;

    @BeforeEach
    void repository() throws Exception {
        real = temp.toRealPath();
        Path home = Files.createDirectory(real.resolve("home"));
        count = new Count(new RepositoryFinder(home, List.of(), NativeFiles.user()),
                Map.of("PATH", System.getenv("PATH"), "HOME", home.toString()), real.resolve("own"), Count.TIME,
                InstantSource.system());
        revisions = new Revisions(count);
        repository = TestRepository.create(real.resolve("work")).write("a.txt", "one\ntwo\nthree\n").commit();
    }

    private String counted() throws IOException {
        assertThat(revisions.add(count.count(repository.root()))).isTrue();
        revisions.tidy();
        assertThat(revisions.current().result().state()).isEqualTo(ChangesState.READY);
        return revisions.current().name();
    }

    /** The lines of the file {@code path} in short, such as {@code +two}. */
    private List<String> lines(String revision, String path) throws Exception {
        List<String> paths = revisions.find(revision).result().files().stream().map(ChangedFile::path).toList();
        return revisions.lines(revision, paths.indexOf(path), Deadline.in(Count.LINES_TIME)).stream()
                .flatMap(List::stream)
                .map(line -> (line.change() == Change.SAME ? " " : line.change() == Change.ADDED ? "+" : "-")
                        + line.text()).toList();
    }

    private List<Path> objects() throws IOException {
        try (Stream<Path> all = Files.walk(real.resolve("own/git/objects"))) {
            return all.filter(Files::isRegularFile).filter(path -> !path.endsWith("alternates")).toList();
        }
    }

    @Test
    void givesTheOldAndTheNewLinesInOneText() throws Exception {
        repository.write("gone", "g\n").write("moved", "1\n2\n3\n4\n5\n").write("run", "r\n").write("ends", "1\n2\n")
                .write("empty", "").commit();
        repository.write("a.txt", "one\n2\nthree\nfour").write("new", "n\n\n").write("ends", "1\r\n2\r\n");
        Files.delete(repository.root().resolve("gone"));
        Files.delete(repository.root().resolve("empty"));
        Files.delete(repository.root().resolve("moved"));
        repository.write("moved2", "1\n2\n3\n4\nfive\n");
        repository.run("chmod", "+x", "run");
        Files.createSymbolicLink(repository.root().resolve("link"), Path.of("/etc/passwd"));

        String revision = counted();
        assertThat(lines(revision, "a.txt")).containsExactly(" one", "-two", "+2", " three", "+four");
        assertThat(lines(revision, "new")).containsExactly("+n", "+");
        assertThat(lines(revision, "gone")).containsExactly("-g");
        assertThat(lines(revision, "empty")).isEmpty();
        assertThat(lines(revision, "moved2")).containsExactly(" 1", " 2", " 3", " 4", "-5", "+five");
        assertThat(lines(revision, "run")).containsExactly(" r");
        assertThat(lines(revision, "ends")).containsExactly(" 1", " 2");
        assertThat(lines(revision, "link")).containsExactly("+/etc/passwd");
    }

    @Test
    void linesThatLookLikeAnAnswerOfGitAreLines() throws Exception {
        repository.write("a.txt", "@@ -1 +1 @@\n\\ No newline\n-x\n+y\n\u0001\n").commit()
                .write("a.txt", "@@ -1 +1 @@\n\\ No newline\n-x\n+z\n\u0001\n--- a\n");
        assertThat(lines(counted(), "a.txt")).containsExactly(" @@ -1 +1 @@", " \\ No newline", " -x", "-+y", "++z",
                " \u0001", "+--- a");
    }

    @Test
    void aLongFileIsWholeAndWhatIsNotUtf8IsMarked() throws Exception {
        String far = "same\n".repeat(9_000);
        repository.write("a.txt", "first\n" + far + "last\n").commit().write("a.txt", "1st\n" + far + "end\n");
        Files.write(repository.root().resolve("latin"), new byte[] {'a', (byte) 0xe9, '\n'});
        String revision = counted();
        assertThat(lines(revision, "a.txt")).hasSize(9_004).startsWith("-first", "+1st", " same")
                .endsWith(" same", "-last", "+end");
        assertThat(lines(revision, "latin")).containsExactly("+a\ufffd");
    }

    @Test
    void theLinesAreThoseOfTheCountWhateverIsOnTheDiskByNow() throws Exception {
        repository.append("a.txt", "four\n");
        String first = counted();
        repository.append("a.txt", "five\n");
        assertThat(lines(first, "a.txt")).endsWith("+four");
        String second = counted();
        assertThat(lines(first, "a.txt")).endsWith("+four");
        assertThat(lines(second, "a.txt")).endsWith("+four", "+five");
        repository.append("a.txt", "six\n");
        String third = counted();
        assertThatExceptionOfType(UnknownRevisionException.class).isThrownBy(() -> revisions.find(first));
        assertThat(lines(second, "a.txt")).endsWith("+five");
        assertThat(lines(third, "a.txt")).endsWith("+six");
    }

    @Test
    void aNameIsNeverGivenTwice() throws Exception {
        List<String> names = new ArrayList<>(List.of(counted()));
        assertThat(revisions.add(count.count(repository.root()))).isFalse();
        assertThat(revisions.current().name()).isEqualTo(names.getFirst());
        repository.append("a.txt", "x\n");
        names.add(counted());
        repository.write("a.txt", "one\ntwo\nthree\n");
        names.add(counted());
        revisions = new Revisions(count);
        assertThat(revisions.current().result().state()).isEqualTo(ChangesState.COUNTING);
        assertThat(revisions.current().name()).isNull();
        names.add(counted());
        assertThat(names).doesNotHaveDuplicates();
    }

    @Test
    void whatHasNoLinesOrIsNotThereIsRefused() throws Exception {
        repository.write("zero", "a\0");
        String revision = counted();
        assertThatIOException().isThrownBy(() -> revisions.lines(revision, 0, Deadline.in(Count.LINES_TIME)));
        for (int file : new int[] {-1, 1}) {
            assertThatExceptionOfType(UnknownRevisionException.class)
                    .isThrownBy(() -> revisions.lines(revision, file, Deadline.in(Count.LINES_TIME)));
        }
    }

    @Test
    @Tag("CHG-10")
    void aFailureTakesThePlaceOfTheResultButItsLinesCanStillBeRead() throws Exception {
        repository.append("a.txt", "four\n");
        String before = counted();
        assertThat(revisions.add(CountResult.failed(ChangesState.TOO_SLOW))).isTrue();
        assertThat(revisions.add(CountResult.failed(ChangesState.UNREADABLE))).isTrue();
        assertThat(revisions.current().name()).isNull();
        assertThat(revisions.current().result().state()).isEqualTo(ChangesState.UNREADABLE);
        assertThat(lines(before, "a.txt")).endsWith("+four");
    }

    @Test
    @Tag("CHG-10")
    void aFailureBeforeAnythingWasKeptIsAResult() throws Exception {
        assertThat(revisions.add(count.count(Files.createDirectory(real.resolve("none"))))).isTrue();
        revisions.tidy();
        assertThat(revisions.current().result().state()).isEqualTo(ChangesState.NO_REPOSITORY);
        assertThat(revisions.current().name()).isNull();
    }

    @Test
    @Tag("CHG-15")
    void contentsThatNoRevisionNeedsAreDeleted() throws Exception {
        for (int i = 0; i < 5; i++) {
            repository.write("a.txt", "content " + i + "\n").write("b" + i, "b" + i);
            counted();
        }
        // The content of each b file, and the two last ones of a.txt.
        assertThat(objects()).hasSize(5 + 2);
        repository.commit();
        counted();
        countNothing();
        assertThat(objects()).isEmpty();
    }

    /** One more result, with nothing in it to keep. */
    private void countNothing() throws Exception {
        repository.write("empty/.git/HEAD", "ref: refs/heads/main\n");
        repository.run("git", "init", "-q", "empty");
        counted();
    }

    @Test
    @Tag("CHG-15")
    void aContentThatWasDeletedIsReadAgainWhenItIsNeeded() throws Exception {
        repository.append("a.txt", "four\n");
        Thread.sleep(2_100);
        String revision = counted();
        assertThat(revisions.add(count.count(repository.root()))).isFalse();
        // As when the owner took back the trust in the folder.
        count.keep(Set.of());
        assertThatIOException().isThrownBy(() -> lines(revision, "a.txt"));
        count.count(repository.root());
        assertThat(lines(revision, "a.txt")).endsWith("+four");
    }

    @Test
    @Tag("CHG-15")
    void whatIsKeptStaysUnderTheLimit() throws Exception {
        GitProcess git = new GitProcess(GitProgram.find(System.getenv("PATH"), real).orElseThrow(),
                Deadline.in(Count.TIME));
        long reserve = 8L * 1024 * 1024;
        GitDirectory directory = new GitDirectory(real.resolve("small"), Map.of(), reserve + 40_000);
        Repository found = new Repository(repository.root(), repository.root().resolve(".git"),
                repository.root().resolve(".git"), List.of());
        directory.prepare(found, "", git);
        byte[] random = new byte[15_000];
        new Random(1).nextBytes(random);
        String first = directory.store(random);
        random[0]++;
        String second = directory.store(random);
        assertThat(directory.has(first)).isTrue();
        assertThat(directory.has(second)).isTrue();
        // One that is there takes no room again.
        assertThat(directory.store(random)).isEqualTo(second);
        random[0]++;
        assertThat(directory.store(random)).isNull();
        directory.keep(Set.of(first));
        assertThat(directory.has(second)).isFalse();
        assertThat(directory.store(random)).isNotNull();

        // An index that grew pushes the contents out.
        for (int i = 0; i < 200; i++) {
            repository.write("many/" + i, "");
        }
        repository.git("add", "many");
        directory.prepare(found, "", git);
        assertThat(directory.has(first)).isFalse();
    }
}
