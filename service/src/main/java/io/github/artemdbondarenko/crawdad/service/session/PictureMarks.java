package io.github.artemdbondarenko.crawdad.service.session;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Finds the images in the text of an answer as it comes, by the rules of {@code PIC-21}. The client counts by the same
 * ones ({@code picture-marks.ts}), and both are tested with {@code protocol/vectors/agent-pictures.json}. The time it
 * takes grows with the length of the text, whatever the text is. Not thread-safe.
 */
final class PictureMarks {

    /** The longest an image may be, in UTF-16 code units. */
    static final int MAX_LENGTH = 4096;

    /** An image: its number in the answer, from 1, and its destination as it is written. */
    record Mark(int place, String source) {}

    /** The text from the first place where an image may still begin. */
    private final StringBuilder pending = new StringBuilder();
    private int places;

    /** Takes the next part of the text; returns the images that have closed with it, in their order. */
    List<Mark> add(String part) {
        pending.append(part);
        List<Mark> found = new ArrayList<>();
        int start = 0;
        for (int at = 0; at < pending.length(); at++) {
            if (pending.charAt(at) == '\n' || pending.charAt(at) == '\r') {
                scan(pending.substring(start, at), true, found);
                start = at + 1;
            }
        }
        String last = pending.substring(start);
        pending.setLength(0);
        pending.append(last, scan(last, false, found), last.length());
        return found;
    }

    /**
     * The text segment is over, and an image that has not closed is none. Returns the images inside what looked like
     * the beginning of one. Places go on in the next segment.
     */
    List<Mark> endSegment() {
        List<Mark> found = new ArrayList<>();
        scan(pending.toString(), true, found);
        pending.setLength(0);
        return found;
    }

    /** Reads a line, whole or only its beginning; returns where reading has to go on once there is more of it. */
    private int scan(String text, boolean whole, List<Mark> found) {
        Line line = new Line(text);
        int at = 0;
        while (at < text.length()) {
            char c = text.charAt(at);
            boolean last = at + 1 == text.length();
            if (c != '\\' && c != '!') {
                at++;
            } else if (last) {
                return whole ? text.length() : at;
            } else if (c == '\\') {
                at += isPunctuation(text.charAt(at + 1)) ? 2 : 1;
            } else if (text.charAt(at + 1) != '[') {
                at++;
            } else {
                int end = line.image(at);
                if (end > 0) {
                    found.add(new Mark(++places, line.source));
                    at = end;
                } else if (end == Line.OPEN && !whole && text.length() - at < MAX_LENGTH) {
                    return at;
                } else {
                    at += 2;
                }
            }
        }
        return at;
    }

    private static boolean isPunctuation(char c) {
        return c > ' ' && c < 0x7f && !Character.isLetterOrDigit(c);
    }

    /** A line with what closes each of its brackets, so that no part of it is read again for every image. */
    private static final class Line {

        static final int NONE = -1;
        /** The line ends before the image does. */
        static final int OPEN = -2;

        private final String text;
        private final boolean[] escaped;
        /** Where the bracket or the parenthesis at an index closes; 0 when it does not. */
        private final int[] closing;
        /** The first space or control character from an index on. */
        private final int[] blank;
        /** How many parentheses are open before an index. */
        private final int[] depth;
        /** The destination of the last image found. */
        private String source;

        Line(String text) {
            this.text = text;
            int length = text.length();
            escaped = new boolean[length + 1];
            closing = new int[length + 1];
            blank = new int[length + 1];
            depth = new int[length + 1];
            Deque<Integer> brackets = new ArrayDeque<>();
            Deque<Integer> parentheses = new ArrayDeque<>();
            for (int at = 0; at < length; at++) {
                char c = text.charAt(at);
                depth[at + 1] = depth[at];
                if (escaped[at]) {
                    continue;
                }
                switch (c) {
                    case '\\' -> escaped[at + 1] = at + 1 < length && isPunctuation(text.charAt(at + 1));
                    case '[' -> brackets.push(at);
                    case ']' -> close(brackets, at);
                    case '(' -> {
                        parentheses.push(at);
                        depth[at + 1]++;
                    }
                    case ')' -> {
                        close(parentheses, at);
                        depth[at + 1]--;
                    }
                    default -> {}
                }
            }
            blank[length] = length;
            for (int at = length - 1; at >= 0; at--) {
                char c = text.charAt(at);
                blank[at] = c <= ' ' || c == 0x7f ? at : blank[at + 1];
            }
        }

        private void close(Deque<Integer> open, int at) {
            if (!open.isEmpty()) {
                closing[open.pop()] = at;
            }
        }

        /** The end of the image that begins at {@code start}, {@link #NONE} or {@link #OPEN}. */
        int image(int start) {
            int end = read(start);
            return end > start + MAX_LENGTH ? NONE : end;
        }

        private int read(int start) {
            int described = closing[start + 1];
            if (described == 0 || described + 1 == text.length()) {
                return OPEN;
            }
            int open = described + 1;
            if (text.charAt(open) != '(') {
                return NONE;
            }
            int from = spaces(open + 1);
            if (from == text.length()) {
                return OPEN;
            }
            int after;
            if (text.charAt(from) == '<') {
                int to = next(from + 1, '>', '<');
                if (to == text.length()) {
                    return OPEN;
                }
                if (text.charAt(to) == '<') {
                    return NONE;
                }
                if (to - from > MAX_LENGTH) {
                    return NONE;
                }
                source = text.substring(from + 1, to);
                after = to + 1;
            } else {
                int close = closing[open];
                after = close > 0 && close < blank[from] ? close : blank[from];
                if (depth[after] != depth[from]) {
                    return after == text.length() ? OPEN : NONE;
                }
                // Not copied, or many images inside one another would take the square of the time.
                if (after - from > MAX_LENGTH) {
                    return NONE;
                }
                source = text.substring(from, after);
            }
            return tail(after);
        }

        /** The end of an image whose destination ends at {@code after}: a title may follow. */
        private int tail(int after) {
            int at = spaces(after);
            if (at == text.length()) {
                return OPEN;
            }
            char c = text.charAt(at);
            if (c == ')') {
                return at + 1;
            }
            if (at == after || c != '"' && c != '\'' && c != '(') {
                return NONE;
            }
            int titled = c == '(' ? closing[at] : next(at + 1, c, c);
            if (titled == 0 || titled == text.length()) {
                return OPEN;
            }
            int end = spaces(titled + 1);
            return end == text.length() ? OPEN : text.charAt(end) == ')' ? end + 1 : NONE;
        }

        private int spaces(int from) {
            int at = from;
            while (at < text.length() && text.charAt(at) == ' ') {
                at++;
            }
            return at;
        }

        /** The first of the two characters from {@code from} on that is not escaped, or the end of the line. */
        private int next(int from, char one, char other) {
            int at = from;
            while (at < text.length() && (escaped[at] || text.charAt(at) != one && text.charAt(at) != other)) {
                at++;
            }
            return at;
        }
    }
}
