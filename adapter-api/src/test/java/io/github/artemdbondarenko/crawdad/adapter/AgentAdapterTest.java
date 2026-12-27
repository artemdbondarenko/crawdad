package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class AgentAdapterTest {

    @Test
    @Tag("ADAPTER-48")
    void anAdapterThatSaysNothingOfTheRecordsOfItsAgentSupportsNoChangeOfThem() {
        AgentAdapter adapter = new Bare();

        assertThat(adapter.deleteSession("external")).isEqualTo(DeleteOutcome.UNSUPPORTED);
        assertThat(adapter.renameSession("external", "Release notes")).isEqualTo(ChangeOutcome.UNSUPPORTED);
        assertThat(adapter.archiveSession("external")).isEqualTo(ChangeOutcome.UNSUPPORTED);
        assertThat(adapter.unarchiveSession("external")).isEqualTo(ChangeOutcome.UNSUPPORTED);
    }

    @Test
    @Tag("ADAPTER-52")
    void anAdapterThatSaysNothingOfPicturesTakesNone() {
        assertThat(new Bare().takesPictures("s1")).isFalse();
    }

    @Test
    @Tag("ADAPTER-53")
    void anAdapterWithoutPicturesGetsTheTextOfTheMessage() {
        Bare adapter = new Bare();
        Consumer<AgentEvent> listener = event -> {};

        adapter.sendMessage("s1", new OwnerMessage("hello", List.of()), "ask", listener);

        assertThat(adapter.sent).containsExactly("s1", "hello", "ask", listener);
    }

    /** Only what every adapter has to have. */
    private static final class Bare implements AgentAdapter {

        private List<Object> sent = List.of();

        @Override
        public SessionStart startSession(String modeId) {
            return SessionStart.withoutExternalId("s1");
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            sent = List.of(sessionId, text, modeId, listener);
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
}
