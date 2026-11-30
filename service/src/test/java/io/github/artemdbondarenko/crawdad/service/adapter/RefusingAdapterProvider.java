package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider;

/** A provider whose agent is not there: it refuses with a line of its own, for {@link AgentAdaptersTest}. */
public final class RefusingAdapterProvider implements AgentAdapterProvider {

    @Override
    public AgentAdapter create(AdapterContext context) throws AdapterStartException {
        // Longer than a value of the log may be, so the test sees that the line is not cut.
        throw new AdapterStartException("The echo agent " + "is not installed, ".repeat(15) + "so;\ninstall it first");
    }
}
