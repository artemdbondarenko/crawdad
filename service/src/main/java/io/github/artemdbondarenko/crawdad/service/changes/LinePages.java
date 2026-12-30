package io.github.artemdbondarenko.crawdad.service.changes;

import java.util.ArrayList;
import java.util.List;

/** Cuts the lines of a file into pages that fit a frame ({@code CHG-12}, {@code MSG-1}). */
final class LinePages {

    /** What the lines of a page may take of a frame of 64 KiB; the rest is for the fields around them. */
    static final int ROOM = 63 * 1024;
    /** The names and signs around the text of one line, at their longest. */
    static final int AROUND_LINE = "{\"change\":\"removed\",\"text\":\"\",\"more\":true},".length();

    private LinePages() {}

    /** At least one page; a line that does not fit into one is given in parts. */
    static List<List<FileLine>> of(List<FileLine> lines) {
        List<List<FileLine>> pages = new ArrayList<>();
        List<FileLine> page = new ArrayList<>();
        int left = ROOM;
        for (FileLine line : lines) {
            String text = line.text();
            int start = 0;
            do {
                int end = fitting(text, start, ROOM - AROUND_LINE);
                int size = AROUND_LINE + size(text, start, end);
                if (size > left) {
                    pages.add(List.copyOf(page));
                    page.clear();
                    left = ROOM;
                }
                page.add(new FileLine(line.change(), text.substring(start, end), end < text.length()));
                left -= size;
                start = end;
            } while (start < text.length());
        }
        pages.add(List.copyOf(page));
        return List.copyOf(pages);
    }

    /** Where the part from {@code start} ends that takes at most {@code room}; never inside a character. */
    private static int fitting(String text, int start, int room) {
        int taken = 0;
        int end = start;
        while (end < text.length()) {
            int character = text.codePointAt(end);
            taken += size(character);
            if (taken > room) {
                break;
            }
            end += Character.charCount(character);
        }
        return end;
    }

    private static int size(String text, int start, int end) {
        return text.substring(start, end).codePoints().map(LinePages::size).sum();
    }

    /** The bytes of a character in JSON, at their most. */
    private static int size(int character) {
        if (character < ' ') {
            return 6;
        }
        if (character == '"' || character == '\\') {
            return 2;
        }
        return character < 0x80 ? 1 : character < 0x800 ? 2 : character < 0x10000 ? 3 : 4;
    }
}
