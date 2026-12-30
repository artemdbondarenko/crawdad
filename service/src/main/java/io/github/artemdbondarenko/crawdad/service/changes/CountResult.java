package io.github.artemdbondarenko.crawdad.service.changes;

import java.util.List;

/**
 * What one count found. Without {@link ChangesState#READY} there is nothing but the reason.
 *
 * @param files the changed files by path, up to the limit of the list; those git does not know give way first
 * @param fileCount all changed files, also those past the limit
 * @param untracked how many of them git does not know
 * @param nested the submodules and the repositories in the working folder, up to the limit, as {@link RawText}
 * @param nestedCount all of them
 */
record CountResult(ChangesState state, List<ChangedFile> files, int fileCount, int untracked, int hiddenFiles,
        int hiddenFolders, int closedFolders, List<String> nested, int nestedCount) {

    CountResult {
        files = List.copyOf(files);
        nested = List.copyOf(nested);
    }

    static CountResult failed(ChangesState state) {
        return new CountResult(state, List.of(), 0, 0, 0, 0, 0, List.of(), 0);
    }
}
