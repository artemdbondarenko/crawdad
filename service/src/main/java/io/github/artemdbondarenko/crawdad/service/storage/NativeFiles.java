package io.github.artemdbondarenko.crawdad.service.storage;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.time.Instant;

/**
 * Files by descriptor, for paths that somebody else may change meanwhile: what is found once is what is looked at and
 * read. Paths are bytes, since a name on Linux need not be text. The caller closes every descriptor.
 */
public final class NativeFiles {

    /** Starts a relative path at the working directory of the process. */
    public static final int WORKING_DIRECTORY = -100;
    /** Only finds the file: does not wait for the other end of a pipe and does not touch a device. */
    public static final long FIND = 0x200000;
    /** With {@link #FIND}: a link at the end of the path is found itself. */
    public static final long LINK_ITSELF = 0x20000;
    /** Refuses links such as {@code /proc/<pid>/root}, behind which a folder has another path. */
    public static final long NO_MAGIC_LINKS = 2;
    /** Refuses a link anywhere in the path. */
    public static final long NO_LINKS = 4;
    /** Refuses a path that leaves the folder it starts at. */
    public static final long BENEATH = 8;

    /** The errors of the system that tell that there is no such file. */
    private static final int ENOENT = 2;
    private static final int ENOTDIR = 20;
    private static final int ELOOP = 40;

    /** Does not wait until another program gives back a lease of the file. */
    private static final int O_NONBLOCK = 0x800;
    private static final int O_CLOEXEC = 0x80000;
    private static final long OPENAT2 = 437;
    private static final int AT_EMPTY_PATH = 0x1000;
    private static final int STATX_BASIC_STATS = 0x7ff;
    private static final int STATX_SIZE = 256;
    private static final int PART = 64 * 1024;

    private static final StructLayout STATE = Linker.Option.captureStateLayout();
    private static final VarHandle ERRNO = STATE.varHandle(MemoryLayout.PathElement.groupElement("errno"));
    private static final Linker.Option CAPTURE = Linker.Option.captureCallState("errno");

