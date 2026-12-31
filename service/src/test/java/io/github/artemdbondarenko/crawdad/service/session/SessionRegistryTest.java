package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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

    @Test
    @Tag("SES-46")
    void aLinkToAChatThatCannotBeAMainChatIsNone() throws IOException {
        RecordingStore store = new RecordingStore(List.of(
                entry("main", SessionState.IDLE),
                entry("subchat", SessionState.IDLE).asSubchatOf("main", true),
                entry("of a subchat", SessionState.IDLE).asSubchatOf("subchat", true),
                entry("of itself", SessionState.IDLE).asSubchatOf("of itself", true),
                entry("lost", SessionState.IDLE).asSubchatOf("deleted", true),
                // Its main chat is no subchat any more.
                entry("of the lost", SessionState.IDLE).asSubchatOf("lost", false),
                entry("ring one", SessionState.IDLE).asSubchatOf("ring two", false),
                entry("ring two", SessionState.IDLE).asSubchatOf("ring one", false)));

        List<SessionEntry> read = SessionRegistry.open(store).snapshot();

        assertThat(read).filteredOn(SessionEntry::isSubchat)
                .extracting(SessionEntry::sessionId, SessionEntry::mainSessionId)
                .containsExactly(tuple("subchat", "main"), tuple("of the lost", "lost"));
        assertThat(read).filteredOn(entry -> !entry.isSubchat()).hasSize(6)
                .extracting(SessionEntry::withoutFork).containsOnlyNulls();
        assertThat(store.saves).isEmpty();
    }

    @Test
    @Tag("SES-35")
    void aResetChangesTheFreeModesChosenUpToThen() throws IOException {
        Instant later = AT.plusSeconds(1);
        ChosenMode safe = new ChosenMode("ask", null, later);
        RecordingStore store = new RecordingStore(List.of(
                of("free", "fake", new ChosenMode("sandbox", "d1", AT)),
                of("confined", "fake", new ChosenMode("read", "d1", AT)),
                of("later", "fake", new ChosenMode("sandbox", "d1", later)),
                of("none", "fake", null),
                of("excepted", "fake", new ChosenMode("sandbox", "d1", AT)),
                // The same id may be anything in another adapter.
                of("other", "codex", new ChosenMode("read", "d1", AT))));
        SessionRegistry registry = SessionRegistry.open(store);

        SessionRegistry.Reset reset = registry.resetModes("fake", Set.of("ask", "read"), safe, AT, Set.of("excepted"));

        assertThat(reset).isEqualTo(new SessionRegistry.Reset(2, List.of("free")));
        assertThat(registry.snapshot()).extracting(entry -> entry.mode() == null ? null : entry.mode().id())
                .containsExactly("ask", "read", "sandbox", null, "sandbox", null);
        assertThat(store.saves).containsExactly(registry.snapshot());
        // With nothing to reset, nothing is written.
        assertThat(registry.resetModes("fake", Set.of("ask", "read"), safe, AT, Set.of("excepted")).count()).isZero();
        assertThat(store.saves).hasSize(1);
    }

    @Test
    @Tag("SES-52")
    void severalChatsChangeTogetherWithANewOneInOneWrite() throws IOException {
        RecordingStore store = new RecordingStore(List.of(entry("one", SessionState.IDLE),
                entry("two", SessionState.IDLE), entry("three", SessionState.IDLE)));
        SessionRegistry registry = SessionRegistry.open(store);
        List<SessionEntry> archived = List.of(entry("one", SessionState.IDLE).withArchived(true),
                entry("three", SessionState.IDLE).withArchived(true));

        registry.replaceAll(archived);
        assertThat(store.saves).hasSize(1);
        assertThat(registry.snapshot()).extracting(SessionEntry::isArchived).containsExactly(true, false, true);

        registry.add(entry("four", SessionState.IDLE), List.of(entry("one", SessionState.IDLE)));
        assertThat(store.saves).hasSize(2);
        assertThat(registry.snapshot()).extracting(SessionEntry::sessionId, SessionEntry::isArchived).containsExactly(
                tuple("one", false), tuple("two", false), tuple("three", true), tuple("four", false));
    }

    @Test
    @Tag("SES-52")
    void whatIsKeptHoldsForThisRunAlsoWhenItCannotBeSaved() throws IOException {
        SessionStore failing = new SessionStore() {
            @Override
            public List<SessionEntry> load() {
                return List.of(entry("one", SessionState.IDLE), entry("two", SessionState.IDLE));
            }

            @Override
            public void save(List<SessionEntry> entries) throws IOException {
                throw new IOException("full");
            }
        };
        SessionRegistry registry = SessionRegistry.open(failing);

        registry.keepAll(List.of(entry("one", SessionState.IDLE).withArchived(true),
                entry("two", SessionState.IDLE).withArchived(true)));

        assertThat(registry.snapshot()).extracting(SessionEntry::isArchived).containsExactly(true, true);
    }

    @Test
    @Tag("SES-1")
    void aRemovedChatIsGoneFromTheRegistryAndTheStore() throws IOException {
        RecordingStore store = new RecordingStore(List.of(entry("one", SessionState.IDLE),
                entry("two", SessionState.IDLE), entry("three", SessionState.IDLE)));
        SessionRegistry registry = SessionRegistry.open(store);

        registry.remove("two");

        assertThat(registry.snapshot()).extracting(SessionEntry::sessionId).containsExactly("one", "three");
        assertThat(store.saves).containsExactly(registry.snapshot());
        // Neither a second time nor a late change brings it back.
        registry.remove("two");
        assertThat(store.saves).hasSize(1);
        registry.keep(entry("two", SessionState.IDLE));
        assertThat(registry.snapshot()).extracting(SessionEntry::sessionId).containsExactly("one", "three");
    }

    @Test
    @Tag("SES-1")
    void aChatWhoseRemovalCannotBeSavedStays() throws IOException {
        SessionStore failing = new SessionStore() {
            @Override
            public List<SessionEntry> load() {
                return List.of(entry("one", SessionState.IDLE));
            }

            @Override
            public void save(List<SessionEntry> entries) throws IOException {
                throw new IOException("disk full");
            }
        };
        SessionRegistry registry = SessionRegistry.open(failing);

        assertThatThrownBy(() -> registry.remove("one")).isInstanceOf(IOException.class).hasMessage("disk full");
        assertThat(registry.snapshot()).extracting(SessionEntry::sessionId).containsExactly("one");
    }

    private static SessionEntry of(String id, String adapter, ChosenMode mode) {
        return new SessionEntry(id, adapter, "/src/a", null, id, AT, AT, SessionState.IDLE, mode);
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
