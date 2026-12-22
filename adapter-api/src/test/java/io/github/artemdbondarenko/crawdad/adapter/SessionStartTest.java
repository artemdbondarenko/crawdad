package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SessionStartTest {

    @Test
    @Tag("ADAPTER-23")
    void aSessionOfAnAdapterThatCannotResumeHasNoExternalId() {
        SessionStart start = SessionStart.withoutExternalId("s1");

        assertThat(start.id()).isEqualTo("s1");
        assertThat(start.externalId()).isEmpty();
    }

    @Test
    @Tag("ADAPTER-23")
    void aResumableSessionCarriesItsExternalId() {
        SessionStart start = SessionStart.resumable("s1", "thread-7");

        assertThat(start.id()).isEqualTo("s1");
        assertThat(start.externalId()).contains("thread-7");
    }

    @Test
    @Tag("ADAPTER-23")
    void aSessionNeedsAnIdAndAnExternalIdIsNeverEmpty() {
        assertThatThrownBy(() -> SessionStart.withoutExternalId(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SessionStart.withoutExternalId("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SessionStart.resumable("s1", "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SessionStart.resumable("s1", null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new SessionStart("s1", null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @Tag("ADAPTER-29")
    void theExternalIdStaysOutOfItsTextForm() {
        assertThat(SessionStart.resumable("s1", "thread-7").toString())
                .contains("s1").contains("<hidden>").doesNotContain("thread-7");
        assertThat(SessionStart.withoutExternalId("s1")).hasToString("SessionStart[id=s1, externalId=none]");
    }

    @Test
    @Tag("ADAPTER-27")
    void anAdapterThatCannotResumeReportsEverySessionAsGoneWithoutItsId() {
        AgentAdapter adapter = new NoResume();

        assertThatThrownBy(() -> adapter.resumeSession("thread-7", "default"))
                .isInstanceOf(SessionGoneException.class)
                .hasMessage("This adapter does not resume sessions")
                .hasMessageNotContaining("thread-7");
    }

    @Test
    @Tag("ADAPTER-36")
    @Tag("ADAPTER-38")
    void anAdapterThatSaysNothingOfModesHasNoneAndCannotDropGrants() {
        AgentAdapter adapter = new NoResume();

        assertThat(adapter.modes()).isEmpty();
        assertThatThrownBy(() -> adapter.dropSessionGrants("s1"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("This adapter cannot drop what the owner allowed for a session");
    }

    @Test
    @Tag("ADAPTER-41")
    @Tag("ADAPTER-43")
    void anAdapterThatCannotListTheConfigurationSaysSoInsteadOfAnEmptyList() {
        assertThatThrownBy(() -> new NoResume().repositoryConfiguration())
                .isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("This adapter cannot list what its agent reads from the working folder");
    }

    @Test
    @Tag("ADAPTER-27")
    void busyAndGoneKeepTheirCause() {
        IllegalStateException cause = new IllegalStateException("writer");

        assertThat(new SessionBusyException("held", cause)).hasMessage("held").hasCause(cause);
        assertThat(new SessionBusyException("held")).hasNoCause();
        assertThat(new SessionGoneException("lost", cause)).hasMessage("lost").hasCause(cause);
    }

    @Test
    @Tag("ADAPTER-46")
    void anAdapterDoesNotHideThePlacesOfDeviceKeysByDefault() {
        assertThat(new NoResume().hidesPaths()).isFalse();
    }

    /** An adapter that leaves {@link AgentAdapter#resumeSession} as it is. */
    private static final class NoResume implements AgentAdapter {

        @Override
        public SessionStart startSession(String modeId) {
            return new SessionStart("s1", Optional.empty());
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
