package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SessionRegistryTest {

    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");

    @Test
    @Tag("SES-8")
    @Tag("SES-10")
    void answersUnderWayWhenTheServiceStoppedBecomeInterruptedAndAreSaved() throws IOException {
        RecordingStore store = new RecordingStore(List.of(
                entry("idle", SessionState.IDLE),
                entry("answering", SessionState.ANSWERING),
                entry("waiting", SessionState.WAITING),
                entry("interrupted", SessionState.INTERRUPTED)));

        SessionRegistry registry = SessionRegistry.open(store);

        List<SessionEntry> expected = List.of(
                entry("idle", SessionState.IDLE),
                entry("answering", SessionState.INTERRUPTED),
                entry("waiting", SessionState.INTERRUPTED),
                entry("interrupted", SessionState.INTERRUPTED));
        assertThat(registry.snapshot()).isEqualTo(expected);
        assertThat(store.saves).containsExactly(expected);
    }

    @Test
    @Tag("SES-10")
    void aRegistryWithNoAnswerUnderWayIsNotWritten() throws IOException {
        RecordingStore store = new RecordingStore(List.of(
                entry("idle", SessionState.IDLE), entry("interrupted", SessionState.INTERRUPTED)));

        SessionRegistry registry = SessionRegistry.open(store);

        assertThat(registry.snapshot()).extracting(SessionEntry::sessionId).containsExactly("idle", "interrupted");
        assertThat(store.saves).isEmpty();
    }

    @Test
    @Tag("SES-10")
    void anEmptyRegistryIsNotWritten() throws IOException {
        RecordingStore store = new RecordingStore(List.of());

        assertThat(SessionRegistry.open(store).snapshot()).isEmpty();
        assertThat(store.saves).isEmpty();
    }

    @Test
    @Tag("SES-10")
    void aMarkThatCannotBeSavedFailsTheOpening() {
        SessionStore failing = new SessionStore() {
            @Override
            public List<SessionEntry> load() {
                return List.of(entry("answering", SessionState.ANSWERING));
            }

            @Override
            public void save(List<SessionEntry> entries) throws IOException {
                throw new IOException("disk full");
            }
        };

        assertThatThrownBy(() -> SessionRegistry.open(failing)).isInstanceOf(IOException.class)
                .hasMessage("disk full");
    }

    private static SessionEntry entry(String id, SessionState state) {
        return new SessionEntry(id, "fake", "/src/a", null, "title of " + id, AT, AT, state,
                new ChosenMode("sandbox", "d1", AT));
    }

    /** A store in memory that remembers every save. */
    private static final class RecordingStore implements SessionStore {

        private final List<SessionEntry> loaded;
        final List<List<SessionEntry>> saves = new ArrayList<>();

        RecordingStore(List<SessionEntry> loaded) {
            this.loaded = loaded;
        }

        @Override
        public List<SessionEntry> load() {
            return loaded;
        }

        @Override
        public void save(List<SessionEntry> entries) {
            saves.add(List.copyOf(entries));
        }
    }
}
