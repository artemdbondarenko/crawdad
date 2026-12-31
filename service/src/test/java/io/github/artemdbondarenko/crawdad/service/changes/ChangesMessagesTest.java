package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangedLine;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFilePage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesPage;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Change;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Content;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Executable;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.Recent;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.What;
import io.github.artemdbondarenko.crawdad.service.changes.Revisions.Revision;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Results as messages: the names of paths, and pages that fit a frame. */
class ChangesMessagesTest {

    private static final Instant AT = Instant.parse("2026-12-31T10:15:30Z");

    private static ChangedFile file(String path, Change change, String oldPath) {
        return new ChangedFile(RawText.of(path.getBytes(StandardCharsets.ISO_8859_1)),
                oldPath == null ? null : RawText.of(oldPath.getBytes(StandardCharsets.ISO_8859_1)), change, false,
                Content.TEXT, 3, Executable.SAME, false, null, null);
    }

    private static Revision revision(List<ChangedFile> files, List<String> nested, List<Recent> recent) {
        return new Revision("r1", new CountResult(ChangesState.READY, files, files.size(), 1, 2, 3, 4, nested,
                nested.size(), recent));
    }

    private static List<ChangesPage> pages(Revision revision) {
        List<ChangesPage> pages = new ArrayList<>();
        String cursor = null;
        do {
            pages.add((ChangesPage) ChangesMessages.page(revision, cursor).orElseThrow());
            cursor = pages.getLast().nextCursor();
        } while (cursor != null);
        return pages;
    }

    @Test
    @Tag("CHG-11")
    void theNumbersAreThoseOfTheCount() {
        Revision revision = revision(List.of(file("a", Change.NEW, null)), List.of("n", "m"),
                List.of(new Recent(What.GLOBAL, null, AT)));
        assertThat(ChangesMessages.changed(revision)).isEqualTo(new ChangesChanged("r1", "ready", 1, 1, 2, 3, 4, 2, 1));
    }

    @Test
    @Tag("CHG-12")
    void aPathThatIsNotUtf8IsEscapedWithTheOtherPathOfItsEntry() {
        // The bytes C3 A9 are an e with an accent, FF is no part of any letter.
        List<ChangesEntry> entries = pages(revision(List.of(
                file("a\\b", Change.CHANGED, null),
                file("\u00c3\u00a9", Change.DELETED, null),
                file("\u00ffx\\y\u00c3", Change.NEW, null),
                file("new", Change.RENAMED, "old\\\u00fe")), List.of("\u00ff"),
                List.of(new Recent(What.GITIGNORE, "../\u00ff", AT), new Recent(What.REPOSITORY, null, AT))))
                .getFirst().entries();
        assertThat(entries).containsExactly(
                new ChangesEntry.File("a\\b", null, "0", "changed", null, null, "text", 3L, null, null),
                new ChangesEntry.File("\u00e9", null, "1", "deleted", null, null, "text", null, null, null),
                new ChangesEntry.File("\\xffx\\\\y\\xc3", true, "2", "new", null, null, "text", 3L, null, null),
                new ChangesEntry.File("new", true, "3", "renamed", null, "old\\\\\\xfe", "text", 3L, null, null),
                new ChangesEntry.Nested("\\xff", true),
                new ChangesEntry.Recent("../\\xff", true, "gitignore", AT.toString()),
                new ChangesEntry.Recent(null, null, "repository", AT.toString()));
    }

    @Test
    @Tag("CHG-12")
    void everyPageFitsAFrameAndTogetherTheyAreTheWholeList() {
        // The longest paths there may be, and the longest to write: a control character takes six.
        String longest = "\u0001".repeat(4096);
        List<ChangedFile> files = IntStream.range(0, 2000).mapToObj(i -> i % 100 == 0
                ? file(longest, Change.RENAMED, longest) : file("folder/file" + i, Change.NEW, null)).toList();
        List<Recent> recent = IntStream.range(0, 2500).mapToObj(i -> new Recent(What.GITIGNORE, "r" + i, AT)).toList();
        Revision revision = revision(files, List.of("n"), recent);
        List<ChangesPage> pages = pages(revision);
        assertThat(pages).allSatisfy(page -> assertThat(ProtocolCodec.write(page).getBytes(StandardCharsets.UTF_8))
                .hasSizeLessThanOrEqualTo(64 * 1024));
        List<ChangesEntry> all = pages.stream().flatMap(page -> page.entries().stream()).toList();
        // The files, the nested repository and the newest of the recent changes; the number says there are more.
        assertThat(all).hasSize(2000 + 1 + 2000);
        assertThat(all.subList(0, 2000)).extracting(entry -> ((ChangesEntry.File) entry).fileId())
                .isEqualTo(IntStream.range(0, 2000).mapToObj(String::valueOf).toList());
        assertThat(all.getLast()).isEqualTo(new ChangesEntry.Recent("r1999", null, "gitignore", AT.toString()));
        assertThat(ChangesMessages.changed(revision).recent()).isEqualTo(2500);
        assertThat(ChangesMessages.page(revision, "4001")).isEmpty();
        assertThat(ChangesMessages.page(revision, "-1")).isEmpty();
        assertThat(ChangesMessages.page(revision, "99999999999")).isEmpty();
        assertThat(ChangesMessages.page(revision(List.of(), List.of(), List.of()), null)).isPresent();
    }

    @Test
    @Tag("CHG-12")
    void theLinesAreGivenPageByPage() {
        List<List<FileLine>> pages = List.of(List.of(new FileLine(FileLine.Change.REMOVED, "a", true)),
                List.of(new FileLine(FileLine.Change.SAME, "b", false)));
        assertThat(ChangesMessages.lines("r1", "0", pages, null)).contains(
                new ChangesFilePage("r1", "0", List.of(new ChangedLine("removed", "a", true)), "1"));
        assertThat(ChangesMessages.lines("r1", "0", pages, "1")).contains(
                new ChangesFilePage("r1", "0", List.of(new ChangedLine("same", "b", null)), null));
        assertThat(ChangesMessages.lines("r1", "0", pages, "2")).isEmpty();
        assertThat(ChangesMessages.lines("r1", "0", pages, "x")).isEmpty();
    }
}
