package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.artemdbondarenko.crawdad.service.changes.RepositoryFinder.NoRepositoryException;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The repositories are laid out by hand: what matters is what the agent can write, not what git would. */
@Tag("CHG-2")
@Timeout(20)
class RepositoryFinderTest {

    @TempDir
    Path temp;

    private Path real;
    private Path home;
    private Path main;
    private RepositoryFinder finder;

    @BeforeEach
    void folders() throws IOException {
        real = temp.toRealPath();
        home = Files.createDirectory(real.resolve("home"));
        main = repository(real.resolve("main"));
        finder = finder(List.of());
    }

    private RepositoryFinder finder(List<Path> closed) {
        return new RepositoryFinder(home, closed, NativeFiles.user());
    }

    private static Path repository(Path root) throws IOException {
        Files.createDirectories(root.resolve(".git/objects"));
        return root;
    }

    /** A worktree of {@code main} as {@code git worktree add} leaves it. */
    private Path worktree(String name) throws IOException {
        Path tree = Files.createDirectory(real.resolve(name));
        Path entry = Files.createDirectories(main.resolve(".git/worktrees").resolve(name));
        Files.writeString(tree.resolve(".git"), "gitdir: " + entry + "\n");
        Files.writeString(entry.resolve("gitdir"), tree.resolve(".git") + "\n");
        Files.writeString(entry.resolve("commondir"), "../..\n");
        return tree;
    }

    private ChangesState refused(Path folder) {
        return refused(finder, folder);
    }

    private static ChangesState refused(RepositoryFinder finder, Path folder) {
        return catchThrowableOfType(NoRepositoryException.class, () -> finder.find(folder)).state();
    }

    @Test
    void findsTheNearestRepositoryAbove() throws Exception {
        Path git = main.resolve(".git");
        Repository found = new Repository(main, git, git, List.of());
        assertThat(finder.find(main)).isEqualTo(found);
        Path sub = Files.createDirectories(main.resolve("a/b"));
        assertThat(finder.find(sub)).isEqualTo(found);
        assertThat(finder.find(Files.createSymbolicLink(real.resolve("link"), sub))).isEqualTo(found);

        repository(main.resolve("a"));
        assertThat(finder.find(sub).root()).isEqualTo(main.resolve("a"));
    }

    @Test
    void findsTheMainRepositoryOfALinkedWorktree() throws Exception {
        Path tree = worktree("tree");
        Path entry = main.resolve(".git/worktrees/tree");
        Repository found = new Repository(tree, entry, main.resolve(".git"), List.of());
        assertThat(finder.find(tree)).isEqualTo(found);

        // Git writes the paths relative to each other when it is asked to.
        Files.writeString(tree.resolve(".git"), "gitdir: ../main/.git/worktrees/tree\n");
        Files.writeString(entry.resolve("gitdir"), "../../../../tree/.git\n");
        assertThat(finder.find(tree)).isEqualTo(found);
    }

    @Test
    @Tag("CHG-1")
    void aFolderWithoutARepository() throws IOException {
        assertThat(refused(Files.createDirectory(real.resolve("none")))).isEqualTo(ChangesState.NO_REPOSITORY);
    }

    @Test
    @Tag("CHG-1")
    void theHomeFolderAndTheFoldersAboveItAreNotLookedAt() throws Exception {
        repository(home);
        repository(real);
        assertThat(refused(home)).isEqualTo(ChangesState.HOME_FOLDER);
        assertThat(refused(real)).isEqualTo(ChangesState.HOME_FOLDER);
        assertThat(refused(Files.createSymbolicLink(real.resolve("link"), home))).isEqualTo(ChangesState.HOME_FOLDER);
        assertThat(finder.find(repository(home.resolve("project"))).root()).isEqualTo(home.resolve("project"));
    }

