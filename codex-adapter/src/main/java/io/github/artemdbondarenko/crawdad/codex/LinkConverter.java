package io.github.artemdbondarenko.crawdad.codex;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts the links of one agent message of Codex that do not lead to the web, such as {@code [a.txt](/p/a.txt)},
 * into their text and the path in a code span ({@code CODEX-16}). The message comes in parts: every part gives the
 * text that is decided, and the end of it is held back only while a link in it may still close
 * ({@code ADAPTER-22}). Every other character is passed on as it came ({@code ADAPTER-20}).
 *
 * <p>It reads only as much of the dialect ({@code specs/markdown.md}) as tells code and the ends of paragraphs from
 * the rest: quotes, lists, headings and fences, then runs of backticks and brackets. A link with a line ending
 * between its parentheses is left as it came.
 *
 * <p>One instance is for one agent message and for one thread.
 */
final class LinkConverter {

    /** The most characters held back ({@code CODEX-16}). */
    static final int MAX_HELD = 4096;

    /** The longest run of backticks or tildes that means something ({@code MD-12}, {@code MD-14}). */
    private static final int MAX_RUN = 16;

    /** How deep quotes and list items nest, counted together ({@code MD-13}). */
    private static final int MAX_NESTING = 8;

    /** A container is how far a list item indents its content, or this for a block quote. */
    private static final int QUOTE = -1;

    private enum Place { LINE_START, INLINE, FENCE_LINE, FENCE_END }

    /** What the characters read at the start of a line may still become. */
    private enum Marker { NONE, BULLET, DIGITS, NUMBER, HASHES, TILDES, CLOSING_FENCE }

    /** An opening bracket; not active once a link inside it has closed, as links do not nest. */
    private static final class Opener {
        final long start;
        final boolean image;
        boolean active = true;

        Opener(long start, boolean image) {
            this.start = start;
            this.image = image;
        }
    }

    private record Conversion(long start, long end, String text) {}

    /** Text not given out yet; its first character is the character {@code heldFrom} of the message. */
    private final StringBuilder held = new StringBuilder();
    private final StringBuilder out = new StringBuilder();
    private long heldFrom;
    private final List<Conversion> conversions = new ArrayList<>();

    // The block the text is in.
    private Place place = Place.LINE_START;
    private final List<Integer> containers = new ArrayList<>();
    private boolean paragraph;
    private boolean heading;
    private char fenceChar;
    private int fenceLength;
    /** The line before held only the marker of a list item. */
    private boolean emptyItem;

    // The start of the line.
    private Marker marker = Marker.NONE;
    private int count;
    private int number;
    private int column;
    private int base;
    private int matched;
    private int itemMarkerEnd = -1;
    private int itemParentBase;
    private boolean afterQuote;

    // Inside a paragraph or a heading.
    private int run;
    private boolean runStartsLine;
    private boolean lineStartsWithRun;
    private int openRun;
    private int fenceCandidate;
    private boolean escape;
    private boolean bang;
    private final List<Opener> openers = new ArrayList<>();

    /** A bracket that has closed, when parentheses may follow. */
    private Opener link;
    private long textEnd;
    private Destination destination;

    /** Takes the next part of the message and returns the text that is decided, which may be empty. */
    String add(String part) {
        for (int i = 0; i < part.length(); i++) {
            feed(part.charAt(i));
        }
        return take();
    }

    /** Ends the message and returns the text held back; a link that has not closed is in it as it came. */
    String end() {
        if (destination != null) {
            notALink();
        }
        link = null;
        openers.clear();
        settle();
        return take();
    }

    private String take() {
        String text = out.toString();
        out.setLength(0);
        return text;
    }

    private void feed(char c) {
        if (destination != null) {
            held.append(c);
            switch (destination.feed(c)) {
                case MORE -> { }
                case FAILED -> notALink();
                case CLOSED -> closeLink();
            }
        } else if (link != null && c == '(') {
            held.append(c);
            destination = new Destination(position() - 1);
        } else {
            link = null;
            read(c);
        }
        settle();
    }

