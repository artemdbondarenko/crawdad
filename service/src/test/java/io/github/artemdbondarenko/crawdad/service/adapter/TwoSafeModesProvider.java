package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import java.util.List;
import java.util.Set;

/** An adapter whose list of modes breaks the rules; {@link AgentAdaptersTest} copies it into a jar. */
public final class TwoSafeModesProvider extends TestAdapterProvider {

    @Override
    public AgentAdapter create(AdapterContext context) {
        return new TwoSafeModesProvider();
    }

    @Override
    public List<Mode> modes() {
        return List.of(mode("ask"), mode("read"));
    }

    private static Mode mode(String id) {
        return new Mode(id, id, id, Set.of(), Mode.Decider.OWNER, Mode.Bound.OS_SANDBOX, true);
    }
}
