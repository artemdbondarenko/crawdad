package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What {@code git status --porcelain=v2 -z} says. Paths are {@link RawText}, relative to the root of the repository.
 *
 * @param tracked what is in git by its path: the last commit's side of each entry that differs
 * @param untracked the files git does not know
 * @param nested the repositories git met in the folder
 * @param hidden the files and, with a slash at the end, the folders that the rules hide
 * @param closedFolders how many folders git could not open
 */
record StatusOutput(Map<String, Committed> tracked, List<String> untracked, Set<String> nested, Set<String> hidden,
        int closedFolders) {

    static final String[] COMMAND = {"status", "--porcelain=v2", "-z", "--untracked-files=all", "--ignored=matching",
        "--no-renames", "--ignore-submodules=all", "--", "."};

    private static final int MAX_PATH = 4096;
    private static final String NOTHING = "000000";
    /** A name of several lines cannot pass for more than it says: the end of the message is asked for too. */
    private static final Pattern CLOSED = Pattern.compile("^warning: could not open directory '.*': [^':\\n]+$",
            Pattern.MULTILINE);

    /** A file in the last commit: its mode and its object; {@link #NONE} when it is not there. */
    record Committed(String mode, String object) {

        static final Committed NONE = new Committed(null, null);

        boolean exists() {
            return object != null;
        }

        boolean isSubmodule() {
            return "160000".equals(mode);
        }

        boolean isLink() {
            return "120000".equals(mode);
        }

        boolean isExecutable() {
            return "100755".equals(mode);
        }
    }

    static StatusOutput parse(byte[] out, byte[] err) throws IOException {
        Map<String, Committed> tracked = new LinkedHashMap<>();
        List<String> untracked = new ArrayList<>();
        Set<String> nested = new LinkedHashSet<>();
        Set<String> hidden = new LinkedHashSet<>();
        for (String entry : RawText.split(out)) {
            switch (entry.isEmpty() ? ' ' : entry.charAt(0)) {
                case '1' -> committed(tracked, entry.split(" ", 9), 3, 6);
                // In a conflict the second of the three sides is the last commit.
                case 'u' -> committed(tracked, entry.split(" ", 11), 4, 8);
                case '?' -> {
                    String path = checked(entry.substring(2));
                    if (path.endsWith("/")) {
                        nested.add(path.substring(0, path.length() - 1));
                    } else {
                        untracked.add(path);
                    }
                }
                case '!' -> hidden.add(checked(entry.substring(2)));
                default -> throw new IOException("git status says something unknown");
            }
        }
        return new StatusOutput(tracked, untracked, nested, hidden,
                (int) CLOSED.matcher(RawText.of(err)).results().count());
    }

    private static void committed(Map<String, Committed> tracked, String[] fields, int mode, int object)
            throws IOException {
        if (fields.length <= object + 1) {
            throw new IOException("git status says something unknown");
        }
        tracked.put(checked(fields[fields.length - 1]), fields[mode].equals(NOTHING) ? Committed.NONE
                : new Committed(fields[mode], fields[object]));
    }

    /** Whether the rules hide {@code path}, by itself or with a folder around it. */
    boolean hides(String path) {
        if (hidden.contains(path)) {
            return true;
        }
        for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
            if (hidden.contains(path.substring(0, slash + 1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Git makes no path with an empty part, {@code .}, {@code ..} or {@code .git} in it; only a forged one has it. One
     * that is longer than the system takes is forged too, and would not fit a message.
     */
    static String checked(String path) throws IOException {
        if (path.length() > MAX_PATH) {
            throw new IOException("A path longer than any file has");
        }
        String folders = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        for (String part : folders.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.equals(".git")) {
                throw new IOException("A path git does not make");
            }
        }
        return path;
    }
}
