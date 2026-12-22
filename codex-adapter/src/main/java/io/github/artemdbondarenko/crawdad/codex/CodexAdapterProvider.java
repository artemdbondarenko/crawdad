package io.github.artemdbondarenko.crawdad.codex;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * What the service loads from {@code codex-adapter-<version>.jar}: creates the adapter {@code codex} with the
 * {@code codex} found on the {@code PATH} of the service ({@code CODEX-1}, {@code CODEX-2}).
 */
public final class CodexAdapterProvider implements AgentAdapterProvider {

    static final String NOT_INSTALLED = "Codex CLI is not found on PATH; install it, for example with"
            + " npm install -g @openai/codex, and sign in with an API key: " + CodexAdapter.SIGN_IN;

    @Override
    public AgentAdapter create(AdapterContext context) throws AdapterStartException {
        return create(context, System.getenv("PATH"));
    }

    /** As {@link #create(AdapterContext)}, with {@code path} for the {@code PATH} of the service. */
    static CodexAdapter create(AdapterContext context, String path) throws AdapterStartException {
        Path codex = find(path).orElseThrow(() -> new AdapterStartException(NOT_INSTALLED));
        return CodexAdapter.start(List.of(codex.toString(), "app-server"), context.workingDirectory(),
                context.protectedPaths(), CodexAdapter.TIMEOUTS);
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
