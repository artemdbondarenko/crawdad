package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles.RefusedException;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles.Status;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Reads files below one folder ({@code CHG-5}). A path never leads out of the folder or through a link, and reading
 * never waits for a pipe. Everything is decided about the file that was found, not about its name, since the agent may
 * change what is there in between. Paths are the bytes git gives, relative to the folder.
 */
final class FolderFiles implements AutoCloseable {

    /** What is at a path. */
    sealed interface Found {}

    /** A regular file with its whole content. */
    record Content(Status status, byte[] bytes) implements Found {}

    /** A symbolic link with its target. */
    record Link(Status status, byte[] target) implements Found {}

    /** A regular file longer than the limit. */
    record TooLarge(Status status) implements Found {}

    /** Why there is nothing to compare: no file, a file that cannot be opened, or a folder, a pipe or a device. */
    enum Nothing implements Found { MISSING, NOT_READ, NOT_A_FILE }

    private static final long REFUSED = NativeFiles.NO_LINKS | NativeFiles.BENEATH | NativeFiles.NO_MAGIC_LINKS;

    private final int folder;

    private FolderFiles(int folder) {
        this.folder = folder;
    }

    /** Opens {@code folder}, an absolute path without links; a later change of the path does not matter. */
    static FolderFiles open(Path folder) throws IOException {
        int descriptor = NativeFiles.open(NativeFiles.WORKING_DIRECTORY,
                folder.toString().getBytes(StandardCharsets.UTF_8), NativeFiles.FIND, NativeFiles.NO_LINKS);
        try {
            if (!NativeFiles.status(descriptor).isFolder()) {
                throw new IOException("Not a folder");
            }
            return new FolderFiles(descriptor);
        } catch (IOException e) {
            NativeFiles.close(descriptor);
            throw e;
        }
    }

    /** What is at {@code path}, with the content of a file of at most {@code limit} bytes. */
    Found read(byte[] path, int limit) {
        try {
            int descriptor = NativeFiles.open(folder, path, NativeFiles.FIND | NativeFiles.LINK_ITSELF, REFUSED);
            try {
                return read(descriptor, limit);
            } finally {
                NativeFiles.close(descriptor);
            }
        } catch (RefusedException e) {
            return e.missing() ? Nothing.MISSING : Nothing.NOT_READ;
        } catch (IOException e) {
            return Nothing.NOT_READ;
        }
    }

    /** What the system knows about what is at {@code path}, whatever it is; {@code null} when nothing is there. */
    Status status(byte[] path) throws IOException {
        int descriptor;
        try {
            descriptor = NativeFiles.open(folder, path, NativeFiles.FIND | NativeFiles.LINK_ITSELF, REFUSED);
        } catch (RefusedException e) {
            if (e.missing()) {
                return null;
            }
            throw e;
        }
        try {
            return NativeFiles.status(descriptor);
        } finally {
            NativeFiles.close(descriptor);
        }
    }

    private static Found read(int descriptor, int limit) throws IOException {
        Status status = NativeFiles.status(descriptor);
        if (status.isLink()) {
            return new Link(status, NativeFiles.target(descriptor));
        }
        if (!status.isRegular()) {
            return Nothing.NOT_A_FILE;
        }
        if (status.size() > limit) {
            return new TooLarge(status);
        }
        try {
            // One byte more shows a file that has grown since.
            byte[] bytes = NativeFiles.content(descriptor, limit + 1);
            return bytes.length > limit ? new TooLarge(status) : new Content(status, bytes);
        } catch (IOException e) {
            // It is there: never told as missing, whatever the error is.
            return Nothing.NOT_READ;
        }
    }

    @Override
    public void close() throws IOException {
        NativeFiles.close(folder);
    }
}
