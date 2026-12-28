package io.github.artemdbondarenko.crawdad.codex;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider;
import java.io.File;
import java.nio.file.Files;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What the service loads from {@code codex-adapter-<version>.jar}: creates the adapter {@code codex} with the
 * {@code codex} found on the {@code PATH} of the service ({@code CODEX-1}, {@code CODEX-2}).
 */
public final class CodexAdapterProvider implements AgentAdapterProvider {

    /** The folder of the runtime directory Codex runs in ({@code CODEX-2}). */
    static final String PROCESS_FOLDER = "codex";
    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rwx------");

    static final String NOT_INSTALLED = "Codex CLI is not found on PATH; install it, for example with"
            + " npm install -g @openai/codex, and sign in with an API key: " + CodexAdapter.SIGN_IN;

    @Override
    public AgentAdapter create(AdapterContext context) throws AdapterStartException {
        return create(context, System.getenv("PATH"));
    }

    /** As {@link #create(AdapterContext)}, with {@code path} for the {@code PATH} of the service. */
    static CodexAdapter create(AdapterContext context, String path) throws AdapterStartException {
        Path codex = find(path).orElseThrow(() -> new AdapterStartException(NOT_INSTALLED));
        return CodexAdapter.start(List.of(codex.toString(), "app-server"),
                processDirectory(context.runtimeDirectory()), context.workingDirectory(), context.protectedPaths(),
                CodexAdapter.TIMEOUTS);
    }

    /**
     * The folder {@code codex} of {@code runtimeDirectory}, made anew: empty and open to the owner's OS user only, so
     * that Codex starts in no repository and finds nothing of an earlier run there ({@code CODEX-2}).
     *
     * @throws AdapterStartException naming the folder, when it lies inside a repository or cannot be made
     */
    static Path processDirectory(Path runtimeDirectory) throws AdapterStartException {
        Path folder = runtimeDirectory.toAbsolutePath().normalize().resolve(PROCESS_FOLDER);
        for (Path above = folder; above != null; above = above.getParent()) {
            if (Files.exists(above.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                throw new AdapterStartException("Codex CLI would start in " + folder + ", which lies inside the"
                        + " repository " + above + "; set XDG_RUNTIME_DIR to a folder outside every repository");
            }
        }
        try {
            if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
                delete(folder);
            }
            Files.createDirectories(folder.getParent());
            Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
            // The umask may have taken some of it away.
            Files.setPosixFilePermissions(folder, OWNER_ONLY);
        } catch (IOException e) {
            throw new AdapterStartException("Codex CLI cannot get a folder of its own in " + folder + ": "
                    + e.getMessage() + "; check that the runtime directory of Crawdad can be written", e);
        }
        return folder;
    }

    /** Removes {@code path} and everything below it, without following a link out of it. */
    private static void delete(Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            try (Stream<Path> entries = Files.list(path)) {
                for (Path entry : entries.toList()) {
                    delete(entry);
                }
            }
        }
        Files.delete(path);
    }

    /**
     * The first executable file {@code codex} in the folders of {@code path}, as a shell finds it. An empty entry,
     * which a shell takes for the current folder, is skipped: the working folder is not a place to run programs from.
     */
    static Optional<Path> find(String path) {
        if (path == null) {
            return Optional.empty();
        }
        for (String folder : path.split(File.pathSeparator)) {
            if (folder.isEmpty()) {
                continue;
            }
            try {
                Path candidate = Path.of(folder, "codex");
                if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return Optional.of(candidate);
                }
            } catch (InvalidPathException e) {
                // Not a folder; a shell would not find codex there either.
            }
        }
        return Optional.empty();
    }
}
