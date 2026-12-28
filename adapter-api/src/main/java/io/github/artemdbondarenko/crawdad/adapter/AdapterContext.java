package io.github.artemdbondarenko.crawdad.adapter;

import java.nio.file.Path;
import java.util.List;

/**
 * What the service gives an adapter when it creates it ({@code specs/agent-adapters.md}, "Adapter interface").
 * More may be added here without changing {@link AgentAdapterProvider#create(AdapterContext)}.
 */
public interface AdapterContext {

    /**
     * The folder the agent works in: the value of {@code --workdir}, or the current folder of the service; absolute,
     * with symbolic links resolved, and an existing directory ({@code ADAPTER-12}). The service does not create or
     * change it. An adapter that has no use for a folder ignores it.
     */
    Path workingDirectory();

    /**
     * The places where clients on the machine of the service keep their device keys: absolute paths of folders, some
     * of which may not exist ({@code ADAPTER-45}). An adapter that hides them from its agent says so in
     * {@link Mode#hidesPaths()} or {@link AgentAdapter#hidesPaths()}.
     */
    default List<Path> protectedPaths() {
        return List.of();
    }

    /**
     * The runtime directory of the service: the folder of its control socket, absolute ({@code ADAPTER-55}). The
     * adapter may create files and folders in it, but must not touch the control socket or the lock of the service.
     * The service always gives one; an adapter that has no use for it does not call this.
     *
     * @throws UnsupportedOperationException in a context that gives no runtime directory, such as one a test makes
     */
    default Path runtimeDirectory() {
        throw new UnsupportedOperationException("This context gives no runtime directory");
    }
}
