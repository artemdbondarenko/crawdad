package io.github.artemdbondarenko.crawdad.adapter;

import java.nio.file.Path;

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
}