    private void read(char c) {
        switch (place) {
            case LINE_START -> lineStart(c);
            case INLINE -> inline(c);
            case FENCE_LINE -> {
                held.append(c);
                if (c == '\n') {
                    newLine();
                }
            }
            case FENCE_END -> {
                held.append(c);
                if (c == '\n') {
                    fenceLength = 0;
                    newLine();
                } else if (!isBlank(c)) {
                    place = Place.FENCE_LINE;
                }
            }
        }
    }

    // ---- Blocks

    private void newLine() {
        place = Place.LINE_START;
        marker = Marker.NONE;
        column = 0;
        base = 0;
        matched = 0;
        itemMarkerEnd = -1;
        afterQuote = false;
        lineStartsWithRun = false;
    }

    /** Ends the paragraph: nothing open in it can close any more. */
    private void endBlock() {
        paragraph = false;
        heading = false;
        openRun = 0;
        fenceCandidate = 0;
        openers.clear();
    }

    /** Starts a block in the containers this line has matched; the others end. */
    private void startBlock() {
        truncate(matched);
        endBlock();
    }

    private void truncate(int size) {
        containers.subList(size, containers.size()).clear();
    }

    private void openFence(char c, int length) {
        startBlock();
        fenceChar = c;
        fenceLength = length;
    }

    private void lineStart(char c) {
        switch (marker) {
            case NONE -> { }
            case BULLET, NUMBER -> {
                boolean first = itemMarkerEnd < 0;
                // An empty item does not interrupt a paragraph.
                if (first && !isBlank(c) && c != '\n' || c == '\n' && interruptsParagraph()) {
                    itemMarkerEnd = -1;
                    text(c);
                    return;
                }
                if (first) {
                    itemMarkerEnd = column;
                }
                if (!isBlank(c) || !interruptsParagraph()) {
                    startBlock();
                    itemParentBase = base;
                    base = itemMarkerEnd + 1;
                    containers.add(base - itemParentBase);
                    matched++;
                    marker = Marker.NONE;
                }
            }
            case DIGITS -> {
                if (c >= '0' && c <= '9' && count < 9) {
                    count++;
                    number = number * 10 + (c - '0');
                } else if ((c == '.' || c == ')') && (number == 1 || !interruptsParagraph())) {
                    marker = Marker.NUMBER;
                } else {
                    text(c);
                    return;
                }
                column++;
                held.append(c);
                return;
            }
            case HASHES -> {
                if (c == '#' && count < 6) {
                    count++;
                    held.append(c);
                } else if (isBlank(c) || c == '\n') {
                    startBlock();
                    heading = true;
                    place = Place.INLINE;
                    inline(c);
                } else {
                    text(c);
                }
                return;
            }
            case TILDES -> {
                if (c == '~') {
                    count++;
                    held.append(c);
                } else if (count >= 3 && count <= MAX_RUN) {
                    openFence('~', count);
                    place = Place.FENCE_LINE;
                    read(c);
                } else {
                    text(c);
                }
                return;
            }
            case CLOSING_FENCE -> {
                if (c == fenceChar) {
                    count++;
                    held.append(c);
                } else {
                    place = count >= fenceLength && count <= MAX_RUN ? Place.FENCE_END : Place.FENCE_LINE;
                    read(c);
                }
                return;
            }
        }
        switch (c) {
            case ' ', '\t' -> {
                held.append(c);
                column = c == ' ' ? column + 1 : column + 4 - column % 4;
                if (afterQuote) {
                    base++;
                    afterQuote = false;
                }
            }
            case '\r' -> held.append(c);
            case '\n' -> {
                held.append(c);
                blankLine();
            }
            default -> firstOfLine(c);
        }
    }

