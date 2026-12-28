package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import java.util.function.Consumer;

/**
 * An adapter that names its working folder as its session, in the mode {@code places} the places of device keys, or
 * in the mode {@code runtime} its runtime directory, so {@link AgentAdaptersTest} can see what it got.
 * Provider and adapter in one class, so the jar needs only this class.
 */
public final class FolderAdapterProvider implements AgentAdapterProvider, AgentAdapter {

    private final String folder;
    private final String places;
    private final String runtime;

    public FolderAdapterProvider() {
        this("", "", "");
    }

    private FolderAdapterProvider(String folder, String places, String runtime) {
        this.folder = folder;
        this.places = places;
        this.runtime = runtime;
    }

    @Override
    public AgentAdapter create(AdapterContext context) {
        return new FolderAdapterProvider(context.workingDirectory().toString(), context.protectedPaths().toString(),
                context.runtimeDirectory().toString());
    }

    @Override
    public SessionStart startSession(String modeId) {
        return SessionStart.withoutExternalId(switch (modeId) {
            case "places" -> places;
            case "runtime" -> runtime;
            default -> folder;
        });
    }

    @Override
    public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void answer(String sessionId, String requestId, String optionId) {}

    @Override
    public boolean canStop() {
        return false;
    }

    @Override
    public void stop(String sessionId) {}

    @Override
    public void endSession(String sessionId) {}

    @Override
    public boolean executesRepositoryConfiguration() {
        return false;
    }
}
