package io.github.artemdbondarenko.crawdad.service.speech;

import java.nio.file.Path;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** What voice input needs from the outside: a recognizer, and whether it is installed, told quickly. */
public record Speech(BooleanSupplier installed, Recognizer recognizer) {

    public Speech {
        Objects.requireNonNull(installed, "installed");
        Objects.requireNonNull(recognizer, "recognizer");
    }

    /** The recognizer whose files are in {@code dataDirectory}, run as a child process. */
    public static Speech in(Path dataDirectory) {
        return new Speech(new SpeechFiles(dataDirectory)::installed, new RecognizerProcess(
                () -> RecognizerCommand.of(RecognizerMain.class, dataDirectory).start(),
                RecognizerProcess.Limits.DEFAULT));
    }
}
