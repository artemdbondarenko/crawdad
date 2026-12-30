package io.github.artemdbondarenko.crawdad.service.changes;

/**
 * A file that differs from the last commit. Paths are {@link RawText}, relative to the working folder.
 *
 * @param oldPath where a renamed file was; {@code null} for any other
 * @param untracked git does not know the file, and it is not a renamed one
 * @param size its bytes on the disk; 0 when it is deleted
 * @param executable how the right to run changed
 * @param lossy a side that was read is not UTF-8
 * @param oldObject the object with the content in the last commit; {@code null} when it has none that can be read
 * @param newObject the object with the content that was read; {@code null} when it was not, or is gone
 */
record ChangedFile(String path, String oldPath, Change change, boolean untracked, Content content, long size,
        Executable executable, boolean lossy, String oldObject, String newObject) {

    enum Change { NEW, CHANGED, DELETED, RENAMED }

    /** What can be shown of the content ({@code specs/changes.md}, "Entry"). */
    enum Content { TEXT, LINK, BINARY, TOO_LARGE, NOT_READ, LINE_ENDS }

    enum Executable { SAME, ADDED, REMOVED }
}
