package io.github.artemdbondarenko.crawdad.service.pictures;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The first bytes of picture files, as far as the size is read from them. */
public final class PictureFiles {

    private PictureFiles() {}

    static byte[] join(Object... parts) {
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (Object part : parts) {
            switch (part) {
                case Integer one -> joined.write(one);
                case String word -> joined.writeBytes(word.getBytes(StandardCharsets.ISO_8859_1));
                case byte[] bytes -> joined.writeBytes(bytes);
                default -> throw new IllegalArgumentException(part.toString());
            }
        }
        return joined.toByteArray();
    }

    static byte[] number(int value, int bytes, ByteOrder order) {
        byte[] four = ByteBuffer.allocate(4).order(order).putInt(value).array();
        return order == ByteOrder.LITTLE_ENDIAN ? Arrays.copyOf(four, bytes)
                : Arrays.copyOfRange(four, 4 - bytes, 4);
    }

    private static byte[] big(int value, int bytes) {
        return number(value, bytes, ByteOrder.BIG_ENDIAN);
    }

    private static byte[] little(int value, int bytes) {
        return number(value, bytes, ByteOrder.LITTLE_ENDIAN);
    }

    public static byte[] png(int width, int height) {
        return join("\u0089PNG\r\n\u001a\n", big(13, 4), "IHDR", big(width, 4), big(height, 4), 8, 6, 0, 0, 0);
    }

    /** Has {@code device} send a picture, as {@code PUT /pictures/<id>} does. */
    public static void keep(PictureStore pictures, String device, String id, byte[] content) throws Exception {
        PictureStore.Place place = pictures.reserve(device, id, content.length);
        pictures.keep(place, PictureHeader.read(content).orElseThrow(), content);
        pictures.release(place);
    }

    static byte[] segment(int marker, byte[] content) {
        return join(0xff, marker, big(content.length + 2, 2), content);
    }

    /** {@code before} holds the segments before the one with the size. */
    static byte[] jpeg(int width, int height, byte[] before) {
        return join(0xff, 0xd8, before,
                segment(0xc2, join(8, big(height, 2), big(width, 2), 3, 1, 0x11, 0)));
    }

    /** Exif data with an entry before the orientation. */
    static byte[] exif(int orientation, ByteOrder order) {
        return segment(0xe1, join("Exif\0\0", order == ByteOrder.LITTLE_ENDIAN ? "II" : "MM", number(42, 2, order),
                number(8, 4, order), number(2, 2, order),
                number(0x010f, 2, order), number(2, 2, order), number(1, 4, order), number(0, 4, order),
                number(0x0112, 2, order), number(3, 2, order), number(1, 4, order), number(orientation, 2, order),
                0, 0));
    }

    static byte[] webp(String kind, int width, int height) {
        byte[] size = switch (kind) {
            case "VP8 " -> join(0, 0, 0, 0x9d, 0x01, 0x2a, little(width, 2), little(height, 2));
            case "VP8L" -> join(0x2f, little(width - 1 | height - 1 << 14, 4));
            default -> join(0, 0, 0, 0, little(width - 1, 3), little(height - 1, 3));
        };
        return join("RIFF", 0, 0, 0, 0, "WEBP", kind, little(size.length, 4), size);
    }
}
