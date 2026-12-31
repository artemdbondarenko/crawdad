package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;

/**
 * Finds the repository of the working folder without git, since the agent may write its {@code .git}: git would follow
 * it to any other repository, and once told where a repository is, it no longer asks who owns it ({@code CHG-2}).
 */
final class RepositoryFinder {

    /** The folder cannot be compared, and why. */
    static final class NoRepositoryException extends Exception {

        private static final long serialVersionUID = 1L;
        private final ChangesState state;

        NoRepositoryException(ChangesState state) {
            super(state.name(), null, false, false);
            this.state = state;
        }

        ChangesState state() {
            return state;
        }
    }

    private static final String GIT = ".git";
    private static final String ENTRY = "gitdir: ";
    /** Longer than any path of the system. */
    private static final int MAX_POINTER = 8 * 1024;

    private final Path home;
    private final List<Path> closed;
    private final int user;

    /** {@code closed} are the places of {@code ADAPTER-45}; {@code user} is the id the repository has to belong to. */
    RepositoryFinder(Path home, List<Path> closed, int user) {
        this.home = home;
        this.closed = List.copyOf(closed);
        this.user = user;
    }

    /** Whether {@code workingFolder} is the home folder of the user, or holds it; reads nothing in it. */
    boolean isHome(Path workingFolder) {
        return real(home).startsWith(real(workingFolder));
    }

    /** The repository of the nearest {@code .git}, from {@code workingFolder} upwards. */
    Repository find(Path workingFolder) throws NoRepositoryException {
        try {
            Path folder = workingFolder.toRealPath();
            if (isHome(folder)) {
                throw new NoRepositoryException(ChangesState.HOME_FOLDER);
            }
            List<Path> places = closed.stream().map(RepositoryFinder::real).toList();
            if (places.stream().anyMatch(folder::startsWith)) {
                throw new NoRepositoryException(ChangesState.UNREADABLE);
            }
            for (Path root = folder; root != null; root = root.getParent()) {
                if (exists(root.resolve(GIT))) {
                    Path above = root;
                    return repository(root, places.stream().filter(place -> place.startsWith(above)).toList());
                }
            }
            throw new NoRepositoryException(ChangesState.NO_REPOSITORY);
        } catch (IOException | IllegalArgumentException e) {
            throw new NoRepositoryException(ChangesState.UNREADABLE);
        }
    }

    private Repository repository(Path root, List<Path> places) throws IOException, NoRepositoryException {
        Path git = root.resolve(GIT);
        Path directory;
        Path common;
        if (Files.isDirectory(git, LinkOption.NOFOLLOW_LINKS)) {
            directory = git;
            common = git;
        } else if (Files.isRegularFile(git, LinkOption.NOFOLLOW_LINKS)) {
            directory = entry(root);
            common = directory.getParent().getParent();
        } else {
            throw foreign();
        }
        for (Path owned : List.of(root, git, directory, common)) {
            if (!Integer.valueOf(user).equals(Files.getAttribute(owned, "unix:uid", LinkOption.NOFOLLOW_LINKS))) {
                throw foreign();
            }
        }
        Path objects = common.resolve("objects");
        if (exists(common.resolve("commondir")) || Files.isSymbolicLink(objects)) {
            throw foreign();
        }
        if (!Files.isDirectory(objects)) {
            throw new NoRepositoryException(ChangesState.UNREADABLE);
        }
        return new Repository(root, directory, common, places);
    }

    /** The entry of the linked worktree {@code root} in its main repository, which has to point back. */
    private static Path entry(Path root) throws IOException, NoRepositoryException {
        String pointer = pointer(root, GIT);
        if (!pointer.startsWith(ENTRY)) {
            throw new NoRepositoryException(ChangesState.UNREADABLE);
        }
        Path entry = real(root.resolve(pointer.substring(ENTRY.length())));
        Path worktrees = entry.getParent();
        if (worktrees == null || worktrees.getParent() == null || !worktrees.endsWith("worktrees")
                || !exists(entry.resolve("gitdir")) || !exists(entry.resolve("commondir"))) {
            throw foreign();
        }
        Path back = entry.resolve(pointer(entry, "gitdir")).normalize();
        Path common = entry.resolve(pointer(entry, "commondir"));
        if (!back.endsWith(GIT) || !real(back.getParent()).equals(root)
                || !real(common).equals(worktrees.getParent())) {
            throw foreign();
        }
        return entry;
    }

    /** The one line of a file that names a path. */
    private static String pointer(Path folder, String name) throws IOException {
        try (FolderFiles files = FolderFiles.open(folder)) {
            if (files.read(name.getBytes(StandardCharsets.UTF_8), MAX_POINTER) instanceof FolderFiles.Content file) {
                return new String(file.bytes(), StandardCharsets.UTF_8).stripTrailing();
            }
            throw new IOException("Not a file that names a path");
        }
    }

    private static NoRepositoryException foreign() {
        return new NoRepositoryException(ChangesState.FOREIGN_REPOSITORY);
    }

    private static boolean exists(Path path) throws IOException {
        try {
            Files.readAttributes(path, "unix:mode", LinkOption.NOFOLLOW_LINKS);
            return true;
        } catch (NoSuchFileException e) {
            return false;
        }
    }

    /** The path without links; as it is when it does not exist, for then nothing leads through it. */
    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
