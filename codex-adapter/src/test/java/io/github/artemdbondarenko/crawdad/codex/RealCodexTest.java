package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

/**
 * One question to the owner's real Codex CLI, from the {@code PATH}. It costs tokens and needs Codex CLI signed in,
 * so it runs only with {@code CRAWDAD_REAL_CODEX=1}; CI does not set it.
 */
@EnabledIf("codexIsThere")
class RealCodexTest {

    @TempDir
    Path workingDirectory;

    static boolean codexIsThere() {
        return "1".equals(System.getenv("CRAWDAD_REAL_CODEX")) && CodexAdapterProvider.find(System.getenv("PATH")).isPresent();
    }

    @Test
    @Tag("CODEX-2")
    @Tag("CODEX-6")
    void codexAnswersAQuestion() throws Exception {
        CodexAdapter adapter = CodexAdapterProvider.create(() -> workingDirectory, System.getenv("PATH"));
        try {
            List<AgentEvent> events = new ArrayList<>();
            adapter.sendMessage(adapter.startSession(), "Reply with the single word pong.", events::add);

            assertThat(events.getFirst()).isInstanceOf(AgentEvent.Start.class);
            assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
            String answer = events.stream().filter(AgentEvent.Delta.class::isInstance)
                    .map(event -> ((AgentEvent.Delta) event).text()).collect(Collectors.joining());
            assertThat(answer).containsIgnoringCase("pong");
        } finally {
            adapter.close();
        }
    }
}
