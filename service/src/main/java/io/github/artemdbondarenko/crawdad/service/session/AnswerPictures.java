package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Attempt;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies.Copied;
import io.github.artemdbondarenko.crawdad.service.session.PictureMarks.Mark;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.AnswerPicture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The images of one answer: their files are copied one after another, in the order of their places, within the limits
 * of {@code PIC-18}. The pictures the agent has made itself count here too ({@code PIC-26}). Not thread-safe: the
 * chat guards it, also while the outcome of a copy comes in.
 */
final class AnswerPictures {

    static final int MAX_SHOWN = 10;
    static final int MAX_TRIED = 20;
    static final int MAX_IMAGES = 100;

    /** Copies the file of a path and has {@code then} called with the outcome, under the guard of the chat. */
    interface Copier {
        Attempt copy(String path, Consumer<Copied> then);
    }

    private final Path folder;
    private final Copier copier;
    private final Consumer<AnswerPicture> told;
    private final Consumer<Picture> late;
    /** Images nothing was told of yet; the file of the first one is being copied. */
    private final Deque<Mark> waiting = new ArrayDeque<>();
    private Attempt attempt;
    /** A picture the agent has made that is on its way into the chat, or null. */
    private Attempt making;
    /** The files of the pictures the agent has made, and whether they are shown. */
    private final Map<Path, Boolean> made = new HashMap<>();
    private int images;
    private int tried;
    private int shown;
    private boolean over;

    /**
     * Relative paths start at {@code folder}. {@code told} gets what became of each image, once, with its place in
     * the answer; {@code late} gets a picture that was kept after all when its image has none.
     */
    AnswerPictures(Path folder, Copier copier, Consumer<AnswerPicture> told, Consumer<Picture> late) {
        this.folder = folder;
        this.copier = copier;
        this.told = told;
        this.late = late;
    }

    /** Takes the next image of the text; one that names no file, or is one too many, stays text without a word. */
    void add(Mark image) {
        Optional<String> path = AgentPictureFile.pathOf(image.source());
        if (over || path.isEmpty()) {
            return;
        }
        Boolean isShown = made.get(fileOf(path.get()));
        if (isShown != null) {
            // The agent has reported this very picture: its file is not read, and a reason is not told twice.
            if (isShown) {
                told.accept(new AnswerPicture(image.place(), image.source(), null, null, true));
            }
            return;
        }
        if (images == MAX_IMAGES) {
            return;
        }
        images++;
        waiting.add(image);
        if (waiting.size() == 1) {
            copyNext();
        }
    }

    private Path fileOf(String path) {
        try {
            return folder.resolve(path).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /** Begins with a picture the agent has made; none when the answer shows as many as it may. */
    Optional<Attempt> making() {
        if (shown == MAX_SHOWN) {
            return Optional.empty();
        }
        making = Attempt.ofMade();
        return Optional.of(making);
    }

    /** What becomes of the picture the agent has made, which is {@code copied} unless there are too many by now. */
    Copied made(Copied copied) {
        making = null;
        return counted(copied);
    }

    /** Images from now on that name the file of a picture the agent has made mean that picture. */
    void mean(String path, boolean isShown) {
        Path file = fileOf(path);
        if (file != null) {
            made.merge(file, isShown, Boolean::logicalOr);
        }
    }

    private Copied counted(Copied copied) {
        if (copied.picture() != null && shown == MAX_SHOWN) {
            // The last place was taken while this one was copied.
            late.accept(copied.picture());
            return Copied.not(PictureProblem.TOO_MANY);
        }
        if (copied.picture() != null) {
            shown++;
        }
        return copied;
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
        tell(counted(copied));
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
        if (making != null) {
            making.giveUp();
        }
        while (!waiting.isEmpty()) {
            tell(Copied.not(PictureProblem.MISSING));
        }
    }
}
