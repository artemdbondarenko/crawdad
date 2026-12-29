package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.session.PictureMarks.Mark;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("PIC-21")
class PictureMarksTest {

    /** The examples the client is tested with too. */
    record Vector(String name, String text, List<String> sources) {
        @Override
        public String toString() {
            return name;
        }
    }

    static List<Vector> vectors() {
        return List.of(new JsonMapper().readValue(Path.of("../protocol/vectors/agent-pictures.json"), Vector[].class));
    }

    /** The destinations found in a segment that comes in these parts. */
    private static List<String> sources(String... parts) {
        PictureMarks marks = new PictureMarks();
        List<Mark> found = new ArrayList<>();
        for (String part : parts) {
            found.addAll(marks.add(part));
        }
        found.addAll(marks.endSegment());
        assertThat(found).extracting(Mark::place)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, found.size()).boxed().toList());
        return found.stream().map(Mark::source).toList();
    }

    @ParameterizedTest
    @MethodSource("vectors")
    void findsTheImagesOfATextThatComesWhole(Vector vector) {
        assertThat(sources(vector.text())).isEqualTo(vector.sources());
    }

    @ParameterizedTest
    @MethodSource("vectors")
    void findsTheSameWhereverTheTextIsCut(Vector vector) {
        String text = vector.text();
        for (int cut = 0; cut <= text.length(); cut += text.length() > 1000 ? 97 : 1) {
            assertThat(sources(text.substring(0, cut), text.substring(cut))).as("cut at %s", cut)
                    .isEqualTo(vector.sources());
        }
    }

    @ParameterizedTest
    @MethodSource("vectors")
    void findsTheSameInATextThatComesByCharacters(Vector vector) {
        assertThat(sources(vector.text().split(""))).isEqualTo(vector.sources());
    }

    @Test
    void anImageIsFoundAsSoonAsItHasClosed() {
        PictureMarks marks = new PictureMarks();

        assertThat(marks.add("Here: ![a](a.png")).isEmpty();
        assertThat(marks.add(")")).containsExactly(new Mark(1, "a.png"));
        assertThat(marks.add(" ![b] is a word, ![c](c.png)")).containsExactly(new Mark(2, "c.png"));
    }

    @Test
    void placesGoOnInTheNextSegmentAndAnImageDoesNot() {
        PictureMarks marks = new PictureMarks();

        assertThat(marks.add("![a](a.png) ![b](")).containsExactly(new Mark(1, "a.png"));
        assertThat(marks.endSegment()).isEmpty();

        assertThat(marks.add("b.png) ![c](c.png)")).containsExactly(new Mark(2, "c.png"));
    }

    @Test
    void anImageAfterTheBeginningOfAnotherWaitsForItsLineToEnd() {
        PictureMarks marks = new PictureMarks();

        assertThat(marks.add("![x ![a](a.png)")).isEmpty();
        assertThat(marks.add("\n![x ![b](b.png)")).containsExactly(new Mark(1, "a.png"));
        assertThat(marks.endSegment()).containsExactly(new Mark(2, "b.png"));
    }

    @Test
    void manyImagesInsideOneAnotherAreRead() {
        String text = "![](".repeat(200_000) + "a" + ")".repeat(200_000);

        // Each of them closes, and those short enough are images; the outermost of these takes the rest in.
        assertThat(Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> sources(text))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"![", "![](", "![](a \"", "![](a '![](a \"", "![](<", "![](a (", "[", "(", "\\"})
    void aTextMadeToBeSlowIsRead(String piece) {
        String text = piece.repeat(400_000 / piece.length());

        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> new PictureMarks().add(text));
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            PictureMarks marks = new PictureMarks();
            for (int at = 0; at < text.length() / 4; at += 50) {
                marks.add(text.substring(at, at + 50));
            }
        });
    }
}
