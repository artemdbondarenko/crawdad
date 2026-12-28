package io.github.artemdbondarenko.crawdad.service.pictures;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * What the start of a file says about its picture, read without decoding it ({@code PIC-11}). The size is in pixels, as
 * the picture is shown: a JPEG may ask to be turned on its side.
 */
public record PictureHeader(String type, int width, int height) {

    /** How many bytes from the start of a file {@link #typeOf} needs. */
    static final int TYPE_BYTES = 12;

    private static final String PNG = "image/png";
    private static final String JPEG = "image/jpeg";
    private static final String WEBP = "image/webp";

    private record Size(int width, int height) {}

    /** The header of a PNG, JPEG or WebP; none for any other content, or when the size cannot be read. */
    public static Optional<PictureHeader> read(byte[] content) {
        Optional<String> type = typeOf(content);
        if (type.isEmpty()) {
            return Optional.empty();
        }
        ByteBuffer bytes = ByteBuffer.wrap(content);
        Size size;
        try {
            size = switch (type.get()) {
                case PNG -> png(bytes);
                case JPEG -> jpeg(bytes);
                default -> webp(bytes);
            };
        } catch (IndexOutOfBoundsException e) {
            // The file ends before what its own lengths promise.
            return Optional.empty();
        }
        return size == null || size.width() <= 0 || size.height() <= 0 ? Optional.empty()
                : Optional.of(new PictureHeader(type.get(), size.width(), size.height()));
    }

    /** The type of the picture whose file starts with {@code start}. */
    static Optional<String> typeOf(byte[] start) {
        if (hasWord(start, 0, "\u0089PNG\r\n\u001a\n")) {
            return Optional.of(PNG);
        }
        if (hasWord(start, 0, "\u00ff\u00d8\u00ff")) {
            return Optional.of(JPEG);
        }
        return hasWord(start, 0, "RIFF") && hasWord(start, 8, "WEBP") ? Optional.of(WEBP) : Optional.empty();
    }

    private static boolean hasWord(byte[] bytes, int at, String word) {
        return bytes.length >= at + word.length()
                && new String(bytes, at, word.length(), StandardCharsets.ISO_8859_1).equals(word);
    }

    private static String word(ByteBuffer bytes, int at) {
        byte[] word = new byte[4];
        bytes.get(at, word);
        return new String(word, StandardCharsets.ISO_8859_1);
    }

    private static int unsignedByte(ByteBuffer bytes, int at) {
        return Byte.toUnsignedInt(bytes.get(at));
    }

    private static int unsignedShort(ByteBuffer bytes, int at) {
        return Short.toUnsignedInt(bytes.getShort(at));
    }

    private static Size png(ByteBuffer bytes) {
        return word(bytes, 12).equals("IHDR") ? new Size(bytes.getInt(16), bytes.getInt(20)) : null;
    }

    private static Size webp(ByteBuffer bytes) {
        ByteBuffer little = bytes.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        return switch (word(bytes, 12)) {
            case "VP8 " -> unsignedByte(bytes, 23) == 0x9d && unsignedShort(bytes, 24) == 0x012a
                    ? new Size(little.getShort(26) & 0x3fff, little.getShort(28) & 0x3fff) : null;
            case "VP8L" -> {
                int bits = little.getInt(21);
                yield unsignedByte(bytes, 20) == 0x2f
                        ? new Size((bits & 0x3fff) + 1, (bits >>> 14 & 0x3fff) + 1) : null;
            }
            case "VP8X" -> new Size((little.getInt(24) & 0xffffff) + 1, (little.getInt(26) >>> 8) + 1);
            default -> null;
        };
    }

    /** Goes over the segments up to the one with the size; the rotation, if any, is in a segment before it. */
    private static Size jpeg(ByteBuffer bytes) {
        boolean turned = false;
        int at = 2;
        while (unsignedByte(bytes, at) == 0xff) {
            int marker = unsignedByte(bytes, at + 1);
            if (marker == 0xff) {
                // A fill byte before a marker.
                at++;
                continue;
            }
            if (marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) {
                int height = unsignedShort(bytes, at + 5);
                int width = unsignedShort(bytes, at + 7);
                return turned ? new Size(height, width) : new Size(width, height);
            }
            int length = unsignedShort(bytes, at + 2);
            // The picture itself or its end came before its size.
            if (marker == 0xda || marker == 0xd9 || length < 2) {
                return null;
            }
            if (marker == 0xe1) {
                turned |= isTurned(bytes.slice(at + 4, length - 2));
            }
            at += 2 + length;
        }
        return null;
    }

    /** Whether the Exif data asks to show the picture on its side: an orientation of 5 to 8. */
    private static boolean isTurned(ByteBuffer exif) {
        try {
            if (!word(exif, 0).equals("Exif")) {
                return false;
            }
            int start = 6;
            exif.order(exif.getShort(start) == 0x4949 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
            int directory = Math.addExact(start, exif.getInt(start + 4));
            int entries = unsignedShort(exif, directory);
            for (int index = 0; index < entries; index++) {
                int entry = directory + 2 + index * 12;
                if (exif.getShort(entry) == 0x0112) {
                    int orientation = unsignedShort(exif, entry + 8);
                    return orientation >= 5 && orientation <= 8;
                }
            }
            return false;
        } catch (IndexOutOfBoundsException | ArithmeticException e) {
            // Damaged Exif data asks for nothing.
            return false;
        }
    }
}
