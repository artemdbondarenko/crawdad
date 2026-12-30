package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Content;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Tells what can be shown of two contents of a file. */
final class Contents {

    /** Longer than this, on the disk or in the last commit, a content is not read ({@code CHG-9}). */
    static final int MAX_BYTES = 1024 * 1024;
    static final int MAX_LINES = 20_000;

    private Contents() {}

    /** Compares the side of the last commit with that on the disk; one that is not there is {@code null}. */
    static Content compare(byte[] before, byte[] now) {
        if (isBinary(before) || isBinary(now)) {
            return Content.BINARY;
        }
        if (lines(before) > MAX_LINES || lines(now) > MAX_LINES) {
            return Content.TOO_LARGE;
        }
        boolean endsOnly = before != null && now != null && !Arrays.equals(before, now)
                && Arrays.equals(withoutReturns(before), withoutReturns(now));
        return endsOnly ? Content.LINE_ENDS : Content.TEXT;
    }

    static boolean isText(byte[] content) {
        if (content == null) {
            return true;
        }
        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    private static boolean isBinary(byte[] content) {
        if (content != null) {
            for (byte one : content) {
                if (one == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int lines(byte[] content) {
        if (content == null || content.length == 0) {
            return 0;
        }
        int lines = content[content.length - 1] == '\n' ? 0 : 1;
        for (byte one : content) {
            if (one == '\n') {
                lines++;
            }
        }
        return lines;
    }

    /** The content with {@code LF} in place of each {@code CRLF}. */
    private static byte[] withoutReturns(byte[] content) {
        byte[] kept = new byte[content.length];
        int length = 0;
        for (int i = 0; i < content.length; i++) {
            if (content[i] != '\r' || i + 1 == content.length || content[i + 1] != '\n') {
                kept[length++] = content[i];
            }
        }
        return Arrays.copyOf(kept, length);
    }
}
