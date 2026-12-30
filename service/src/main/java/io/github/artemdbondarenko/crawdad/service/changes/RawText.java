package io.github.artemdbondarenko.crawdad.service.changes;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What git prints and takes, with each byte as one character: a path need not be text in any encoding, and nothing of
 * it may be lost on the way to the file system.
 */
final class RawText {

    private RawText() {}

    static String of(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    static String of(Path path) {
        return of(path.toString().getBytes(StandardCharsets.UTF_8));
    }

    static byte[] bytes(String raw) {
        return raw.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The parts of {@code bytes}, each of which ends with a zero byte. */
    static List<String> split(byte[] bytes) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == 0) {
                parts.add(new String(bytes, start, i - start, StandardCharsets.ISO_8859_1));
                start = i + 1;
            }
        }
        return parts;
    }

    /** The parts as git takes them. */
    static byte[] join(List<String> parts) {
        StringBuilder all = new StringBuilder();
        parts.forEach(part -> all.append(part).append('\0'));
        return bytes(all.toString());
    }
}
