package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.Recent;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.What;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Counts a repository with a clock of its own; the times of the files are those of the system. */
@Tag("CHG-8")
@Timeout(60)
class RecentChangesTest {

    @TempDir
    Path temp;

    private Path real;
    private Path home;
    private Instant now;
    private Count count;
    private TestRepository repository;

    @BeforeEach
    void repository() throws Exception {
        real = temp.toRealPath();
        home = Files.createDirectory(real.resolve("home"));
        repository = TestRepository.create(real.resolve("work")).write(".gitignore", "*.log\n")
                .write("sub/deep/f", "1").commit();
        start();
        // Long after everything above was written.
        now = Instant.now().plus(Duration.ofHours(5));
    }

    private void start() {
        count = new Count(new RepositoryFinder(home, List.of(), NativeFiles.user()),
                new HashMap<>(Map.of("PATH", System.getenv("PATH"), "HOME", home.toString())), real.resolve("own"),
                Count.TIME, () -> now);
    }

    private List<Recent> recent(Path folder) {
        return count.count(folder).recent();
    }

    /** What changed in short, such as {@code GITIGNORE .gitignore}. */
    private List<String> changes() {
        return recent(repository.root()).stream().map(one -> one.what() + " " + one.path()).toList();
    }

    @Test
    void aRuleIsToldForAnHourAfterItChangedAndNoLonger() throws Exception {
        assertThat(changes()).isEmpty();
        Thread.sleep(20);
        Instant before = Instant.now();
        Thread.sleep(20);
        repository.append(".gitignore", "*.tmp\n");
        now = Instant.now();
        Recent told = recent(repository.root()).getFirst();
        assertThat(told.path()).isEqualTo(".gitignore");
        assertThat(told.changedAt()).isBetween(before, now);
        now = told.changedAt().plus(Duration.ofHours(1)).minusNanos(1);
        assertThat(changes()).contains("GITIGNORE .gitignore");
        now = now.plusNanos(1);
        assertThat(changes()).doesNotContain("GITIGNORE .gitignore");
    }

    @Test
    void aTimeInTheFutureCountsAsNowAndIsOverToo() {
        now = Instant.now().minus(Duration.ofDays(1));
        List<Recent> first = recent(repository.root());
        assertThat(first).extracting(Recent::changedAt).containsOnly(now);
        now = now.plusSeconds(60);
        assertThat(recent(repository.root())).isEqualTo(first);
        now = now.plus(Duration.ofHours(1));
        assertThat(changes()).isEmpty();
    }

    @Test
    void newMovedReplacedAndMissingRulesAreToldWhateverTheirTime() throws Exception {
        repository.write("old/.gitignore", "").write("old/x", "").write(".git/info/exclude", "").commit();
        assertThat(changes()).isEmpty();
        // Neither changes the status of the file in it.
        repository.run("mv", "old", "new");
        assertThat(changes()).containsExactlyInAnyOrder("GITIGNORE new/.gitignore", "GITIGNORE old/.gitignore");
        now = now.plus(Duration.ofHours(1));
        assertThat(changes()).isEmpty();

        repository.write("next", "*.log\n");
        Files.move(repository.root().resolve("next"), repository.root().resolve(".gitignore"),
                StandardCopyOption.REPLACE_EXISTING);
        assertThat(changes()).containsExactly("GITIGNORE .gitignore");
        now = now.plus(Duration.ofHours(1));
        Files.delete(repository.root().resolve(".git/info/exclude"));
        assertThat(changes()).containsExactly("EXCLUDE .git/info/exclude");
        // It is back: one entry, not two.
        repository.write(".git/info/exclude", "");
        assertThat(changes()).containsExactly("EXCLUDE .git/info/exclude");
    }

    @Test
    void rulesThatHideThemselvesAndGlobalOnesAreTold() throws Exception {
        assertThat(changes()).isEmpty();
        repository.write("evil/.gitignore", "*\n").write("evil/run.sh", "");
        Files.createDirectories(home.resolve(".config/git"));
        Path theirs = Files.writeString(home.resolve("theirs"), "");
        Files.createSymbolicLink(home.resolve(".config/git/ignore"), theirs);
        assertThat(changes()).containsExactly("GITIGNORE evil/.gitignore", "GLOBAL null");
        now = now.plus(Duration.ofHours(1));
        assertThat(changes()).isEmpty();
        // The file behind the link counts.
        Files.writeString(theirs, "x");
        now = Instant.now();
        assertThat(recent(repository.root())).filteredOn(one -> one.what() == What.GLOBAL)
                .singleElement().satisfies(one -> assertThat(one.changedAt()).isBeforeOrEqualTo(now));
    }

    @Test
    void aLinkWithTheNameOfARuleIsNoRule() throws Exception {
        assertThat(changes()).isEmpty();
        repository.write("rules", "");
        Files.createSymbolicLink(repository.root().resolve("sub/.gitignore"), Path.of("../rules"));
        assertThat(changes()).isEmpty();
    }

    @Test
    void rulesAboveTheWorkingFolderAreToldAndThoseBesideItAreNot() throws Exception {
        Path deep = repository.root().resolve("sub/deep");
        assertThat(recent(deep)).isEmpty();
        repository.write("sub/.gitignore", "").write("other/.gitignore", "").write("sub/deep/.gitignore", "")
                .write("sub/beside/.gitignore", "").append(".gitignore", "x\n");
        now = Instant.now();
        assertThat(recent(deep)).extracting(Recent::path).contains("../../.gitignore", "../.gitignore", ".gitignore")
                .allMatch(path -> List.of("../../.gitignore", "../.gitignore", ".gitignore",
                        "../../.git/info/exclude").contains(path));
    }

    @Test
    void aRuleThatHidesTheWholeFolderIsToldThoughThereIsNothingToCompare() throws Exception {
        Path build = Files.createDirectory(repository.root().resolve("build"));
        Files.writeString(build.resolve("f"), "");
        assertThat(recent(build)).isEmpty();
        repository.write("next", "build/\n").run("mv", "next", ".gitignore");
        CountResult result = count.count(build);
        assertThat(result.state()).isEqualTo(ChangesState.NO_REPOSITORY);
        assertThat(result.recent()).extracting(Recent::path).containsExactly("../.gitignore");
    }

    @Test
    void anotherRepositoryIsToldAndTheFirstOneIsNot() throws Exception {
        assertThat(changes()).isEmpty();
        repository.run("mv", ".git", "../kept");
        TestRepository.create(repository.root());
        assertThat(changes()).contains("REPOSITORY null");
        now = now.plus(Duration.ofHours(1));
        assertThat(changes()).isEmpty();
        // The service was started again and knows nothing of the one before.
        start();
        assertThat(changes()).isEmpty();
        // Made anew over the old one, it is the same.
        TestRepository.create(repository.root());
        assertThat(changes()).doesNotContain("REPOSITORY null");
    }

    @Test
    void aRepositoryWhereThereWasNoneIsTold() throws Exception {
        Path none = Files.createDirectory(real.resolve("none"));
        assertThat(count.count(none).recent()).isEmpty();
        TestRepository.create(none);
        assertThat(count.count(none).recent()).extracting(Recent::what).contains(What.REPOSITORY);
    }
}
