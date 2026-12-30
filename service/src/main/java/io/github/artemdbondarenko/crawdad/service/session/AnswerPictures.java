package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Attempt;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Copied;
import io.github.artemdbondarenko.crawdad.service.session.PictureMarks.Mark;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.AnswerPicture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/**
 * The images of one answer: their files are copied one after another, in the order of their places, within the limits of
 * {@code PIC-18}. Not thread-safe: the chat guards it, also while the outcome of a copy comes in.
 */
final class AnswerPictures {

    static final int MAX_SHOWN = 10;
    static final int MAX_TRIED = 20;
    static final int MAX_IMAGES = 100;

    /** Copies the file of a path and has {@code then} called with the outcome, under the guard of the chat. */
    interface Copier {
        Attempt copy(String path, Consumer<Copied> then);
    }

    private final Copier copier;
    private final Consumer<AnswerPicture> told;
    private final Consumer<Picture> late;
    /** Images nothing was told of yet; the file of the first one is being copied. */
    private final Deque<Mark> waiting = new ArrayDeque<>();
    private Attempt attempt;
    private int images;
    private int tried;
    private int shown;
    private boolean over;

    /**
     * {@code told} gets what became of each image, once, with its place in the answer; {@code late} gets a picture that
     * was kept after all when its image was told to have none.
     */
    AnswerPictures(Copier copier, Consumer<AnswerPicture> told, Consumer<Picture> late) {
        this.copier = copier;
        this.told = told;
        this.late = late;
    }

    /** Takes the next image of the text; one that names no file, or is one too many, stays text without a word. */
    void add(Mark image) {
        if (over || images == MAX_IMAGES || AgentPictureFile.pathOf(image.source()).isEmpty()) {
            return;
        }
        images++;
        waiting.add(image);
        if (waiting.size() == 1) {
            copyNext();
        }
    }

    private void copyNext() {
        while (!waiting.isEmpty()) {
            if (shown < MAX_SHOWN && tried < MAX_TRIED) {
                tried++;
                attempt = copier.copy(AgentPictureFile.pathOf(waiting.peek().source()).orElseThrow(), this::copied);
                return;
            }
            tell(Copied.not(PictureProblem.TOO_MANY));
        }
    }

    private void copied(Copied copied) {
        if (over) {
            if (copied.picture() != null) {
                late.accept(copied.picture());
            }
            return;
        }
        if (copied.picture() != null) {
            shown++;
        }
        tell(copied);
        copyNext();
    }

    private void tell(Copied copied) {
        Mark image = waiting.remove();
        told.accept(new AnswerPicture(image.place(), image.source(), copied.picture(), copied.problem(), null));
    }

    /** Whether every image has its picture or its reason. */
    boolean complete() {
        return waiting.isEmpty();
    }

    /** Waits for no file any more: the images left are {@code missing}. */
    void giveUp() {
        if (over) {
            return;
        }
        over = true;
        if (attempt != null) {
            attempt.giveUp();
        }
        while (!waiting.isEmpty()) {
            tell(Copied.not(PictureProblem.MISSING));
        }
    }
}
