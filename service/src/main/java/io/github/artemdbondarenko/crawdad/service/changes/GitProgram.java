package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The git of the machine ({@code CHG-3}). */
final class GitProgram {

    /** The first one with {@code GIT_NO_LAZY_FETCH}: an older git would go to the network for a missing object. */
    private static final int[] OLDEST = {2, 45};
    private static final Pattern VERSION = Pattern.compile("git version (\\d{1,5})\\.(\\d{1,5}).*", Pattern.DOTALL);

    private GitProgram() {}

    /** The first git in {@code searchPath} that does not lie in {@code workingFolder}, where the agent may write. */
    static Optional<Path> find(String searchPath, Path workingFolder) {
        for (String folder : searchPath.split(":")) {
            try {
                Path program = Path.of(folder, "git");
                if (program.isAbsolute() && Files.isRegularFile(program) && Files.isExecutable(program)
                        && !program.normalize().startsWith(workingFolder)
                        && !program.toRealPath().startsWith(workingFolder)) {
                    return Optional.of(program);
                }
            } catch (InvalidPathException | IOException e) {
                // No program there: the next folder.
            }
        }
        return Optional.empty();
    }

    /** Whether the git that said {@code version} obeys every ban of a count. */
    static boolean isNewEnough(String version) {
        Matcher parts = VERSION.matcher(version);
        if (!parts.matches()) {
            return false;
        }
        int major = Integer.parseInt(parts.group(1));
        return major > OLDEST[0] || major == OLDEST[0] && Integer.parseInt(parts.group(2)) >= OLDEST[1];
    }
}
