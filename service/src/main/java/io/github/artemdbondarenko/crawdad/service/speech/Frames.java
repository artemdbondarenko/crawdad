package io.github.artemdbondarenko.crawdad.service.speech;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The exchange between the service and the process of the recognizer: frames of a type, the number of the recording
 * they belong to ({@code SPEECH-12}), a length and a content. The process first sends {@code VERSION}, then
 * {@code READY} or {@code DAMAGED}; after that it answers every {@code RECOGNIZE} once, in their order.
 */
final class Frames {

    /**
     * Changes with the frames or their meaning. The process runs from the same jar as the service, but the jar may
     * have been built again since the service started.
     */
    static final int VERSION = 1;

    /** The largest content: a recording of 5 minutes ({@code SPEECH-3}). */
    static final int MAX_CONTENT = 9_600_000;

    /** The number of a frame that belongs to no recording. */
    static final long NO_RECORDING = 0;

    enum Type {
        /** To the process: the sound of a recording. */
        RECOGNIZE,
        /**
         * To the process: drop the recording after the piece in work. The answer is {@code CANCELLED}, or
         * {@code TEXT} when it was ready; a recording that is answered already is passed over.
         */
        CANCEL,
        /** From the process: {@link Frames#VERSION} as decimal digits. */
        VERSION,
        /** From the process: the model is loaded. */
        READY,
        /** From the process, which then ends: the name of a file that does not match its checksum. */
        DAMAGED,
        /** From the process: the text of a recording. */
        TEXT,
        /** From the process: the recording was dropped. */
        CANCELLED
    }

    /** One frame; its {@code toString} leaves the content out, since that is sound or text. */
    record Frame(Type type, long number, byte[] content) {

        static Frame of(Type type, long number, String content) {
            return new Frame(type, number, content.getBytes(StandardCharsets.UTF_8));
        }

        String text() {
            return new String(content, StandardCharsets.UTF_8);
        }

        @Override
        public String toString() {
            return "Frame[type=" + type + ", number=" + number + ", " + content.length + " bytes]";
        }
    }

    private static final Type[] TYPES = Type.values();

    private Frames() {}

    static void write(OutputStream out, Frame frame) throws IOException {
        if (frame.content().length > MAX_CONTENT) {
            throw new IOException("A frame of " + frame.content().length + " bytes is too large");
        }
        DataOutputStream data = new DataOutputStream(out);
        data.writeByte(frame.type().ordinal());
        data.writeLong(frame.number());
        data.writeInt(frame.content().length);
        data.write(frame.content());
        data.flush();
    }

    /**
     * Reads the next frame.
     *
     * @throws EOFException when the stream ends, between frames or within one
     * @throws IOException when what comes is not a frame
     */
    static Frame read(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);
        int type = data.readUnsignedByte();
        long number = data.readLong();
        int length = data.readInt();
        if (type >= TYPES.length || length < 0 || length > MAX_CONTENT) {
            throw new IOException("Not a frame: type " + type + ", " + length + " bytes");
        }
        byte[] content = data.readNBytes(length);
        if (content.length < length) {
            throw new EOFException("The stream ended within a frame");
        }
        return new Frame(TYPES[type], number, content);
    }
}
