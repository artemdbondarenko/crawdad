package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.github.artemdbondarenko.crawdad.service.mode.ChosenMode;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonSessionStoreTest {

    private static final Instant CREATED = Instant.parse("2026-12-12T10:00:00Z");
    private static final Instant LAST_TURN = Instant.parse("2026-12-12T10:05:00Z");
    private static final String ENTRY = "{\"session_id\":\"3f2b\",\"adapter\":\"fake\",\"workdir\":\"/src/a\","
            + "\"external_id\":null,\"title\":\"hello\",\"created_at\":\"2026-12-12T10:00:00Z\","
            + "\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\"}";

    @TempDir
    Path temp;

    private DataDirectory directory;
    private JsonSessionStore store;
    private Path file;

    @BeforeEach
    void openStore() throws IOException {
        directory = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        store = JsonSessionStore.in(directory);
        file = directory.data().resolve("sessions.json");
    }

    @Test
    @Tag("SES-1")
    void entriesComeBackAsTheyWereSavedInTheirOrder() throws IOException {
        List<SessionEntry> entries = List.of(
                entry("one", "thread-1", SessionState.IDLE),
                entry("two", null, SessionState.WAITING),
                entry("three", "thread-3", SessionState.INTERRUPTED));

        store.save(entries);

        assertThat(JsonSessionStore.in(directory).load()).isEqualTo(entries);
        assertThat(store.file()).isEqualTo(file);
    }

    @Test
    @Tag("SES-1")
    @Tag("SES-8")
    void theFileHoldsTheVersionAndEveryFieldOfAnEntry() throws IOException {
        store.save(List.of(entry("one", "thread-1", SessionState.ANSWERING)));

        assertThat(Files.readString(file)).isEqualTo("{\"version\":1,\"sessions\":[{\"session_id\":\"one\","
                + "\"adapter\":\"codex\",\"workdir\":\"/src/a\",\"external_id\":\"thread-1\",\"title\":\"hello world\","
                + "\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:05:00Z\","
                + "\"state\":\"answering\"}]}");
    }

    @Test
    @Tag("SES-1")
    void theModeOfAChatComesBackWithItsDeviceAndTime() throws IOException {
        SessionEntry chosen = new SessionEntry("one", "codex", "/src/a", null, "hello world", CREATED, LAST_TURN,
                SessionState.IDLE, new ChosenMode("sandbox", "d1", LAST_TURN));
        SessionEntry reset = new SessionEntry("two", "codex", "/src/a", null, "hello world", CREATED, LAST_TURN,
                SessionState.IDLE, new ChosenMode("ask", null, LAST_TURN));

        store.save(List.of(chosen, reset));

        assertThat(Files.readString(file)).contains(
                "\"mode\":{\"id\":\"sandbox\",\"device\":\"d1\",\"at\":\"2026-12-12T10:05:00Z\"}");
        assertThat(JsonSessionStore.in(directory).load()).containsExactly(chosen, reset);
        assertThat(chosen.withState(SessionState.WAITING).mode()).isEqualTo(chosen.mode());
    }

    @Test
    @Tag("SES-1")
    @Tag("SES-32")
    void aRegistryWrittenBeforeThereWereModesIsReadWithoutThem() throws IOException {
        Files.writeString(file, "{\"version\":1,\"sessions\":[" + ENTRY + "]}");

        assertThat(store.load()).singleElement().extracting(SessionEntry::mode).isNull();
    }

    @Test
    @Tag("SES-1")
    @Tag("SES-46")
    void theMainChatOfASubchatComesBack() throws IOException {
        SessionEntry main = entry("one", null, SessionState.IDLE);
        SessionEntry forked = entry("two", null, SessionState.IDLE).asSubchatOf("one", false);
        SessionEntry fresh = entry("three", null, SessionState.IDLE).asSubchatOf("one", true);

        store.save(List.of(main, forked, fresh));

        assertThat(Files.readString(file)).containsOnlyOnce("\"without_fork\":true")
                .doesNotContain("\"without_fork\":false").contains("\"main_session_id\":\"one\"");
        assertThat(JsonSessionStore.in(directory).load()).containsExactly(main, forked, fresh);
        // Kept through every other change of the entry.
        assertThat(fresh.withState(SessionState.WAITING).withTurnAt(LAST_TURN.plusSeconds(1)).withExternalId("x")
                .withMode(new ChosenMode("ask", null, LAST_TURN)).withOwnerTitle("Export").withPinned(true)
                .withArchived(true)).returns("one", SessionEntry::mainSessionId).returns(true, SessionEntry::withoutFork);
    }

    @Test
    @Tag("SES-1")
    @Tag("SES-37")
    @Tag("SES-38")
    void theNameOfTheOwnerAndThePinComeBack() throws IOException {
        SessionEntry plain = entry("one", null, SessionState.IDLE);
        SessionEntry changed = plain.withOwnerTitle("Release notes").withPinned(true);

        store.save(List.of(changed, changed.withPinned(false), plain));

        assertThat(Files.readString(file)).containsOnlyOnce("\"pinned\":true").doesNotContain("\"pinned\":false")
                .contains("\"title\":\"hello world\"", "\"owner_title\":\"Release notes\"");
        assertThat(JsonSessionStore.in(directory).load())
                .containsExactly(changed, changed.withPinned(false), plain)
                .extracting(SessionEntry::shownTitle, SessionEntry::isPinned)
                .containsExactly(tuple("Release notes", true), tuple("Release notes", false),
                        tuple("hello world", false));
        // Kept through every other change of the entry.
        assertThat(changed.withState(SessionState.WAITING).withTurnAt(LAST_TURN.plusSeconds(1)).withExternalId("x")
                .withMode(new ChosenMode("ask", null, LAST_TURN)))
                .returns("Release notes", SessionEntry::ownerTitle).returns(true, SessionEntry::isPinned);
    }

    @Test
    @Tag("SES-1")
    @Tag("SES-39")
    void thatAChatIsArchivedComesBack() throws IOException {
        SessionEntry plain = entry("one", null, SessionState.IDLE);
        SessionEntry archived = plain.withArchived(true);

        store.save(List.of(archived, archived.withArchived(false)));

        assertThat(Files.readString(file)).containsOnlyOnce("\"archived\":true").doesNotContain("\"archived\":false");
        assertThat(JsonSessionStore.in(directory).load()).containsExactly(archived, plain)
                .extracting(SessionEntry::isArchived).containsExactly(true, false);
        assertThat(archived.withState(SessionState.INTERRUPTED).withOwnerTitle("x").withPinned(false)
                .withMode(new ChosenMode("ask", null, LAST_TURN)).isArchived()).isTrue();
    }

    @Test
    @Tag("FILE-4")
    void theFileIsPrivateInAPrivateDirectory() throws IOException {
        store.save(List.of(entry("one", null, SessionState.IDLE)));

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(directory.data())))
                .isEqualTo("rwx------");
    }

    @Test
    @Tag("FILE-5")
    void aSaveReplacesTheFileWholeAndLeavesNoTemporaryFileBehind() throws IOException {
        store.save(List.of(entry("one", null, SessionState.IDLE)));
        Object before = Files.readAttributes(file, "unix:ino").get("ino");

        store.save(List.of(entry("two", null, SessionState.IDLE)));

        // A new file took the name: a reader that had the old one open still reads it whole.
        assertThat(Files.readAttributes(file, "unix:ino").get("ino")).isNotEqualTo(before);
        assertThat(store.load()).extracting(SessionEntry::sessionId).containsExactly("two");
        try (Stream<Path> files = Files.list(directory.data())) {
            assertThat(files).containsExactly(file);
        }
    }

    @Test
    @Tag("SES-10")
    @Tag("START-9")
    void aMissingRegistryIsEmptyAndIsNotCreatedByReading() throws IOException {
        assertThat(store.load()).isEmpty();
        assertThat(file).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "{}", "{\"version\":1}", "{\"sessions\":[]}", "null",
            "{\"version\":1,\"sessions\":[null]}", "{\"version\":1,\"sessions\":{}}",
            "{\"version\":1,\"sessions\":[{\"session_id\":\"3f2b\"}]}",
            "{\"version\":1,\"sessions\":[" + "{\"session_id\":\"3f2b\",\"adapter\":\"fake\",\"workdir\":\"/src/a\","
                    + "\"title\":\"hello\",\"created_at\":\"2026-12-12T10:00:00Z\","
                    + "\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"sleeping\"}]}"})
    @Tag("START-9")
    void aFileThatIsNotARegistryIsToldAsSuchAndLeftAsItIs(String content) throws IOException {
        Files.writeString(file, content);

        assertThatThrownBy(store::load)
                .isInstanceOf(UnusableSessionRegistryException.class)
                .hasMessage("The registry of chats " + file + " is not a registry of chats; the file is left as it is")
                .hasNoCause();
        assertThat(file).hasContent(content);
    }

    @Test
    @Tag("START-9")
    @Tag("SES-26")
    void theRefusalDoesNotQuoteWhatTheFileHolds() throws IOException {
        Files.writeString(file, "{\"version\":1,\"sessions\":[" + ENTRY.replace("\"state\":\"idle\"",
                "\"state\":\"my secret title\"") + "]}");

        assertThatThrownBy(store::load)
                .isInstanceOf(UnusableSessionRegistryException.class)
                .hasMessageNotContaining("secret");
    }

    @Test
    @Tag("START-9")
    void aRegistryOfANewerVersionIsToldAsSuchAndLeftAsItIs() throws IOException {
        Files.writeString(file, "{\"version\":2,\"sessions\":[]}");

        assertThatThrownBy(store::load)
                .isInstanceOf(UnusableSessionRegistryException.class)
                .hasMessage("The registry of chats " + file + " was written by a newer version of Crawdad (format "
                        + "version 2); start that version; the file is left as it is");
        assertThat(file).hasContent("{\"version\":2,\"sessions\":[]}");
    }

    @Test
    @Tag("START-9")
    void aRegistryOfAnOlderUnknownVersionIsToldAsSuch() throws IOException {
        Files.writeString(file, "{\"version\":0,\"sessions\":[]}");

        assertThatThrownBy(store::load)
                .isInstanceOf(UnusableSessionRegistryException.class)
                .hasMessage("The registry of chats " + file + " has a format version this service does not know: 0;"
                        + " the file is left as it is");
    }

    @Test
    @Tag("START-9")
    void aRegistryThatCannotBeReadIsToldAsSuch() throws IOException {
        Files.writeString(file, "{\"version\":1,\"sessions\":[]}");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            assumeFalse(Files.isReadable(file), "the test runs as root");

            assertThatThrownBy(store::load)
                    .isInstanceOf(UnusableSessionRegistryException.class)
                    .hasMessage("The registry of chats " + file + " cannot be read: permission denied; the file is "
                            + "left as it is");
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    @Tag("START-9")
    void aRegistryThatIsADirectoryCannotBeRead() throws IOException {
        Files.createDirectory(file);

        assertThatThrownBy(store::load)
                .isInstanceOf(UnusableSessionRegistryException.class)
                .hasMessageStartingWith("The registry of chats " + file + " cannot be read: ");
    }

    @Test
    @Tag("SES-26")
    void anEntryDoesNotShowItsTitleOrExternalIdWhenPrinted() {
        assertThat(entry("one", "thread-1", SessionState.IDLE).toString())
                .contains("one").doesNotContain("hello").doesNotContain("thread-1");
    }

    private static SessionEntry entry(String id, String externalId, SessionState state) {
        return new SessionEntry(id, "codex", "/src/a", externalId, "hello world", CREATED, LAST_TURN, state,
                null);
    }
}
