package io.github.artemdbondarenko.crawdad.service.speech;

import java.nio.file.Path;

/** Voice input whose recognizer is {@link StandInRecognizer}, a real child process, for tests of the whole server. */
public final class StandInSpeech {

    private StandInSpeech() {}

    public static Speech in(Path folder) {
        return new Speech(() -> true, new RecognizerProcess(
                () -> RecognizerCommand.of(StandInRecognizer.class, folder, "ready").start(),
                RecognizerProcess.Limits.DEFAULT));
    }
}