    /** A blank line ends the paragraph and the quotes it is not marked for; a list item goes on. */
    private void blankLine() {
        if (emptyItem && matched < containers.size()) {
            // An item that starts with a blank line holds no second one.
            containers.removeLast();
        }
        emptyItem = itemMarkerEnd >= 0;
        int kept = matched;
        while (kept < containers.size() && containers.get(kept) != QUOTE) {
            kept++;
        }
        if (kept < containers.size()) {
            truncate(kept);
            fenceLength = 0;
        }
        endBlock();
        newLine();
    }

    /** The first character of a line that is neither a blank nor part of a marker already read. */
    private void firstOfLine(char c) {
        emptyItem = false;
        if (itemMarkerEnd >= 0) {
            // The content of an item starts here, unless it is indented by more than four columns.
            base = column - itemMarkerEnd <= 4 ? column : itemMarkerEnd + 1;
            containers.set(containers.size() - 1, base - itemParentBase);
            itemMarkerEnd = -1;
        }
        while (matched < containers.size()) {
            int container = containers.get(matched);
            if (container == QUOTE) {
                if (c != '>' || column - base >= 4) {
                    break;
                }
                matched++;
                quoteMarker(c);
                return;
            }
            if (column - base < container) {
                break;
            }
            matched++;
            base += container;
        }
        if (fenceLength > 0) {
            if (matched == containers.size()) {
                if (c == fenceChar && column - base < 4) {
                    marker = Marker.CLOSING_FENCE;
                    count = 1;
                    held.append(c);
                } else {
                    place = Place.FENCE_LINE;
                    read(c);
                }
                return;
            }
            // The quote or the item that held the fence has ended, and the fence with it.
            fenceLength = 0;
        }
        if (!paragraph) {
            truncate(matched);
        }
        boolean nests = matched < MAX_NESTING;
        if (column - base >= 4) {
            text(c);
        } else if (c == '>' && nests) {
            startBlock();
            containers.add(QUOTE);
            matched++;
            quoteMarker(c);
        } else if ((c == '-' || c == '+' || c == '*') && nests) {
            mark(Marker.BULLET, c);
            column++;
        } else if (c >= '0' && c <= '9' && nests) {
            mark(Marker.DIGITS, c);
            number = c - '0';
            column++;
        } else if (c == '#') {
            mark(Marker.HASHES, c);
        } else if (c == '~') {
            mark(Marker.TILDES, c);
        } else {
            lineStartsWithRun = c == '`';
            text(c);
        }
    }

    private void mark(Marker what, char c) {
        marker = what;
        count = 1;
        held.append(c);
    }

    private void quoteMarker(char c) {
        held.append(c);
        column++;
        base = column;
        afterQuote = true;
    }

    /** Whether a block that starts here would interrupt a paragraph of the same container. */
    private boolean interruptsParagraph() {
        return paragraph && matched == containers.size();
    }

    /** The line is text: a new paragraph, or one more line of the paragraph that is open. */
    private void text(char c) {
        paragraph = true;
        place = Place.INLINE;
        inline(c);
    }

    // ---- Inside a paragraph or a heading

    private void inline(char c) {
        held.append(c);
        if (c == '`' && !escape) {
            if (run == 0) {
                runStartsLine = lineStartsWithRun;
                lineStartsWithRun = false;
                // The line after an opening fence of backticks holds none.
                fenceCandidate = 0;
            }
            run++;
            bang = false;
            return;
        }
        endRun();
        boolean escaped = escape && isPunctuation(c);
        boolean image = bang;
        escape = false;
        bang = false;
        if (c == '\n') {
            if (fenceCandidate > 0) {
                openFence('`', fenceCandidate);
            } else if (heading) {
                endBlock();
            }
            newLine();
            return;
        }
        if (escaped || openRun > 0 || fenceCandidate > 0) {
            return;
        }
        switch (c) {
            case '\\' -> escape = true;
            case '!' -> bang = true;
            case '[' -> openers.add(new Opener(position() - 1, image));
            case ']' -> {
                if (!openers.isEmpty()) {
                    Opener opener = openers.removeLast();
                    if (opener.active) {
                        link = opener;
                        textEnd = position() - 1;
                    }
                }
            }
            default -> { }
        }
    }

