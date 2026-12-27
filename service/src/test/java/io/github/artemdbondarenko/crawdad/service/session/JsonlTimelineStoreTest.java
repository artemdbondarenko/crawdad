package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Agent;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Approval;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.ChangedBy;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.End;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Mode;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Note;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.NoteKind;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Option;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Tool;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.User;
import io.github.artemdbondarenko.crawdad.service.session.TimelineStore.TimelineFullException;
import io.github.artemdbondarenko.crawdad.service.session.TimelineStore.TimelinePage;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.storage.JsonText;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

class JsonlTimelineStoreTest {

    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");
    private static final String CHAT = "3f2b9c1e-0000-4000-8000-000000000001";
    private static final String OTHER = "3f2b9c1e-0000-4000-8000-000000000002";
    private static final int PAGE = 64 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    @TempDir
    Path temp;

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Handler collect = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };
    // Held in a field: java.util.logging keeps loggers only weakly.
    private final Logger log = Logger.getLogger(JsonlTimelineStore.class.getName());
    private DataDirectory data;
    private Path directory;
    private JsonlTimelineStore store;

    private static final Picture PICTURE =
            new Picture("8f1c0a7be2d94c35a6107f3e5b2c9de2", "image/png", 3840, 2160);

    @BeforeEach
    void openStore() throws IOException {
        log.addHandler(collect);
        data = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        store = JsonlTimelineStore.in(data);
        directory = data.data().resolve("timelines");
    }

    @AfterEach
    void stopCollecting() {
        log.removeHandler(collect);
    }

    @Test
    @Tag("SES-16")
    void everyKindOfEntryComesBackInTheOrderItWasAppended() throws IOException {
        List<TimelineEntry> entries = List.of(
                new Note(NoteKind.CONTEXT_LOST, AT),
                new User("approve: hello", AT),
                new User("look", AT, List.of(PICTURE), false),
                new User("", AT, List.of(PICTURE, new Picture("0".repeat(32), "image/webp", 1, 3840)), true),
                new Tool("m1", "t1", "execute", "echo hello", "completed"),
                new Approval("m1", "r1", "t1", "execute", "Run echo hello?", "echo hello",
                        List.of(new Option("allow", "Allow", "allow_once"), new Option("no", "Decline", "reject_once")),
                        "allow"),
                new Approval("m1", "r2", null, "other", "Go on?", "", List.of(new Option("ok", "OK", "allow_once")),
                        null),
                new Agent("m1", "You said: hello", End.END, AT),
                new Agent("m2", "half", null, AT),
                new Note(NoteKind.INTERRUPTED, AT),
                new Note(NoteKind.NO_CLIENT, AT),
                new Note(NoteKind.DEVICE_REVOKED, AT),
                new Mode("sandbox", ChangedBy.OWNER, "Phone", AT),
                new Mode("sandbox", ChangedBy.AGENT, "Phone", AT),
                new Mode("ask", ChangedBy.RESET, null, AT));
        for (TimelineEntry entry : entries) {
            store.append(CHAT, entry);
        }

        TimelinePage page = JsonlTimelineStore.in(data).page(CHAT, null, PAGE);

        assertThat(page.entries()).isEqualTo(entries);
        assertThat(page.before()).isNull();
    }

    @Test
    @Tag("SES-16")
    @Tag("PIC-16")
    void aLineNamesPicturesOnlyWhenThereAreSome() throws IOException {
        store.append(CHAT, new User("", AT, List.of(PICTURE), true));

        assertThat(Files.readString(directory.resolve(CHAT + ".jsonl"))).isEqualTo(
                "{\"entry\":\"user\",\"text\":\"\",\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[{\"id\":\""
                        + PICTURE.id() + "\",\"type\":\"image/png\",\"width\":3840,\"height\":2160}],"
                        + "\"unseen\":true}\n");
    }

    @Test
    @Tag("SES-16")
    void aLineOfTheFileIsOneEntryWithItsKind() throws IOException {
        store.append(CHAT, new User("hello", AT));
        store.append(CHAT, new Agent("m1", "You said: hello", End.STOPPED, AT));

        assertThat(Files.readString(directory.resolve(CHAT + ".jsonl"))).isEqualTo(
                "{\"entry\":\"user\",\"text\":\"hello\",\"at\":\"2026-12-12T10:00:00Z\"}\n"
                        + "{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"You said: hello\",\"end\":\"stopped\","
                        + "\"at\":\"2026-12-12T10:00:00Z\"}\n");
    }

    @Test
    @Tag("SES-16")
    void aChangeOfTheModeNamesItsDeviceAndAResetHasNone() throws IOException {
        store.append(CHAT, new Mode("sandbox", ChangedBy.OWNER, "Phone", AT));
        store.append(CHAT, new Mode("ask", ChangedBy.RESET, null, AT));

        assertThat(Files.readString(directory.resolve(CHAT + ".jsonl"))).isEqualTo(
                "{\"entry\":\"mode\",\"mode_id\":\"sandbox\",\"by\":\"owner\",\"device\":\"Phone\","
                        + "\"at\":\"2026-12-12T10:00:00Z\"}\n"
                        + "{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"reset\","
                        + "\"at\":\"2026-12-12T10:00:00Z\"}\n");
        assertThatThrownBy(() -> new Mode("ask", ChangedBy.RESET, "Phone", AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Mode("ask", ChangedBy.AGENT, null, AT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SES-17")
    void aChatWithoutATimelineHasOneEmptyPage() throws IOException {
        TimelinePage page = store.page(CHAT, null, PAGE);

        assertThat(page.entries()).isEmpty();
        assertThat(page.before()).isNull();
        assertThat(directory.resolve(CHAT + ".jsonl")).doesNotExist();
    }

    @Test
    @Tag("SES-17")
    void pagesGoFromTheEndAndEachFitsItsSize() throws IOException {
        for (int i = 1; i <= 10; i++) {
            store.append(CHAT, new User("text " + i, AT));
        }
        int one = JSON.writeValueAsBytes(new User("text 1", AT)).length;
        // Room for four entries, "text 10" one byte longer, their commas and the brackets, and not for a fifth.
        int size = 2 + 4 * one + 1 + 3;

        TimelinePage last = store.page(CHAT, null, size);
        TimelinePage middle = store.page(CHAT, last.before(), size);
        TimelinePage first = store.page(CHAT, middle.before(), size);

        assertThat(texts(last)).containsExactly("text 7", "text 8", "text 9", "text 10");
        assertThat(texts(middle)).containsExactly("text 3", "text 4", "text 5", "text 6");
        assertThat(texts(first)).containsExactly("text 1", "text 2");
        assertThat(first.before()).isNull();
        for (TimelinePage page : List.of(last, middle, first)) {
            assertThat(JSON.writeValueAsBytes(page.entries()).length).isLessThanOrEqualTo(size);
        }
    }

    @Test
    @Tag("SES-17")
    void aCursorStillNamesItsPageAfterNewEntries() throws IOException {
        for (int i = 1; i <= 6; i++) {
            store.append(CHAT, new User("text " + i, AT));
        }
        int size = 2 + 3 * JSON.writeValueAsBytes(new User("text 1", AT)).length + 2;
        String before = store.page(CHAT, null, size).before();

        store.append(CHAT, new User("text 7", AT));

        assertThat(texts(store.page(CHAT, before, size))).containsExactly("text 1", "text 2", "text 3");
    }

    @Test
    @Tag("SES-17")
    @Tag("MSG-1")
    void anAnswerTooLongForAPageIsSentInPartsThatJoinBackIntoIt() throws IOException {
        // Characters that the JSON string escapes or writes in several bytes, on purpose: the parts are cut by bytes.
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            text.append("line ").append(i).append(": \"quoted\" \\ \t\n\u0001 é 中 😀 ");
        }
        store.append(CHAT, new User("tell me", AT));
        store.append(CHAT, new Agent("m1", text.toString(), End.END, AT));
        store.append(CHAT, new User("thanks", AT));
        int size = 1024;

        List<TimelineEntry> all = new ArrayList<>();
        TimelinePage page = store.page(CHAT, null, size);
        while (true) {
            assertThat(JSON.writeValueAsBytes(page.entries()).length).isLessThanOrEqualTo(size);
            all.addAll(0, page.entries());
            if (page.before() == null) {
                break;
            }
            page = store.page(CHAT, page.before(), size);
        }

        assertThat(all.getFirst()).isEqualTo(new User("tell me", AT));
        assertThat(all.getLast()).isEqualTo(new User("thanks", AT));
        List<Agent> parts = all.subList(1, all.size() - 1).stream().map(Agent.class::cast).toList();
        assertThat(parts).hasSizeGreaterThan(10).allSatisfy(part -> {
            assertThat(part.messageId()).isEqualTo("m1");
            assertThat(part.end()).isEqualTo(End.END);
        });
        assertThat(parts.stream().map(Agent::text).collect(Collectors.joining())).isEqualTo(text.toString());
    }

    @Test
    void partsAreCutBetweenCodePoints() {
        assertThat(JsonText.parts("a😀b", 4)).containsExactly("a", "😀", "b");
        assertThat(JsonText.parts("", 4)).containsExactly("");
        assertThat(JsonText.parts("abcdef", 3)).containsExactly("abc", "def");
    }

    @Test
    @Tag("MSG-1")
    void theBytesOfACodePointAreThoseTheMapperWrites() {
        for (int codePoint : new int[] {0x00, 0x08, 0x09, 0x0a, 0x0c, 0x0d, 0x1f, 0x20, '"', '\\', 0x7f, 0x80, 0x7ff,
                0x800, 0xfffd, 0x10000, 0x1f600}) {
            int written = JSON.writeValueAsBytes(new String(Character.toChars(codePoint))).length - 2;

            assertThat(JsonText.jsonBytes(codePoint)).as("U+%04X", codePoint).isEqualTo(written);
        }
    }

    @Test
    @Tag("SES-17")
    @Tag("MSG-1")
    void aPageTakesEveryByteItMayAndNotOneMore() throws IOException {
        for (int i = 1; i <= 3; i++) {
            store.append(CHAT, new User("text " + i, AT));
        }
        int one = JSON.writeValueAsBytes(new User("text 1", AT)).length;

        assertThat(texts(store.page(CHAT, null, 2 + 3 * one + 2))).containsExactly("text 1", "text 2", "text 3");
        assertThat(texts(store.page(CHAT, null, 2 + 3 * one + 1))).containsExactly("text 2", "text 3");
        assertThat(texts(store.page(CHAT, null, 2 + one))).containsExactly("text 3");
        assertThat(store.page(CHAT, null, 1 + one).entries()).isEmpty();
        assertThat(store.page(OTHER, null, 3).entries()).isEmpty();
    }

    @Test
    @Tag("SES-17")
    void anAnswerIsCutOnlyWhenItDoesNotFitAndOnlyWhenAPartCanHoldText() throws IOException {
        // An answer is measured as if it had the longest end and time there are.
        Instant longest = Instant.ofEpochSecond(0, 1);
        Agent answer = new Agent("m1", "ab", End.INTERRUPTED, longest);
        store.append(CHAT, answer);
        int whole = JSON.writeValueAsBytes(answer).length;
        int empty = JSON.writeValueAsBytes(new Agent("m1", "", End.INTERRUPTED, longest)).length;

        assertThat(store.page(CHAT, null, whole + 2).entries()).containsExactly(answer);
        TimelinePage cut = store.page(CHAT, null, empty + 3);
        assertThat(cut.entries()).containsExactly(new Agent("m1", "b", End.INTERRUPTED, longest));
        assertThat(store.page(CHAT, cut.before(), empty + 3).entries())
                .containsExactly(new Agent("m1", "a", End.INTERRUPTED, longest));
        assertThat(store.page(CHAT, null, empty + 2).entries()).isEmpty();
    }

    @Test
    @Tag("SES-10")
    @Tag("SES-25")
    void aDraftCountsAgainstTheLimitsUntilItIsDeleted() throws IOException {
        Agent start = new Agent("m1", "", null, AT);
        int bytes = JSON.writeValueAsBytes(start).length + 1;
        int user = JSON.writeValueAsBytes(new User("hi", AT)).length + 1;
        // Room for a text, an answer and five bytes more: a text of two letters with its quotes and the line break.
        long one = user + bytes + 5;
        JsonlTimelineStore small = JsonlTimelineStore.open(directory, one, one + 4);
        small.append(CHAT, new User("hi", AT));
        TimelineStore.Draft draft = small.draft(CHAT);
        draft.keep(start);
        assertThatThrownBy(() -> draft.keep("abc")).isInstanceOf(TimelineFullException.class);
        draft.keep("ab");
        assertThatThrownBy(() -> draft.keep("")).isInstanceOf(TimelineFullException.class);

        // All timelines and drafts together have four bytes left for the draft of another chat.
        TimelineStore.Draft other = small.draft(OTHER);
        assertThatThrownBy(() -> other.keep("ab")).isInstanceOf(TimelineFullException.class);
        other.keep("a");

        assertThat(small.leftDrafts()).containsExactlyInAnyOrder(CHAT, OTHER);
        assertThat(small.readDraft(CHAT)).containsExactly(start, new Agent("m1", "ab", null, AT));
        // The answer itself is not held up by its own draft.
        small.append(CHAT, new Agent("m1", "ab", null, AT));
        draft.delete();
        other.delete();
        assertThat(small.leftDrafts()).isEmpty();
        small.draft(OTHER).keep("a");
    }

    @Test
    @Tag("SES-10")
    @Tag("SES-18")
    @Tag("SES-26")
    void thePartsOfADraftThatCannotBeReadAreCountedInAWarning() throws IOException {
        Path draft = directory.resolve(CHAT + ".draft");
        Files.writeString(draft, "\"text before any answer\"\nsecret\n"
                + JSON.writeValueAsString(new Agent("m1", "", null, AT)) + "\n\"whole\"\n\"secret cut");

        assertThat(store.readDraft(CHAT)).containsExactly(new Agent("m1", "", null, AT),
                new Agent("m1", "whole", null, AT));

        assertThat(records).singleElement().satisfies(record -> assertThat(record.getMessage()).isEqualTo(
                "The answer that was under way in chat " + CHAT
                        + " has 3 parts that cannot be read; they are left out"));
        records.clear();
        Files.writeString(draft, "");
        assertThat(store.readDraft(CHAT)).isEmpty();
        assertThat(records).isEmpty();
    }

    @Test
    @Tag("SES-10")
    void aNewDraftTakesThePlaceOfALeftOneAndOtherFilesAreNone() throws IOException {
        store.draft(CHAT).keep(new Agent("m1", "", null, AT));
        store.draft(CHAT).keep(new Agent("m2", "", null, AT));
        Files.writeString(directory.resolve("notes.draft"), "x");
        Files.createSymbolicLink(directory.resolve(OTHER + ".draft"), directory.resolve("notes.draft"));

        assertThat(store.leftDrafts()).containsExactly(CHAT);
        assertThat(store.readDraft(CHAT)).containsExactly(new Agent("m2", "", null, AT));
        store.deleteDraft(CHAT);
        store.deleteDraft(CHAT);
        assertThat(store.leftDrafts()).isEmpty();
        assertThatThrownBy(() -> store.draft("../x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SES-18")
    @Tag("SES-26")
    void aLineThatCannotBeReadIsLeftOutWithAWarningThatDoesNotQuoteIt() throws IOException {
        store.append(CHAT, new User("first", AT));
        Files.writeString(directory.resolve(CHAT + ".jsonl"),
                "{\"entry\":\"user\",\"text\":\"secret\"}\nnot json secret\nnull\n{\"entry\":\"song\"}\n",
                StandardOpenOption.APPEND);
        store.append(CHAT, new User("last", AT));

        TimelinePage page = store.page(CHAT, null, PAGE);

        assertThat(texts(page)).containsExactly("first", "last");
        assertThat(records).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getMessage()).isEqualTo("The timeline of chat " + CHAT
                    + " has 4 entries that cannot be read; they are left out");
        });
    }

    @Test
    @Tag("SES-18")
    void aLineCutShortByACrashDoesNotSpoilTheNextEntry() throws IOException {
        store.append(CHAT, new User("first", AT));
        Files.writeString(directory.resolve(CHAT + ".jsonl"), "{\"entry\":\"user\",\"te", StandardOpenOption.APPEND);

        store.append(CHAT, new User("after the crash", AT));

        assertThat(texts(JsonlTimelineStore.in(data).page(CHAT, null, PAGE)))
                .containsExactly("first", "after the crash");
    }

    @Test
    @Tag("SES-18")
    void aTimelineThatCannotBeReadIsAnEmptyPageAndAWarning() throws IOException {
        store.append(CHAT, new User("first", AT));
        Path file = directory.resolve(CHAT + ".jsonl");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            assumeFalse(Files.isReadable(file), "the test runs as root");

            TimelinePage page = store.page(CHAT, null, PAGE);

            assertThat(page.entries()).isEmpty();
            assertThat(page.before()).isNull();
            assertThat(records).singleElement().satisfies(record -> assertThat(record.getMessage())
                    .startsWith("The timeline of chat " + CHAT + " cannot be read: "));
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    void anEntryTooLongForAnyPageIsLeftOutWithAWarning() throws IOException {
        store.append(CHAT, new User("x".repeat(2000), AT));
        store.append(CHAT, new Agent("m1", "", End.END, AT));
        store.append(CHAT, new User("short", AT));

        TimelinePage page = store.page(CHAT, null, 80);

        assertThat(texts(page)).containsExactly("short");
        assertThat(records).singleElement().satisfies(record -> assertThat(record.getMessage())
                .isEqualTo("The timeline of chat " + CHAT + " has 2 entries too long for a page; they are left out"));
    }

    @Test
    @Tag("FILE-4")
    void aTimelineIsPrivateInAPrivateDirectory() throws IOException {
        store.append(CHAT, new User("hello", AT));

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(directory.resolve(CHAT + ".jsonl"))))
                .isEqualTo("rw-------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(directory))).isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(data.data()))).isEqualTo("rwx------");
    }

    @Test
    @Tag("SES-24")
    void anIdThatIsNotAChatIdNamesNoFile() {
        for (String id : List.of("../devices", "3F2B9C1E-0000-4000-8000-000000000001", "", "x")) {
            assertThatThrownBy(() -> store.append(id, new User("hello", AT)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> store.page(id, null, PAGE)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> store.page(null, null, PAGE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SES-17")
    void aCursorThatIsNotOneOfThisTimelineIsRefused() throws IOException {
        store.append(CHAT, new User("hello", AT));

        for (String cursor : List.of("", "1", "a:b", "2:0", "-1:0", "1:0:0")) {
            assertThatThrownBy(() -> store.page(CHAT, cursor, PAGE)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(store.page(CHAT, "1:0", PAGE).entries()).hasSize(1);
        assertThatThrownBy(() -> store.page(CHAT, null, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SES-25")
    void anEntryPastTheLimitOfItsTimelineIsRefusedAndNotWritten() throws IOException {
        int line = JSON.writeValueAsBytes(new User("hello", AT)).length + 1;
        JsonlTimelineStore limited = JsonlTimelineStore.open(directory, 2L * line, 100L * line);
        limited.append(CHAT, new User("hello", AT));
        limited.append(CHAT, new User("hello", AT));
        String before = Files.readString(directory.resolve(CHAT + ".jsonl"));

        assertThatThrownBy(() -> limited.append(CHAT, new User("hello", AT)))
                .isInstanceOf(TimelineFullException.class)
                .hasMessage("The timeline of chat " + CHAT + " is full");

        assertThat(directory.resolve(CHAT + ".jsonl")).hasContent(before);
        limited.append(OTHER, new User("hello", AT));
    }

    @Test
    @Tag("SES-25")
    void anEntryPastTheLimitOfAllTimelinesIsRefusedCountingThoseOnDisk() throws IOException {
        int line = JSON.writeValueAsBytes(new User("hello", AT)).length + 1;
        store.append(CHAT, new User("hello", AT));
        store.append(OTHER, new User("hello", AT));

        JsonlTimelineStore reopened = JsonlTimelineStore.open(directory, 100L * line, 3L * line);
        reopened.append(OTHER, new User("hello", AT));

        assertThatThrownBy(() -> reopened.append(CHAT, new User("hello", AT)))
                .isInstanceOf(TimelineFullException.class)
                .hasMessage("The timelines of all chats are full");
        assertThat(Files.readAllLines(directory.resolve(CHAT + ".jsonl"), StandardCharsets.UTF_8)).hasSize(1);
    }

    @Test
    @Tag("SES-25")
    void aDeletedTimelineLeavesNoFileAndFreesItsPlace() throws IOException {
        store.append(CHAT, new User("hello", AT));
        long line = Files.size(directory.resolve(CHAT + ".jsonl"));
        JsonlTimelineStore full = JsonlTimelineStore.open(directory, 100L * line, 2L * line);
        full.append(OTHER, new User("hello", AT));
        full.draft(CHAT);
        assertThatThrownBy(() -> full.append(OTHER, new User("hello", AT))).isInstanceOf(TimelineFullException.class);

        full.delete(CHAT);

        try (var files = Files.list(directory)) {
            assertThat(files).containsExactly(directory.resolve(OTHER + ".jsonl"));
        }
        assertThat(full.page(CHAT, null, PAGE).entries()).isEmpty();
        full.append(OTHER, new User("hello", AT));
        assertThat(full.page(OTHER, null, PAGE).entries()).hasSize(2);
        // Deleting it again is no failure and frees nothing more.
        full.delete(CHAT);
        assertThatThrownBy(() -> full.append(OTHER, new User("hello", AT))).isInstanceOf(TimelineFullException.class);
    }

    @Test
    @Tag("SES-25")
    void filesThatAreNotTimelinesAreNotCounted() throws IOException {
        int line = JSON.writeValueAsBytes(new User("hello", AT)).length + 1;
        Files.writeString(directory.resolve("notes.txt"), "x".repeat(10 * line));
        Files.createDirectory(directory.resolve(UUID.randomUUID() + ".jsonl"));

        JsonlTimelineStore reopened = JsonlTimelineStore.open(directory, 100L * line, line);

        reopened.append(CHAT, new User("hello", AT));
    }

    @Test
    void theLimitsAreThoseOfTheSpecification() {
        assertThat(JsonlTimelineStore.TIMELINE_LIMIT).isEqualTo(16L * 1024 * 1024);
        assertThat(JsonlTimelineStore.ALL_LIMIT).isEqualTo(1024L * 1024 * 1024);
    }

    private static List<String> texts(TimelinePage page) {
        return page.entries().stream().map(entry -> ((User) entry).text()).toList();
    }
}
