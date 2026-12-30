package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.changes.StatusOutput.Committed;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds which of the new files were deleted ones under another name. Git looks only at these: an index of the whole
 * repository would take long, and git knows no way to add the files it does not track ({@code CHG-9}).
 */
final class Renames {

    private static final String INDEX = "renames";
    private static final byte[] NO_INPUT = {};

    /** One side of a possible rename; {@code path} is relative to the root of the repository. */
    record Side(String path, Committed content) {}

    private Renames() {}

    /** The old path of each renamed file by its new one. */
    static Map<String, String> find(List<Side> gone, List<Side> added, GitDirectory directory, GitProcess git)
            throws IOException {
        Map<String, String> renames = new HashMap<>();
        if (gone.isEmpty() || added.isEmpty()) {
            return renames;
        }
        Map<String, String> places = directory.placesOfIndex(INDEX);
        Files.deleteIfExists(directory.folder().resolve(INDEX));
        // Left by a git that was ended with its count.
        Files.deleteIfExists(directory.folder().resolve(INDEX + ".lock"));
        StringBuilder before = new StringBuilder();
        StringBuilder after = new StringBuilder();
        for (Side side : gone) {
            entry(before, side.content().mode(), side.content().object(), side.path());
            entry(after, "0", directory.noObject(), side.path());
        }
        added.forEach(side -> entry(after, side.content().mode(), side.content().object(), side.path()));

        git.run(directory.folder(), places, RawText.bytes(before.toString()), "update-index", "-z", "--index-info");
        String tree = new String(git.run(directory.folder(), places, NO_INPUT, "write-tree", "--missing-ok"),
                StandardCharsets.US_ASCII).strip();
        git.run(directory.folder(), places, RawText.bytes(after.toString()), "update-index", "-z", "--index-info");
        List<String> found = RawText.split(git.run(directory.folder(), places, NO_INPUT, "diff-index", "--cached",
                "--no-ext-diff", "--no-textconv", "-M", "-l300", "--raw", "-z", tree));
        int next = 0;
        while (next < found.size()) {
            boolean renamed = found.get(next).contains(" R");
            if (renamed) {
                renames.put(found.get(next + 2), found.get(next + 1));
            }
            next += renamed || found.get(next).contains(" C") ? 3 : 2;
        }
        return renames;
    }

    private static void entry(StringBuilder index, String mode, String object, String path) {
        index.append(mode).append(' ').append(object).append('\t').append(path).append('\0');
    }
}
