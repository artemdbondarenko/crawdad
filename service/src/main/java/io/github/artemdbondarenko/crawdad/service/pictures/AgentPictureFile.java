package io.github.artemdbondarenko.crawdad.service.pictures;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads a file that the text of an answer names as a picture ({@code PIC-22}, {@code PIC-23}). The path is the agent's,
 * so everything is decided about the file that is open, not about its name: the agent could change what is there in
 * between. Thread-safe.
 */
public final class AgentPictureFile {

    /** What became of a file. */
    public sealed interface Outcome {}

    /** The whole content of a picture that may be shown. */
    public record Content(PictureHeader header, byte[] bytes) implements Outcome {}

    /** Why a file is not shown, in the order in which the reasons are told ({@code PIC-24}). */
    public enum Problem implements Outcome { MISSING, UNSUPPORTED, TOO_LARGE }

    private static final String FILE = "file://";
    private static final Pattern SCHEME = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*:.*", Pattern.DOTALL);
    private static final Path DESCRIPTORS = Path.of("/proc/self/fd");
    /** Only finds the file: does not wait for the other end of a pipe and does not touch a device. */
    private static final long O_PATH = 0x200000;
    /** Does not wait until another program gives back a lease of the file. */
    private static final int O_NONBLOCK = 0x800;
    private static final int O_CLOEXEC = 0x80000;
    private static final long OPENAT2 = 437;
    private static final long AT_FDCWD = -100;
    /** Refuses links such as {@code /proc/<pid>/root}, behind which a closed folder has another path. */
    private static final long RESOLVE_NO_MAGICLINKS = 2;
    private static final int PART = 64 * 1024;
    private static final MethodHandle SYSCALL = function("syscall",
            FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS, JAVA_LONG),
            Linker.Option.firstVariadicArg(1));
    private static final MethodHandle OPEN = function("open", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT),
            Linker.Option.firstVariadicArg(2));
    private static final MethodHandle READ = function("read",
            FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG));
    private static final MethodHandle CLOSE = function("close", FunctionDescriptor.of(JAVA_INT, JAVA_INT));

    private final List<Path> closed;

    /** {@code closed} are the folders whose files are never read. */
    public AgentPictureFile(List<Path> closed) {
        this.closed = List.copyOf(closed);
    }

    /** The path that the destination of an image names, as it was written in the text; none when it names no file. */
    public static Optional<String> pathOf(String source) {
        String path = withoutEscapes(source);
        if (path.startsWith(FILE + "/")) {
            path = path.substring(FILE.length());
        }
        if (path.isEmpty() || path.startsWith("//") || path.startsWith("#") || SCHEME.matcher(path).matches()) {
            return Optional.empty();
        }
        return Optional.of(decoded(path));
    }

    private static String withoutEscapes(String source) {
        StringBuilder text = new StringBuilder();
        for (int at = 0; at < source.length(); at++) {
            boolean escape = source.charAt(at) == '\\' && at + 1 < source.length()
                    && isPunctuation(source.charAt(at + 1));
            text.append(source.charAt(escape ? ++at : at));
        }
        return text.toString();
    }

    private static boolean isPunctuation(char c) {
        return c > ' ' && c < 0x7f && !Character.isLetterOrDigit(c);
    }

    private static String decoded(String path) {
        byte[] bytes = path.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream text = new ByteArrayOutputStream(bytes.length);
        for (int at = 0; at < bytes.length; at++) {
            if (bytes[at] == '%' && at + 2 < bytes.length && HexFormat.isHexDigit(bytes[at + 1])
                    && HexFormat.isHexDigit(bytes[at + 2])) {
                text.write(HexFormat.fromHexDigit(bytes[at + 1]) << 4 | HexFormat.fromHexDigit(bytes[at + 2]));
                at += 2;
            } else {
                text.write(bytes[at]);
            }
        }
        return text.toString(StandardCharsets.UTF_8);
    }

    /** Reads the file of {@code path}, which starts at {@code folder} unless it is absolute. */
    public Outcome read(String path, Path folder) {
        // The system would take the text before a zero character for the whole path.
        if (path.indexOf('\0') >= 0) {
            return Problem.MISSING;
        }
        try {
            // Not normalized: only the system knows where ".." after a link leads.
            int descriptor = find(path.startsWith("/") ? path : folder.toAbsolutePath() + "/" + path);
            try {
                return read(DESCRIPTORS.resolve(String.valueOf(descriptor)));
            } finally {
                close(descriptor);
            }
        } catch (IOException e) {
            return Problem.MISSING;
        }
    }

    /** {@code file} leads to the open file itself, whatever has its name now. */
    private Outcome read(Path file) throws IOException {
        if (!Files.isRegularFile(file) || isClosed(Files.readSymbolicLink(file))) {
            return Problem.MISSING;
        }
        byte[] bytes = content(file);
        Optional<PictureHeader> header = PictureHeader.read(bytes);
        if (header.isEmpty()) {
            return Problem.UNSUPPORTED;
        }
        if (bytes.length > PictureStore.MAX_BYTES
                || Math.max(header.get().width(), header.get().height()) > PictureStore.MAX_SIDE) {
            return Problem.TOO_LARGE;
        }
        return new Content(header.get(), bytes);
    }

    private boolean isClosed(Path real) throws IOException {
        if (!real.isAbsolute()) {
            return true;
        }
        for (Path place : closed) {
            if (real.startsWith(place)) {
                return true;
            }
            // The place may be a link, be under one, or be mounted at a second path.
            if (Files.exists(place)) {
                for (Path above = real.getParent(); above != null; above = above.getParent()) {
                    if (Files.isSameFile(above, place)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Finds the file without opening its content. */
    private static int find(String path) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            // struct open_how: flags, mode, resolve.
            MemorySegment how = arena.allocateFrom(JAVA_LONG, O_PATH | O_CLOEXEC, 0, RESOLVE_NO_MAGICLINKS);
            return (int) checked((long) SYSCALL.invokeExact(OPENAT2, AT_FDCWD, arena.allocateFrom(path), how,
                    how.byteSize()));
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    /** The start of the content, one byte longer than a picture may be. */
    private static byte[] content(Path file) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        try (Arena arena = Arena.ofConfined()) {
            int descriptor = (int) checked((int) OPEN.invokeExact(arena.allocateFrom(file.toString()),
                    O_NONBLOCK | O_CLOEXEC));
            try {
                MemorySegment part = arena.allocate(PART);
                long count;
                do {
                    long room = Math.min(PART, PictureStore.MAX_BYTES + 1 - content.size());
                    count = checked((long) READ.invokeExact(descriptor, part, room));
                    content.writeBytes(part.asSlice(0, count).toArray(JAVA_BYTE));
                } while (count > 0);
            } finally {
                close(descriptor);
            }
        } catch (Throwable e) {
            throw failed(e);
        }
        return content.toByteArray();
    }

    private static long checked(long result) throws IOException {
        if (result < 0) {
            throw new IOException("The file cannot be read");
        }
        return result;
    }

    private static IOException failed(Throwable e) {
        return e instanceof IOException known ? known : new IOException(e);
    }

    private static void close(int descriptor) throws IOException {
        try {
            int ignored = (int) CLOSE.invokeExact(descriptor);
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    private static MethodHandle function(String name, FunctionDescriptor type, Linker.Option... options) {
        Linker linker = Linker.nativeLinker();
        return linker.downcallHandle(linker.defaultLookup().find(name).orElseThrow(), type, options);
    }
}
