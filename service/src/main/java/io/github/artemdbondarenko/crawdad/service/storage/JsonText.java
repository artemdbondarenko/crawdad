package io.github.artemdbondarenko.crawdad.service.storage;

import java.util.ArrayList;
import java.util.List;

/** Cuts texts by the size they take in a JSON message. */
public final class JsonText {

    private JsonText() {}

    /** The text in parts whose JSON string content takes at most {@code room} bytes; code points are not split. */
    public static List<String> parts(String text, int room) {
        List<String> parts = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        int used = 0;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            int bytes = jsonBytes(codePoint);
            if (used + bytes > room && !part.isEmpty()) {
                parts.add(part.toString());
                part.setLength(0);
                used = 0;
            }
            part.appendCodePoint(codePoint);
            used += bytes;
            offset += Character.charCount(codePoint);
        }
        parts.add(part.toString());
        return parts;
    }

    /** How many bytes the code point takes inside a JSON string as the mapper writes it. */
    public static int jsonBytes(int codePoint) {
        if (codePoint == '"' || codePoint == '\\' || codePoint == '\b' || codePoint == '\f' || codePoint == '\n'
                || codePoint == '\r' || codePoint == '\t') {
            return 2;
        }
        if (codePoint < 0x20) {
            return 6;
        }
        return codePoint < 0x80 ? 1 : codePoint < 0x800 ? 2 : codePoint < 0x10000 ? 3 : 4;
    }
}
