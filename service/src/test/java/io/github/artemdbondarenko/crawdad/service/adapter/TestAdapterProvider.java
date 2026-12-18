package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import java.util.function.Consumer;

/**
 * An adapter that {@link AgentAdaptersTest} copies into a jar of its own, the way an adapter from outside the
 * service arrives. Provider and adapter in one class, so the jar needs only this class.
 */
public class TestAdapterProvider implements AgentAdapterProvider, AgentAdapter {

    @Override
    public AgentAdapter create(AdapterContext context) {
        return new TestAdapterProvider();
    }

    @Override
    public SessionStart startSession(String modeId) {
        return SessionStart.withoutExternalId("session");
    }

    @Override
    public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
        listener.accept(new AgentEvent.Start("m"));
        listener.accept(new AgentEvent.Delta("m", text));
        listener.accept(new AgentEvent.End("m"));
    }

    @Override
    public boolean executesRepositoryConfiguration() {
        return true;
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
}