    @Test
    void aWorktreeEntryThatDoesNotPointBackIsForeign() throws IOException {
        worktree("tree");
        Path other = Files.createDirectory(real.resolve("other"));
        Files.writeString(other.resolve(".git"), "gitdir: " + main.resolve(".git/worktrees/tree") + "\n");
        assertThat(refused(other)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
        Files.writeString(other.resolve(".git"), "gitdir: " + main.resolve(".git") + "\n");
        assertThat(refused(other)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
        Files.writeString(other.resolve(".git"), "gitdir: /\n");
        assertThat(refused(other)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
    }

    @Test
    void anEntryForgedInTheWorkingFolderIsForeign() throws IOException {
        Path work = Files.createDirectory(real.resolve("work"));
        Path entry = Files.createDirectories(work.resolve("fake/worktrees/x"));
        Files.writeString(work.resolve(".git"), "gitdir: " + entry + "\n");
        Files.writeString(entry.resolve("gitdir"), work.resolve(".git") + "\n");
        Files.writeString(entry.resolve("commondir"), main.resolve(".git") + "\n");
        assertThat(refused(work)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);

        Files.writeString(entry.resolve("commondir"), "../..\n");
        Files.createSymbolicLink(work.resolve("fake/objects"), main.resolve(".git/objects"));
        assertThat(refused(work)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
    }

    @Test
    void anEntryOutsideTheFolderOfWorktreesIsForeign() throws IOException {
        Path tree = worktree("tree");
        Path entry = Files.move(main.resolve(".git/worktrees"), main.resolve(".git/other")).resolve("tree");
        Files.writeString(tree.resolve(".git"), "gitdir: " + entry + "\n");
        assertThat(refused(tree)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
    }

    @Test
    void aGitDirectoryThatLeadsElsewhereIsForeign() throws IOException {
        Path linked = Files.createDirectory(real.resolve("linked"));
        Files.createSymbolicLink(linked.resolve(".git"), main.resolve(".git"));
        assertThat(refused(linked)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);

        Path common = repository(real.resolve("common"));
        Files.writeString(common.resolve(".git/commondir"), main.resolve(".git").toString());
        assertThat(refused(common)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);

        Path objects = Files.createDirectories(real.resolve("objects/.git")).getParent();
        Files.createSymbolicLink(objects.resolve(".git/objects"), main.resolve(".git/objects"));
        assertThat(refused(objects)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
    }

    @Test
    void aRepositoryOfAnotherUserIsForeign() throws IOException {
        RepositoryFinder stranger = new RepositoryFinder(home, List.of(), NativeFiles.user() + 1);
        assertThat(refused(stranger, main)).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
        assertThat(refused(stranger, worktree("tree"))).isEqualTo(ChangesState.FOREIGN_REPOSITORY);
    }

    @Test
    void aBrokenRepositoryIsUnreadableAndTheOneAboveIsNotTaken() throws Exception {
        Path inner = Files.createDirectories(main.resolve("inner/.git")).getParent();
        assertThat(refused(inner)).isEqualTo(ChangesState.UNREADABLE);

        Path file = Files.createDirectory(real.resolve("file"));
        for (String content : List.of("", "nonsense", "gitdir: a\0b", "gitdir: " + "a".repeat(10_000))) {
            Files.writeString(file.resolve(".git"), content);
            assertThat(refused(file)).as(content).isEqualTo(ChangesState.UNREADABLE);
        }
        assertThat(refused(real.resolve("not there"))).isEqualTo(ChangesState.UNREADABLE);
    }

    @Test
    @Tag("CHG-6")
    void thePlacesOfKeysAreClosed() throws Exception {
        Path keys = Files.createDirectories(main.resolve("a/keys"));
        Path link = Files.createSymbolicLink(real.resolve("keys"), keys);
        RepositoryFinder careful = finder(List.of(link, real.resolve("elsewhere")));
        assertThat(careful.find(main).closed()).containsExactly(keys);
        assertThat(refused(careful, keys)).isEqualTo(ChangesState.UNREADABLE);
        assertThat(refused(careful, Files.createDirectory(keys.resolve("sub")))).isEqualTo(ChangesState.UNREADABLE);
    }
}
