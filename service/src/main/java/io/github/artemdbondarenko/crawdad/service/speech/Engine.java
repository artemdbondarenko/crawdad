package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.speech.Pieces.Piece;
import java.io.IOException;
import java.nio.file.Path;

/** The library with the model, as the process of the recognizer uses it: one piece at a time, from one thread. */
interface Engine extends AutoCloseable {

    /** What the model made of a piece, with the logarithm of the probability of each of its symbols. */
    record Heard(String text, float[] logProbabilities) {}

    /** Loads the engine and the model from the folder with their files. */
    @FunctionalInterface
    interface Loader {
        Engine load(Path folder) throws IOException;
    }

    Heard hear(byte[] sound, Piece piece);

    @Override
    void close();
}
