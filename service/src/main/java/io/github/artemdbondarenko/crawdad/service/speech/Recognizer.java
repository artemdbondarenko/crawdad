package io.github.artemdbondarenko.crawdad.service.speech;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Turns sound into text. What does it can be replaced without a change to the requests or the client ({@code SPEECH-11}). */
public interface Recognizer extends AutoCloseable {

    /** Gets ready for a recording that is expected soon; returns at once and reports no failure. */
    void prepare();

    /**
     * Recognizes sound of 16000 samples a second, one channel, 16-bit signed little-endian. Recordings are recognized
     * one at a time, in the order of the calls. Cancelling the future drops the recording: at once while it waits, and
     * after the piece in work otherwise.
     *
     * @return the text, empty when there was no speech; fails with {@link RecognizerException}
     */
    CompletableFuture<String> recognize(byte[] sound);

    /** Stops at once; recordings that are not finished fail. */
    @Override
    void close();

    /** Why there is no text. Holds nothing of the sound or the text, so it may go to the log ({@code LOG-9}). */
    final class RecognizerException extends Exception {

        private static final long serialVersionUID = 1L;

        /** The kinds of failure. */
        public enum Kind {
            /** A file of the recognizer is missing or does not match its checksum ({@code SPEECH-18}). */
            NOT_INSTALLED("a file of the recognizer is missing or damaged"),
            NOT_STARTED("the recognizer did not start"),
            ENDED("the recognizer ended"),
            TIME_LIMIT("the time limit passed");

            private final String text;

            Kind(String text) {
                this.text = text;
            }
        }

        private final Kind kind;
        private final String damagedFile;

        RecognizerException(Kind kind) {
            this(kind, null);
        }

        private RecognizerException(Kind kind, String damagedFile) {
            super(damagedFile == null ? kind.text : kind.text + ": " + damagedFile);
            this.kind = kind;
            this.damagedFile = damagedFile;
        }

        static RecognizerException damaged(String file) {
            return new RecognizerException(Kind.NOT_INSTALLED, file);
        }

        public Kind kind() {
            return kind;
        }

        /** The name of the file, for {@link Kind#NOT_INSTALLED}. */
        public Optional<String> damagedFile() {
            return Optional.ofNullable(damagedFile);
        }
    }
}
