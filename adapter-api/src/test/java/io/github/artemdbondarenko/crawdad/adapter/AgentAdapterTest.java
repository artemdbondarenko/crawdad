package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    void anAdapterThatSaysNothingOfPicturesSupportsNone() {
        assertThat(new Bare().givePictures("s1", List.of(new Picture("image/png", new byte[1]))))
                .isEqualTo(PicturesOutcome.NOT_SUPPORTED);
    }

    @Test
    @Tag("ADAPTER-58")
    @Tag("ADAPTER-59")
    void anAdapterThatSaysNothingOfForksMakesNone() {
        AgentAdapter adapter = new Bare();

        assertThat(adapter.canForkSessions()).isFalse();
        assertThatThrownBy(() -> adapter.forkSession("external", "ask")).isInstanceOf(SessionForkException.class)
                .hasMessageNotContaining("external");
    }

    @Test
    @Tag("ADAPTER-56")
    void aPictureTheAgentHasMadeKeepsItsContentAndNamesNeitherItNorItsFile() {
        byte[] content = {1, 2, 3};
        var made = new AgentEvent.PictureMade("m1", content, "/tmp/cat.png");
        content[0] = 9;
        made.content()[1] = 9;

        assertThat(made.content()).containsExactly(1, 2, 3);
        assertThat(made).hasToString("PictureMade[messageId=m1, 3 bytes]")
                .isEqualTo(new AgentEvent.PictureMade("m1", new byte[] {1, 2, 3}, "/tmp/cat.png"))
                .isNotEqualTo(new AgentEvent.PictureMade("m1", new byte[] {1, 2, 3}, null));
        assertThat(new AgentEvent.PictureMade("m1", null, null).content()).isNull();
        assertThatThrownBy(() -> new AgentEvent.PictureMade("m1", null, "")).hasMessage("Empty path");
    }

    /** Only what every adapter has to have. */
    private static final class Bare implements AgentAdapter {

        @Override
        public SessionStart startSession(String modeId) {
            return SessionStart.withoutExternalId("s1");
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {}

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
