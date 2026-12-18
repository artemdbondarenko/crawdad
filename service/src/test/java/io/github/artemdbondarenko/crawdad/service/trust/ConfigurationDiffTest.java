package io.github.artemdbondarenko.crawdad.service.trust;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TrustItem;
import io.github.artemdbondarenko.crawdad.service.trust.ConfigurationDiff.Change;
import io.github.artemdbondarenko.crawdad.service.trust.ConfigurationDiff.What;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConfigurationDiffTest {

    @Test
    @Tag("TRUST-7")
    void tellsWhatIsNewChangedAndRemovedAndCountsTheRest() {
        ConfigurationDiff diff = diff(
                List.of(item(Kind.HOOK, "a", "lint", "1"), item(Kind.HOOK, "a", "test", "1"),
                        item(Kind.RULE, "r", null, "1"), item(Kind.SKILL, "s", null, "1")),
                List.of(item(Kind.HOOK, "a", "lint", "1"), item(Kind.HOOK, "a", "test", "2"),
                        item(Kind.SKILL, "s", null, "1"), item(Kind.SETTINGS, "x", null, "1")));

        assertThat(diff.changes()).containsExactly(
                new Change(item(Kind.HOOK, "a", "test", "2"), What.CHANGED, null),
                new Change(item(Kind.RULE, "r", null, "1"), What.REMOVED, null),
                new Change(item(Kind.SETTINGS, "x", null, "1"), What.NEW, null));
        assertThat(diff.unchanged()).isEqualTo(2);
        assertThat(diff.isEmpty()).isFalse();
    }

    @Test
    @Tag("TRUST-7")
    void theOrderIsByKindThenPathThenNameWithTheWholeFileFirst() {
        List<ConfigurationItem> ordered = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            ordered.add(item(kind, "a", null, "1"));
            ordered.add(item(kind, "a", "x", "1"));
            ordered.add(item(kind, "a", "y", "1"));
            ordered.add(item(kind, "b", "x", "1"));
        }
        List<ConfigurationItem> shuffled = new ArrayList<>(ordered);
        Collections.reverse(shuffled);

        assertThat(diff(List.of(), shuffled).changes()).extracting(Change::item).containsExactlyElementsOf(ordered);
        assertThat(diff(shuffled, List.of()).changes()).extracting(Change::item).containsExactlyElementsOf(ordered);
    }

    @Test
    @Tag("TRUST-7")
    void itemsWithTheSameNameAreToldApartByWhatTheyHold() {
        ConfigurationItem one = item(Kind.HOOK, "a", "lint", "1");
        ConfigurationItem two = item(Kind.HOOK, "a", "lint", "2");
        ConfigurationItem three = item(Kind.HOOK, "a", "lint", "3");

        assertThat(diff(List.of(one, two), List.of(two, one)).isEmpty()).isTrue();
        assertThat(diff(List.of(one), List.of(one, one)).changes())
                .containsExactly(new Change(one, What.NEW, null));
        assertThat(diff(List.of(one, two), List.of(two, three)).changes())
                .containsExactly(new Change(three, What.CHANGED, null));
        assertThat(diff(List.of(one, two), List.of(two)).changes())
                .containsExactly(new Change(one, What.REMOVED, null));
    }

    @ParameterizedTest
    @CsvSource(value = {
        "''|a~b~|+a~+b",
        "a~b~c~|a~x~c~|-b~+x",
        "a~b~c~|a~c~|-b",
        "a~c~|a~b~c~|+b",
        "a~b~c~d~e~|x~b~c~y~e~|-a~+x~-d~+y",
        "a~b~a~|a~|-b~-a",
        "a~|a~a~|+a",
        "a~~b|a~b|-",
        "a~b~c~|b~c~a~|-a~+a",
        "a~x~|b~a~y~|+b~-x~+y",
        "a|a~|''",
        "a~|''|-a"}, delimiter = '|')
    @Tag("TRUST-7")
    void instructionsCarryTheLinesThatChanged(String before, String after, String lines) {
        ConfigurationDiff diff = diff(List.of(instructions(before.replace('~', '\n'))),
                List.of(instructions(after.replace('~', '\n'))));

        assertThat(diff.changes()).singleElement().extracting(Change::lines).isEqualTo(lines.replace('~', '\n'));
    }

    @Test
    @Tag("TRUST-7")
    void onlyNewOrChangedInstructionsWithATextCarryLines() {
        ConfigurationItem behindLink = item(Kind.INSTRUCTIONS, "FAKE.md", null, "1");

        assertThat(diff(List.of(), List.of(instructions("a"))).changes().getFirst().lines()).isEqualTo("+a");
        assertThat(diff(List.of(instructions("a")), List.of()).changes().getFirst().lines()).isNull();
        assertThat(diff(List.of(instructions("a")), List.of(behindLink)).changes().getFirst().lines()).isNull();
        assertThat(diff(List.of(behindLink), List.of(instructions("a"))).changes().getFirst().lines()).isEqualTo("+a");
    }

    @Test
    @Tag("TRUST-7")
    void aTextWithVeryManyChangedLinesIsStillCompared() {
        String before = numbered("a", 1001);
        String after = numbered("b", 1001);

        String lines = diff(List.of(instructions("same\n" + before)), List.of(instructions("same\n" + after)))
                .changes().getFirst().lines();

        assertThat(lines.lines()).hasSize(2002).doesNotContain("-same").startsWith("-a0").endsWith("+b1000");
    }

    @Test
    @Tag("TRUST-7")
    void changesLongerThanTheLimitAreCutAndSaySo() {
        // One byte for the plus sign in front.
        String fits = "x".repeat(32 * 1024 - 1);

        assertThat(diff(List.of(), List.of(instructions(fits))).changes().getFirst().lines()).isEqualTo("+" + fits);
        assertThat(diff(List.of(), List.of(instructions(fits + "y"))).changes().getFirst().lines())
                .isEqualTo("+" + fits + "\n[The rest of the changes was cut.]");
        // The cut falls after the end of a line, which takes two bytes in a message.
        String line = "x".repeat(32 * 1024 - 3);
        assertThat(diff(List.of(), List.of(instructions(line + "\nmore"))).changes().getFirst().lines())
                .isEqualTo("+" + line + "\n[The rest of the changes was cut.]");
    }

    @Test
    @Tag("TRUST-6")
    void aShortQuestionIsOnePage() throws Exception {
        ConfigurationItem linked =
                new ConfigurationItem("h", Kind.MCP_SERVER, "db", print("1"), Link.OUTSIDE, false, null);
        TrustQuestion question = question(diff(List.of(), List.of(linked, instructions("Be brief."))));

        assertThat(question.page(null)).isEqualTo(new FolderTrustPage("fake", "/src/a", "f1", 0, List.of(
                new TrustItem("h", "mcp_server", "db", "new", "outside", false, null),
                new TrustItem("FAKE.md", "instructions", null, "new", null, true, "+Be brief.")), null));
        assertThat(question(diff(List.of(linked), List.of(linked))).page(null))
                .isEqualTo(new FolderTrustPage("fake", "/src/a", "f1", 1, List.of(), null));
    }

    @Test
    @Tag("TRUST-6")
    @Tag("MSG-1")
    void theItemsOfAllPagesAreTheWholeListAndEveryPageFitsAMessage() throws Exception {
        List<ConfigurationItem> items = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            items.add(item(Kind.HOOK, "p%04d".formatted(i), "n".repeat(i % 211 + 1), "1"));
        }
        // Text that grows most in a message: every character is escaped.
        items.add(new ConfigurationItem("q", Kind.INSTRUCTIONS, null, print("2"), null, true, "\u0001".repeat(40_000)));
        items.add(new ConfigurationItem("r", Kind.INSTRUCTIONS, null, print("3"), null, true, "\"".repeat(40_000)));
        TrustQuestion question = question(diff(List.of(), items));

        List<TrustItem> shown = new ArrayList<>();
        Set<String> cursors = new HashSet<>();
        String cursor = null;
        do {
            FolderTrustPage page = question.page(cursor);
            assertThat(size(page)).isLessThanOrEqualTo(64 * 1024);
            assertThat(page.items()).isNotEmpty();
            shown.addAll(page.items());
            cursor = page.nextCursor();
            assertThat(cursor == null || cursors.add(cursor)).isTrue();
        } while (cursor != null);

        assertThat(shown).extracting(TrustItem::path).containsExactlyElementsOf(
                items.stream().map(ConfigurationItem::path).toList());
        assertThat(cursors).hasSizeBetween(3, 5);
    }

    @Test
    @Tag("TRUST-6")
    void aCursorOfNoPageIsRefused() throws Exception {
        TrustQuestion question = question(diff(List.of(), List.of(instructions("a"))));

        for (String cursor : Arrays.asList("", "0", "1", "-1", "x")) {
            assertThatThrownBy(() -> question.page(cursor)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @Tag("TRUST-6")
    void anItemThatDoesNotFitAPageAloneCannotBeAskedAbout() throws Exception {
        int empty = size(new FolderTrustPage("fake", "/src/a", "f1", 0, List.of(), "2147483647"));
        int item = size(new FolderTrustPage("fake", "/src/a", "f1", 0,
                List.of(new TrustItem("h", "hook", "n", "new", null, true, null)), "2147483647")) - empty;
        int longest = 64 * 1024 - empty - item + 1;

        question(diff(List.of(), List.of(item(Kind.HOOK, "h", "n".repeat(longest), "1"))));
        assertThatThrownBy(() -> question(diff(List.of(),
                List.of(item(Kind.HOOK, "h", "n".repeat(longest + 1), "1")))))
                .isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("An item of the kind hook in the configuration has a path or a name too long to show");
    }

    @Test
    @Tag("TRUST-8")
    void theFingerprintCoversEverythingTheOwnerSeesAndNotTheOrder() {
        ConfigurationItem item = new ConfigurationItem("a", Kind.HOOK, "n", print("1"), Link.INSIDE, true, null);
        List<ConfigurationItem> others = List.of(
                new ConfigurationItem("b", Kind.HOOK, "n", print("1"), Link.INSIDE, true, null),
                new ConfigurationItem("a", Kind.RULE, "n", print("1"), Link.INSIDE, true, null),
                new ConfigurationItem("a", Kind.HOOK, null, print("1"), Link.INSIDE, true, null),
                new ConfigurationItem("a", Kind.HOOK, "n", print("2"), Link.INSIDE, true, null),
                new ConfigurationItem("a", Kind.HOOK, "n", print("1"), Link.OUTSIDE, true, null),
                new ConfigurationItem("a", Kind.HOOK, "n", print("1"), null, true, null),
                new ConfigurationItem("a", Kind.HOOK, "n", print("1"), Link.INSIDE, false, null));
        Set<String> prints = new HashSet<>();
        prints.add(fingerprint());
        prints.add(fingerprint(item));
        prints.add(fingerprint(item, item));
        others.forEach(other -> prints.add(fingerprint(other)));

        assertThat(prints).hasSize(10).allMatch(print -> print.matches("[0-9a-f]{64}"));
        assertThat(fingerprint(item(Kind.HOOK, "ab", "c", "1"))).isNotEqualTo(fingerprint(item(Kind.HOOK, "a", "bc", "1")));
        assertThat(fingerprint(item, others.getFirst())).isEqualTo(fingerprint(others.getFirst(), item));
    }

    private static ConfigurationDiff diff(List<ConfigurationItem> before, List<ConfigurationItem> after) {
        return ConfigurationDiff.between(new Configuration(before), new Configuration(after));
    }

    private static TrustQuestion question(ConfigurationDiff diff) throws RepositoryConfigurationException {
        return new TrustQuestion("fake", "/src/a", "f1", diff);
    }

    private static int size(FolderTrustPage page) {
        return ProtocolCodec.write(page).getBytes(StandardCharsets.UTF_8).length;
    }

    private static String fingerprint(ConfigurationItem... items) {
        return new Configuration(List.of(items)).fingerprint();
    }

    private static ConfigurationItem instructions(String text) {
        return new ConfigurationItem("FAKE.md", Kind.INSTRUCTIONS, null, print(text), null, true, text);
    }

    private static ConfigurationItem item(Kind kind, String path, String name, String content) {
        return new ConfigurationItem(path, kind, name, print(content), null, true, null);
    }

    private static String print(String content) {
        return ConfigurationItem.fingerprintOf(content.getBytes(StandardCharsets.UTF_8));
    }

    private static String numbered(String prefix, int count) {
        return IntStream.range(0, count).mapToObj(i -> prefix + i).collect(Collectors.joining("\n"));
    }
}
