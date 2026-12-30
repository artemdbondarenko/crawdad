package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Copied;
import io.github.artemdbondarenko.crawdad.service.session.PictureMarks.Mark;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.AnswerPicture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class AnswerPicturesTest {

    private static final Picture PICTURE = new Picture("id", "image/png", 40, 30);
    private static final Copied COPIED = new Copied(PICTURE, null);
    private static final Copied MISSING = Copied.not(PictureProblem.MISSING);

    private final List<String> asked = new ArrayList<>();
    private final Deque<Consumer<Copied>> copying = new ArrayDeque<>();
    private final List<AnswerPicture> told = new ArrayList<>();
    private final List<Picture> late = new ArrayList<>();
    private final AnswerPictures pictures = newAnswer();

    private AnswerPictures newAnswer() {
        return new AnswerPictures(Path.of("/work"), (path, then) -> {
            asked.add(path);
            copying.add(then);
            return null;
        }, told::add, late::add);
    }

    private static AnswerPicture shown(int place, String source) {
        return new AnswerPicture(place, source, PICTURE, null, null);
    }

    private static AnswerPicture not(int place, String source, PictureProblem problem) {
        return new AnswerPicture(place, source, null, problem, null);
    }

    private static void addImages(AnswerPictures pictures, int count) {
        IntStream.rangeClosed(1, count).forEach(place -> pictures.add(new Mark(place, place + ".png")));
    }

    @Test
    @Tag("PIC-25")
    void filesAreCopiedOneAfterAnotherInTheOrderOfTheirPlaces() {
        pictures.add(new Mark(1, "a%20b.png"));
        pictures.add(new Mark(2, "c.png"));
        assertThat(asked).containsExactly("a b.png");
        assertThat(pictures.complete()).isFalse();

        copying.remove().accept(MISSING);
        assertThat(asked).containsExactly("a b.png", "c.png");
        copying.remove().accept(COPIED);

        assertThat(told).containsExactly(not(1, "a%20b.png", PictureProblem.MISSING), shown(2, "c.png"));
        assertThat(pictures.complete()).isTrue();
    }

    @Test
    @Tag("PIC-22")
    void anImageThatNamesNoFileIsLeftAlone() {
        pictures.add(new Mark(1, "https://example.com/a.png"));
        pictures.add(new Mark(2, ""));

        assertThat(asked).isEmpty();
        assertThat(told).isEmpty();
        assertThat(pictures.complete()).isTrue();
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-24")
    void anAnswerShowsTenPictures() {
        addImages(pictures, 13);

        copying.remove().accept(MISSING);
        while (!copying.isEmpty()) {
            copying.remove().accept(COPIED);
        }

        assertThat(asked).hasSize(11);
        assertThat(told).hasSize(13).filteredOn(image -> image.picture() != null).hasSize(10);
        assertThat(told).endsWith(not(12, "12.png", PictureProblem.TOO_MANY),
                not(13, "13.png", PictureProblem.TOO_MANY));
        AnswerPictures next = newAnswer();
        next.add(new Mark(1, "next.png"));
        assertThat(asked).last().isEqualTo("next.png");
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-24")
    void anAnswerTriesTwentyFilesAndTellsOfAHundredImages() {
        pictures.add(new Mark(1, "https://example.com/a.png"));
        IntStream.rangeClosed(2, 103).forEach(place -> pictures.add(new Mark(place, place + ".png")));

        while (!copying.isEmpty()) {
            copying.remove().accept(MISSING);
        }

        assertThat(asked).hasSize(20);
        assertThat(told).hasSize(100).filteredOn(image -> image.problem() == PictureProblem.TOO_MANY).hasSize(80);
        assertThat(told).last().isEqualTo(not(101, "101.png", PictureProblem.TOO_MANY));
    }

    private void made(String path, Copied copied) {
        assertThat(pictures.making()).isPresent();
        assertThat(pictures.made(copied)).isEqualTo(copied);
        if (path != null) {
            pictures.mean(path, copied.picture() != null);
        }
    }

    @Test
    @Tag("PIC-26")
    void aFileTheAgentHasReportedIsNotReadAndNotCounted() {
        pictures.add(new Mark(1, "/work/cat.png"));
        made("/work/cat.png", COPIED);
        made("/work/cat.png", MISSING);
        made("/work/dog.png", MISSING);
        made(null, COPIED);

        pictures.add(new Mark(2, "/work/cat.png"));
        pictures.add(new Mark(3, "a/../cat.png"));
        pictures.add(new Mark(4, "dog.png"));
        pictures.add(new Mark(5, "%00"));

        // The first image came before the picture.
        assertThat(asked).containsExactly("/work/cat.png");
        assertThat(told).containsExactly(new AnswerPicture(2, "/work/cat.png", null, null, true),
                new AnswerPicture(3, "a/../cat.png", null, null, true));
        copying.remove().accept(COPIED);
        copying.remove().accept(MISSING);
        assertThat(pictures.complete()).isTrue();
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-26")
    void picturesTheAgentHasMadeCountTowardsTheTenButNotTowardsTheFiles() {
        addImages(pictures, 20);
        while (!copying.isEmpty()) {
            copying.remove().accept(MISSING);
        }
        made(null, MISSING);
        for (int number = 0; number < 10; number++) {
            made(null, COPIED);
        }

        assertThat(pictures.making()).isEmpty();
    }

    @Test
    @Tag("PIC-18")
    @Tag("PIC-26")
    void aFileThatComesAfterTheTenthPictureWasMadeIsHandedBack() {
        for (int number = 0; number < 9; number++) {
            made(null, COPIED);
        }
        addImages(pictures, 1);
        assertThat(asked).hasSize(1);
        made(null, COPIED);

        copying.remove().accept(COPIED);

        assertThat(told).containsExactly(not(1, "1.png", PictureProblem.TOO_MANY));
        assertThat(late).containsExactly(PICTURE);
    }

    @Test
    @Tag("PIC-24")
    @Tag("PIC-26")
    void onlyAPictureThatIsShownTakesTheLastPlace() {
        for (int number = 0; number < 9; number++) {
            made(null, COPIED);
        }
        addImages(pictures, 2);
        assertThat(pictures.making()).isPresent();
        copying.remove().accept(COPIED);

        // The file was faster than the picture the agent has made.
        assertThat(pictures.made(COPIED)).isEqualTo(Copied.not(PictureProblem.TOO_MANY));

        assertThat(told).containsExactly(shown(1, "1.png"), not(2, "2.png", PictureProblem.TOO_MANY));
        assertThat(late).containsExactly(PICTURE);
    }

    @Test
    @Tag("PIC-26")
    void anImageOfAReportedPictureIsMarkedAlsoAfterAHundredOthers() {
        made("cat.png", COPIED);
        addImages(pictures, 100);

        pictures.add(new Mark(101, "cat.png"));

        assertThat(told).containsExactly(new AnswerPicture(101, "cat.png", null, null, true));
    }

    @Test
    @Tag("PIC-26")
    void aPictureOnItsWayIsGivenUpWithTheAnswer() {
        PictureCopies.Attempt attempt = pictures.making().orElseThrow();

        pictures.giveUp();

        assertThat(attempt.giveUp()).isFalse();
    }

    @Test
    @Tag("PIC-25")
    void afterItWasGivenUpNothingMoreIsToldAndALatePictureIsHandedBack() {
        addImages(pictures, 2);

        pictures.giveUp();
        pictures.giveUp();
        copying.remove().accept(COPIED);
        pictures.add(new Mark(3, "3.png"));

        assertThat(told).containsExactly(not(1, "1.png", PictureProblem.MISSING),
                not(2, "2.png", PictureProblem.MISSING));
        assertThat(late).containsExactly(PICTURE);
        assertThat(asked).hasSize(1);
    }
}
