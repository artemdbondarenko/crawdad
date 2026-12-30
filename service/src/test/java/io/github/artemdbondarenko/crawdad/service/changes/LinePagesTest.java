package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.changes.FileLine.Change;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("CHG-12")
class LinePagesTest {

    private static final int FRAME = 64 * 1024;

    private static int bytes(List<FileLine> page) {
        return JsonMapper.shared().writeValueAsBytes(page).length;
    }

    @Test
    void aFileWithoutLinesHasOneEmptyPage() {
        assertThat(LinePages.of(List.of())).containsExactly(List.of());
    }

    @Test
    void linesThatFitStayWholeAndPagesAreFilled() {
        List<FileLine> lines = Collections.nCopies(3_000, new FileLine(Change.ADDED, "x".repeat(20), false));
        List<List<FileLine>> pages = LinePages.of(lines);
        assertThat(pages).hasSize(3).allMatch(page -> bytes(page) < FRAME);
        assertThat(pages.stream().flatMap(List::stream)).isEqualTo(lines);
    }

    @ParameterizedTest
    @ValueSource(strings = {"x", "\"", "\\", "\u0001", "\u00e9", "\u20ac", "\ud83e\udd9e"})
    void aLineThatDoesNotFitIsGivenInPartsWithNoCharacterCut(String character) {
        String text = "a" + character.repeat(100_000 / character.length());
        List<List<FileLine>> pages = LinePages.of(List.of(new FileLine(Change.SAME, "before", false),
                new FileLine(Change.REMOVED, text, false), new FileLine(Change.SAME, "after", false)));
        assertThat(pages).hasSizeGreaterThan(1).allMatch(page -> bytes(page) < FRAME);
        List<FileLine> parts = pages.stream().flatMap(List::stream).filter(line -> line.change() == Change.REMOVED)
                .toList();
        assertThat(parts.stream().map(FileLine::text).collect(Collectors.joining())).isEqualTo(text);
        assertThat(parts.stream().map(FileLine::more)).endsWith(false).containsOnlyOnce(false);
        assertThat(parts).noneMatch(part -> Character.isLowSurrogate(part.text().charAt(0)));
    }
}