    /**
     * A run of backticks has ended. While {@code openRun} is not closed, what follows may be in a code span: no
     * bracket in it counts, so a link there stays as it came ({@code CODEX-16}).
     */
    private void endRun() {
        if (run == 0) {
            return;
        }
        if (runStartsLine && run >= 3 && run <= MAX_RUN) {
            fenceCandidate = run;
        }
        if (run <= MAX_RUN) {
            if (openRun == 0) {
                openRun = run;
            } else if (openRun == run) {
                openRun = 0;
            }
        }
        run = 0;
    }

    /** The parentheses after the bracket are no destination: they are read again as text. */
    private void notALink() {
        int from = (int) (destination.start - heldFrom);
        String again = held.substring(from);
        held.setLength(from);
        destination = null;
        link = null;
        for (int i = 0; i < again.length(); i++) {
            feed(again.charAt(i));
        }
    }

    private void closeLink() {
        Opener opener = link;
        if (opener.image) {
            // An image is passed on whole, with whatever its text holds.
            conversions.removeIf(conversion -> conversion.start() >= opener.start);
        } else {
            openers.forEach(outer -> outer.active &= outer.image);
            String path = destination.text.toString();
            String span = destination.titled || isWebAddress(path) ? null : codeSpan(path);
            if (span != null) {
                String text = held.substring((int) (opener.start + 1 - heldFrom), (int) (textEnd - heldFrom));
                conversions.add(new Conversion(opener.start, position(), text + " (" + span + ")"));
            }
        }
        destination = null;
        link = null;
    }

    // ---- What is held back

    private long position() {
        return heldFrom + held.length();
    }

    /** Gives out everything before the first bracket that may still become a link, and holds no more than allowed. */
    private void settle() {
        while (true) {
            while (!openers.isEmpty() && !openers.getFirst().active) {
                openers.removeFirst();
            }
            long from = !openers.isEmpty() ? openers.getFirst().start : link != null ? link.start : position();
            release(from);
            if (held.length() <= MAX_HELD) {
                return;
            }
            if (!openers.isEmpty()) {
                openers.removeFirst();
            } else if (destination != null) {
                notALink();
            } else {
                link = null;
            }
        }
    }

    private void release(long to) {
        if (to == heldFrom) {
            return;
        }
        long done = heldFrom;
        int used = 0;
        for (Conversion conversion : conversions) {
            if (conversion.start() >= to) {
                break;
            }
            out.append(held, (int) (done - heldFrom), (int) (conversion.start() - heldFrom)).append(conversion.text());
            done = conversion.end();
            used++;
        }
        conversions.subList(0, used).clear();
        out.append(held, (int) (done - heldFrom), (int) (to - heldFrom));
        held.delete(0, (int) (to - heldFrom));
        heldFrom = to;
    }

    // ---- Strings

    /** Points 1 and 2 of {@code MD-9}: enough to tell a web address from the path of a file. */
    static boolean isWebAddress(String destination) {
        int scheme = destination.regionMatches(true, 0, "http://", 0, 7) ? 7
                : destination.regionMatches(true, 0, "https://", 0, 8) ? 8 : 0;
        if (scheme == 0 || destination.startsWith("/", scheme)) {
            return false;
        }
        return destination.chars().noneMatch(c -> c == '\\' || c <= ' ' || c == 0x7F);
    }

