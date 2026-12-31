package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.InstantSource;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * A repository that names a program wherever git may run one. Plain git is asked too: a program it does not run would
 * prove nothing.
 */
@Tag("CHG-3")
@Timeout(60)
class HostileRepositoryTest {

    @TempDir
    Path temp;

    private Path marks;
    private Path bin;
    private TestRepository repository;

    @BeforeEach
    void repository() throws Exception {
        Path real = temp.toRealPath();
        marks = Files.createDirectory(real.resolve("marks"));
        bin = Files.createDirectory(real.resolve("bin"));
        TestRepository module = TestRepository.create(real.resolve("module")).write("s", "1").commit();
        repository = TestRepository.create(real.resolve("work")).write("a.f", "one\n").write("a.p", "one\n")
                .write("a.t", "one\n").write("a.x", "one\n").write("a.txt", "one\n").write("old", "one\ntwo\nthree\n");
        repository.git("submodule", "-q", "add", module.root().toString(), "sub");
        repository.commit();

        repository.write(".gitattributes",
                "*.f filter=evil\n*.p filter=process\n*.t diff=text\n*.x diff=command\n");
        repository.git("config", "core.fsmonitor", program("fsmonitor", ""));
        repository.git("config", "filter.evil.clean", program("filter", "cat"));
        repository.git("config", "filter.process.process", program("process", ""));
        repository.git("config", "diff.text.textconv", program("textconv", "cat \"$1\""));
        repository.git("config", "diff.command.command", program("command", ""));
        repository.git("config", "diff.external", program("external", ""));
        Files.createDirectories(repository.root().resolve(".git/hooks"));
        Files.copy(Path.of(program("hook", "")), repository.root().resolve(".git/hooks/post-index-change"));
        TestRepository sub = new TestRepository(repository.root().resolve("sub"));
        sub.git("config", "core.fsmonitor", program("sub_fsmonitor", ""));
        sub.git("config", "filter.evil.clean", program("sub_filter", "cat"));
        sub.write(".gitattributes", "* filter=evil\n").write("s", "2");
        for (String name : List.of("a.f", "a.p", "a.t", "a.x", "a.txt")) {
            repository.write(name, "two\n");
        }
        Files.move(repository.root().resolve("old"), repository.root().resolve("new"));
        ran();
    }

    /** A program that leaves a mark when it runs. */
    private String program(String name, String then) throws IOException {
        Path program = Files.writeString(bin.resolve(name), "#!/bin/sh\ntouch " + marks.resolve(name) + "\n" + then
                + "\n");
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwx------"));
        return program.toString();
    }

    /** The programs that ran since it was asked last. */
    private Set<String> ran() throws IOException {
        Set<String> names = new HashSet<>();
        try (Stream<Path> all = Files.list(marks)) {
            for (Path mark : all.collect(Collectors.toList())) {
                names.add(mark.getFileName().toString());
                Files.delete(mark);
            }
        }
        return names;
    }

    private CountResult count() throws IOException {
        return counter().count(repository.root());
    }

    private Count counter() throws IOException {
        Path home = Files.createDirectories(marks.resolveSibling("home"));
        return new Count(new RepositoryFinder(home, List.of(), NativeFiles.user()),
                Map.of("PATH", System.getenv("PATH"), "HOME", home.toString()), marks.resolveSibling("own"),
                Count.TIME, InstantSource.system());
    }

    @Test
    void aCountRunsNoProgramOfTheRepositoryAndChangesNothingInIt() throws Exception {
        Path index = repository.root().resolve(".git/index");
        byte[] before = Files.readAllBytes(index);
        CountResult result = count();
        assertThat(ran()).isEmpty();
        assertThat(result.state()).isEqualTo(ChangesState.READY);
        assertThat(result.files().stream().map(ChangedFile::path)).containsExactly(".gitattributes", "a.f", "a.p",
                "a.t", "a.txt", "a.x", "new");
        assertThat(result.files().getLast().change()).isEqualTo(ChangedFile.Change.RENAMED);
        assertThat(Files.readAllBytes(index)).isEqualTo(before);
        assertThat(index.resolveSibling("index.lock")).doesNotExist();

        repository.run("sh", "-c", "git status >/dev/null 2>&1; git diff HEAD >/dev/null 2>&1;"
                + "git config --unset diff.external; git diff HEAD >/dev/null 2>&1; true");
        assertThat(ran()).contains("fsmonitor", "filter", "process", "textconv", "command", "external", "hook",
                "sub_fsmonitor", "sub_filter");
    }

    @Test
    void theLinesOfAFileRunNoProgramOfTheRepository() throws Exception {
        Count count = counter();
        CountResult result = count.count(repository.root());
        // What the repository names once the count is over counts too.
        repository.write(".gitattributes", "* diff=text filter=evil\n");
        ran();
        for (ChangedFile file : result.files()) {
            assertThat(count.lines(file, Deadline.in(Count.LINES_TIME))).isNotEmpty();
        }
        assertThat(ran()).isEmpty();
        repository.run("sh", "-c", "git config --unset diff.external; git diff HEAD >/dev/null 2>&1; true");
        assertThat(ran()).contains("textconv");
    }

    @Test
    void anObjectThatIsMissingIsNotFetched() throws Exception {
        String object = "5626abf0f72e58d7a153368ba57db4c673c0e171";
        Files.delete(repository.root().resolve(".git/objects/56").resolve(object.substring(2)));
        repository.git("config", "core.repositoryformatversion", "1");
        repository.git("config", "extensions.partialClone", "origin");
        repository.git("config", "remote.origin.url", marks.resolveSibling("module").toString());
        repository.git("config", "remote.origin.promisor", "true");
        repository.git("config", "remote.origin.uploadpack", program("fetch", ""));
        CountResult result = count();
        assertThat(ran()).isEmpty();
        assertThat(result.files()).filteredOn(file -> file.path().startsWith("a."))
                .allMatch(file -> file.content() == ChangedFile.Content.NOT_READ);

        repository.run("sh", "-c", "git cat-file -p " + object + " >/dev/null 2>&1; true");
        assertThat(ran()).contains("fetch");
    }
}
