package io.github.artemdbondarenko.crawdad.service.changes;

import java.nio.file.Path;
import java.util.List;

/**
 * The repository of the working folder; every path is real. {@code directory} is its git directory and {@code common}
 * the one with the objects, which differ in a linked worktree. {@code closed} are the places below {@code root} that
 * are never read or listed ({@code CHG-6}).
 */
record Repository(Path root, Path directory, Path common, List<Path> closed) {

    Repository {
        closed = List.copyOf(closed);
    }

    /** Whether {@code path}, {@link RawText} relative to the root, is one of the closed places or lies in one. */
    boolean isClosed(String path) {
        return closed.stream().map(place -> RawText.of(root.relativize(place)))
                .anyMatch(place -> path.equals(place) || path.startsWith(place + "/"));
    }
}
