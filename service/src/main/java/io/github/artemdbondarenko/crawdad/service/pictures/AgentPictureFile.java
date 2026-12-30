package io.github.artemdbondarenko.crawdad.service.pictures;

import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
        try {
            // Not normalized: only the system knows where ".." after a link leads.
            String whole = path.startsWith("/") ? path : folder.toAbsolutePath() + "/" + path;
            int descriptor = NativeFiles.open(NativeFiles.WORKING_DIRECTORY, whole.getBytes(StandardCharsets.UTF_8),
                    NativeFiles.FIND, NativeFiles.NO_MAGIC_LINKS);
            try {
                return read(descriptor);
            } finally {
                NativeFiles.close(descriptor);
            }
        } catch (IOException e) {
            return Problem.MISSING;
        }
    }

    private Outcome read(int descriptor) throws IOException {
        // Leads to the open file itself, whatever has its name now.
        Path file = DESCRIPTORS.resolve(String.valueOf(descriptor));
        if (!Files.isRegularFile(file) || isClosed(Files.readSymbolicLink(file))) {
            return Problem.MISSING;
        }
        // One byte longer than a picture may be.
        return check(NativeFiles.content(descriptor, PictureStore.MAX_BYTES + 1));
    }

    /** Whether the content is a picture that may be shown; it may be cut after the most bytes one may have. */
    public static Outcome check(byte[] bytes) {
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
}
