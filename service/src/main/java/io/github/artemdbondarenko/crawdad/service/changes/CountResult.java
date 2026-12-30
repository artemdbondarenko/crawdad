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
 * @param recent the files of rules that changed lately; also when the count did not succeed
 */
record CountResult(ChangesState state, List<ChangedFile> files, int fileCount, int untracked, int hiddenFiles,
        int hiddenFolders, int closedFolders, List<String> nested, int nestedCount, List<RecentChanges.Recent> recent) {

    CountResult {
        files = List.copyOf(files);
        nested = List.copyOf(nested);
        recent = List.copyOf(recent);
    }

    static CountResult failed(ChangesState state) {
        return new CountResult(state, List.of(), 0, 0, 0, 0, 0, List.of(), 0, List.of());
    }

    CountResult with(List<RecentChanges.Recent> recent) {
        return new CountResult(state, files, fileCount, untracked, hiddenFiles, hiddenFolders, closedFolders, nested,
                nestedCount, recent);
    }
}
