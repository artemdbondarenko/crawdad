package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Content;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The lines of a changed file, old and new ones in one text ({@code CHG-12}). Git compares two objects that the count
 * named, so what is on the disk by now does not matter.
 */
final class FileLines {

    /** More than any file that is compared has, so that the whole of it is around a change. */
    private static final String ALL_AROUND = "-U1000000";
    private static final byte[] NO_INPUT = {};

    private FileLines() {}

    /** {@code folder} is where git starts, and {@code places} lead it to the objects. */
    static List<FileLine> of(ChangedFile file, Path folder, Map<String, String> places, GitProcess git,
            Deadline deadline) throws IOException {
        String before = file.oldObject();
        String now = file.newObject();
        if (before == null || now == null) {
            return all(before == null ? FileLine.Change.ADDED : FileLine.Change.REMOVED,
                    content(before == null ? now : before, folder, places, git, deadline));
        }
        // Lines that differ in nothing but their ends look the same: the kind of the content tells the rest.
        if (before.equals(now) || file.content() == Content.LINE_ENDS) {
            return all(FileLine.Change.SAME, content(now, folder, places, git, deadline));
        }
        return parse(RawText.of(git.run(folder, places, NO_INPUT, "diff", "--no-ext-diff", "--no-textconv",
                "--no-color", "--text", ALL_AROUND, before, now)));
    }

    private static String content(String object, Path folder, Map<String, String> places, GitProcess git,
            Deadline deadline) throws IOException {
        try (GitObjects objects = new GitObjects(git.talk(folder, places, GitObjects.COMMAND), deadline)) {
            long size = objects.size(object);
            if (size < 0 || size > Contents.MAX_BYTES) {
                throw new IOException("The content is not there");
            }
            return RawText.of(objects.content(object, (int) size));
        }
    }

    private static List<FileLine> all(FileLine.Change change, String content) {
        List<FileLine> lines = new ArrayList<>();
        for (int start = 0; start < content.length();) {
            int end = end(content, start);
            lines.add(line(change, content.substring(start, end)));
            start = end + 1;
        }
        return lines;
    }

    private static int end(String text, int start) {
        int end = text.indexOf('\n', start);
        return end < 0 ? text.length() : end;
    }

    /** The lines after the head of the only hunk. */
    private static List<FileLine> parse(String diff) throws IOException {
        List<FileLine> lines = new ArrayList<>();
        int head = diff.indexOf("\n@@ ");
        if (head < 0) {
            throw new IOException("git diff says something unknown");
        }
        for (int start = end(diff, head + 1) + 1; start < diff.length();) {
            int end = end(diff, start);
            String text = diff.substring(Math.min(start + 1, end), end);
            switch (diff.charAt(start)) {
                case ' ' -> lines.add(line(FileLine.Change.SAME, text));
                case '+' -> lines.add(line(FileLine.Change.ADDED, text));
                case '-' -> lines.add(line(FileLine.Change.REMOVED, text));
                // Only says that the line before it has no end.
                case '\\' -> { }
                default -> throw new IOException("git diff says something unknown");
            }
            start = end + 1;
        }
        return lines;
    }

    private static FileLine line(FileLine.Change change, String raw) {
        String text = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
        // What is not UTF-8 becomes the sign of a character that could not be read.
        return new FileLine(change, new String(RawText.bytes(text), StandardCharsets.UTF_8), false);
    }
}