    /** The string written into a code span, or null when it cannot be ({@code MD-12}). */
    static String codeSpan(String string) {
        if (string.chars().allMatch(c -> c == ' ') || string.chars().anyMatch(c -> c < ' ')) {
            return null;
        }
        int longest = 0;
        int length = 0;
        for (int i = 0; i < string.length(); i++) {
            length = string.charAt(i) == '`' ? length + 1 : 0;
            longest = Math.max(longest, length);
        }
        if (longest >= MAX_RUN) {
            return null;
        }
        String delimiter = "`".repeat(longest + 1);
        char first = string.charAt(0);
        char last = string.charAt(string.length() - 1);
        String space = first == '`' || first == ' ' || last == '`' || last == ' ' ? " " : "";
        return delimiter + space + string + space + delimiter;
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t' || c == '\r';
    }

    private static boolean isPunctuation(char c) {
        return c >= '!' && c <= '/' || c >= ':' && c <= '@' || c >= '[' && c <= '`' || c >= '{' && c <= '~';
    }

    /** What is between the parentheses of a link, read by the rules of CommonMark; a line ending ends it. */
    private static final class Destination {

        enum Step { MORE, CLOSED, FAILED }

        private enum Part { BEFORE, ANGLE, PLAIN, BLANK, TITLE, AFTER }

        private static final int MAX_PARENTHESES = 32;

        final long start;
        final StringBuilder text = new StringBuilder();
        boolean titled;
        private Part part = Part.BEFORE;
        private boolean spaced;
        private boolean escape;
        private int depth;
        private char titleEnd;

        Destination(long start) {
            this.start = start;
        }

        Step feed(char c) {
            if (c == '\n' || c == '\r') {
                return Step.FAILED;
            }
            boolean blank = c == ' ' || c == '\t';
            boolean escaped = escape && isPunctuation(c);
            escape = !escaped && c == '\\' && (part != Part.BLANK && part != Part.AFTER);
            switch (part) {
                case BEFORE -> {
                    if (blank) {
                        return Step.MORE;
                    }
                    part = c == '<' ? Part.ANGLE : Part.PLAIN;
                    return c == '<' ? Step.MORE : plain(c, false);
                }
                case ANGLE -> {
                    if (!escaped && c == '<') {
                        return Step.FAILED;
                    }
                    if (!escaped && c == '>') {
                        part = Part.BLANK;
                    } else {
                        append(c, escaped);
                    }
                    return Step.MORE;
                }
                case PLAIN -> {
                    return plain(c, escaped);
                }
                case BLANK -> {
                    if (blank) {
                        spaced = true;
                        return Step.MORE;
                    }
                    if (c == ')') {
                        return Step.CLOSED;
                    }
                    if (!spaced || c != '"' && c != '\'' && c != '(') {
                        return Step.FAILED;
                    }
                    titled = true;
                    titleEnd = c == '(' ? ')' : c;
                    part = Part.TITLE;
                    return Step.MORE;
                }
                case TITLE -> {
                    if (!escaped && c == titleEnd) {
                        part = Part.AFTER;
                    } else if (!escaped && c == '(' && titleEnd == ')') {
                        return Step.FAILED;
                    }
                    return Step.MORE;
                }
                case AFTER -> {
                    return blank ? Step.MORE : c == ')' ? Step.CLOSED : Step.FAILED;
                }
            }
            throw new IllegalStateException();
        }

        private Step plain(char c, boolean escaped) {
            if (c == ' ' || c == '\t') {
                part = Part.BLANK;
                spaced = true;
                return Step.MORE;
            }
            if (c < ' ' || c == 0x7F) {
                return Step.FAILED;
            }
            if (!escaped && c == ')' && depth-- == 0) {
                return Step.CLOSED;
            }
            if (!escaped && c == '(' && ++depth > MAX_PARENTHESES) {
                return Step.FAILED;
            }
            append(c, escaped);
            return Step.MORE;
        }

        /** A backslash is dropped once the character after it shows that it was an escape. */
        private void append(char c, boolean escaped) {
            if (escaped) {
                text.setLength(text.length() - 1);
            }
            text.append(c);
        }
    }
}