    private static final MethodHandle SYSCALL = function("syscall",
            FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS, JAVA_LONG), CAPTURE,
            Linker.Option.firstVariadicArg(1));
    private static final MethodHandle OPEN = function("open", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT),
            CAPTURE, Linker.Option.firstVariadicArg(2));
    private static final MethodHandle READ = function("read",
            FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG), CAPTURE);
    private static final MethodHandle STATX = function("statx",
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS), CAPTURE);
    private static final MethodHandle READLINKAT = function("readlinkat",
            FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, ADDRESS, JAVA_LONG), CAPTURE);
    private static final MethodHandle CLOSE = function("close", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    private static final MethodHandle GETEUID = function("geteuid", FunctionDescriptor.of(JAVA_INT));

    /** A call the system refused. */
    public static final class RefusedException extends IOException {

        private static final long serialVersionUID = 1L;
        private final int error;

        private RefusedException(int error) {
            super("The system refused the file with error " + error);
            this.error = error;
        }

        /** Nothing is at the path; a link or a file in the place of a folder counts as nothing too. */
        public boolean missing() {
            return error == ENOENT || error == ENOTDIR || error == ELOOP;
        }
    }

    /** What the system knows about a file. {@code changed} is the time of the last change of its status. */
    public record Status(int mode, long inode, long size, Instant modified, Instant changed) {

        private static final int KIND = 0170000;

        public boolean isRegular() {
            return (mode & KIND) == 0100000;
        }

        public boolean isLink() {
            return (mode & KIND) == 0120000;
        }

        public boolean isFolder() {
            return (mode & KIND) == 0040000;
        }

        public boolean isExecutable() {
            return (mode & 0100) != 0;
        }
    }

    private NativeFiles() {}

    /**
     * Opens {@code path}, which starts at the folder of the descriptor {@code folder} unless it is absolute.
     * {@code how} and {@code refused} are made of the constants of this class.
     */
    public static int open(int folder, byte[] path, long how, long refused) throws IOException {
        for (byte part : path) {
            if (part == 0) {
                // The system would take the bytes before it for the whole path.
                throw new RefusedException(ENOENT);
            }
        }
        try (Arena arena = Arena.ofConfined()) {
            // struct open_how: flags, mode, resolve.
            MemorySegment asked = arena.allocateFrom(JAVA_LONG, how | O_CLOEXEC, 0, refused);
            MemorySegment state = arena.allocate(STATE);
            return (int) checked((long) SYSCALL.invokeExact(state, OPENAT2, (long) folder, text(arena, path), asked,
                    asked.byteSize()), state);
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    /** What is behind {@code descriptor}, also a link that was found itself. */
    public static Status status(int descriptor) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment status = arena.allocate(STATX_SIZE, Long.BYTES);
            MemorySegment state = arena.allocate(STATE);
            checked((int) STATX.invokeExact(state, descriptor, arena.allocateFrom(""), AT_EMPTY_PATH,
                    STATX_BASIC_STATS, status), state);
            return new Status(Short.toUnsignedInt(status.get(JAVA_SHORT, 28)), status.get(JAVA_LONG, 32),
                    status.get(JAVA_LONG, 40),
                    Instant.ofEpochSecond(status.get(JAVA_LONG, 112), status.get(JAVA_INT, 120)),
                    Instant.ofEpochSecond(status.get(JAVA_LONG, 96), status.get(JAVA_INT, 104)));
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    /**
     * The start of the content of the regular file that {@link #FIND} found, up to {@code limit} bytes; it is the same
     * file, whatever has its name now.
     */
    public static byte[] content(int descriptor, int limit) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocate(STATE);
            int opened = (int) checked((int) OPEN.invokeExact(state,
                    arena.allocateFrom("/proc/self/fd/" + descriptor), O_NONBLOCK | O_CLOEXEC), state);
            try {
                MemorySegment part = arena.allocate(PART);
                long count;
                do {
                    long room = Math.min(PART, limit - content.size());
                    count = checked((long) READ.invokeExact(state, opened, part, room), state);
                    content.writeBytes(part.asSlice(0, count).toArray(JAVA_BYTE));
                } while (count > 0);
            } finally {
                close(opened);
            }
        } catch (Throwable e) {
            throw failed(e);
        }
        return content.toByteArray();
    }

    /** The target of the link that was found itself, as its bytes. */
    public static byte[] target(int descriptor) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment target = arena.allocate(PART);
            MemorySegment state = arena.allocate(STATE);
            long length = checked((long) READLINKAT.invokeExact(state, descriptor, arena.allocateFrom(""), target,
                    target.byteSize()), state);
            return target.asSlice(0, length).toArray(JAVA_BYTE);
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    public static void close(int descriptor) throws IOException {
        try {
            int ignored = (int) CLOSE.invokeExact(descriptor);
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    /** The id of the OS user this process works as. */
    public static int user() {
        try {
            return (int) GETEUID.invokeExact();
        } catch (Throwable e) {
            throw new IllegalStateException("geteuid failed", e);
        }
    }

    private static MemorySegment text(Arena arena, byte[] bytes) {
        // One byte more than the path: the zero at its end.
        MemorySegment text = arena.allocate(bytes.length + 1L);
        MemorySegment.copy(bytes, 0, text, JAVA_BYTE, 0, bytes.length);
        return text;
    }

    private static long checked(long result, MemorySegment state) throws RefusedException {
        if (result < 0) {
            throw new RefusedException((int) ERRNO.get(state, 0L));
        }
        return result;
    }

    private static IOException failed(Throwable e) {
        return e instanceof IOException known ? known : new IOException(e);
    }

    private static MethodHandle function(String name, FunctionDescriptor type, Linker.Option... options) {
        Linker linker = Linker.nativeLinker();
        return linker.downcallHandle(linker.defaultLookup().find(name).orElseThrow(), type, options);
    }
}
