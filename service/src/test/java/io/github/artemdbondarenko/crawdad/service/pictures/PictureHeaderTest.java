package io.github.artemdbondarenko.crawdad.service.pictures;

import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.exif;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.join;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.jpeg;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.png;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.segment;
import static io.github.artemdbondarenko.crawdad.service.pictures.PictureFiles.webp;
import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("PIC-11")
class PictureHeaderTest {

    private static final byte[] NONE = new byte[0];

    @Test
    void readsTheSizeOfAPng() {
        assertThat(PictureHeader.read(png(3840, 2160))).contains(new PictureHeader("image/png", 3840, 2160));
    }

    @Test
    void readsFilesOfARealEncoder() throws Exception {
        for (Map.Entry<String, String> format : Map.of("png", "image/png", "jpeg", "image/jpeg").entrySet()) {
            ByteArrayOutputStream file = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(31, 17, BufferedImage.TYPE_INT_RGB), format.getKey(), file);

            assertThat(PictureHeader.read(file.toByteArray()))
                    .contains(new PictureHeader(format.getValue(), 31, 17));
        }
    }

    static Stream<Arguments> rotations() {
        return Stream.of(Arguments.of(NONE, false),
                Arguments.of(exif(1, ByteOrder.BIG_ENDIAN), false),
                Arguments.of(exif(4, ByteOrder.LITTLE_ENDIAN), false),
                Arguments.of(exif(5, ByteOrder.LITTLE_ENDIAN), true),
                Arguments.of(exif(8, ByteOrder.BIG_ENDIAN), true),
                Arguments.of(exif(9, ByteOrder.BIG_ENDIAN), false));
    }

    @ParameterizedTest
    @MethodSource("rotations")
    void readsTheSizeOfAJpegAsItIsShown(byte[] before, boolean turned) {
        assertThat(PictureHeader.read(jpeg(400, 300, before)))
                .contains(new PictureHeader("image/jpeg", turned ? 300 : 400, turned ? 400 : 300));
    }

    @Test
    void passesOverOtherSegmentsFillBytesAndDamagedExif() {
        byte[] exif = exif(6, ByteOrder.BIG_ENDIAN);
        byte[] farDirectory = exif.clone();
        Arrays.fill(farDirectory, 14, 18, (byte) 0x7f);
        byte[] before = join(segment(0xe0, new byte[] {1, 2, 3}), 0xff, segment(0xc4, new byte[] {0, 9, 0, 9, 0, 9}),
                segment(0xe1, "http://ns.adobe.com/".getBytes(StandardCharsets.US_ASCII)),
                segment(0xe1, Arrays.copyOfRange(exif, 4, 14)), farDirectory);

        assertThat(PictureHeader.read(jpeg(400, 300, before))).contains(new PictureHeader("image/jpeg", 400, 300));
    }

    @Test
    void readsABaselineJpegWhoseExifNamesNoRotation() {
        byte[] exif = exif(6, ByteOrder.BIG_ENDIAN);
        // Another tag in the place of the orientation.
        exif[exif.length - 11] = 0x13;
        byte[] jpeg = join(0xff, 0xd8, exif, segment(0xc0, new byte[] {8, 0, 9, 0, 7}));

        assertThat(PictureHeader.read(jpeg)).contains(new PictureHeader("image/jpeg", 7, 9));
    }

    @ParameterizedTest
    @ValueSource(strings = {"VP8 ", "VP8L", "VP8X"})
    void readsTheSizeOfAWebp(String kind) {
        assertThat(PictureHeader.read(webp(kind, 3840, 2161)))
                .contains(new PictureHeader("image/webp", 3840, 2161));
    }

    @Test
    void readsTheLargestSizeAWebpCanName() {
        assertThat(PictureHeader.read(webp("VP8X", 0x1000000, 0x1000000)))
                .contains(new PictureHeader("image/webp", 0x1000000, 0x1000000));
    }

    static Stream<Arguments> refused() {
        byte[] wrongFrame = webp("VP8 ", 9, 9);
        wrongFrame[24] = 0;
        byte[] wrongSignature = webp("VP8L", 9, 9);
        wrongSignature[20] = 0;
        return Stream.of(
                Arguments.of("nothing", NONE),
                Arguments.of("a GIF", join("GIF89a", 1, 0, 1, 0)),
                Arguments.of("an SVG", join("<svg xmlns=\"http://www.w3.org/2000/svg\"/>")),
                Arguments.of("another RIFF file", join("RIFF\0\0\0\0WAVEfmt ")),
                Arguments.of("a PNG cut short", Arrays.copyOf(png(10, 10), 20)),
                Arguments.of("a PNG without its first chunk",
                        join(Arrays.copyOf(png(10, 10), 12), "IDAT", 0, 0, 0, 1, 0, 0, 0, 1)),
                Arguments.of("a PNG of no width", png(0, 10)),
                Arguments.of("a PNG of a size below nothing", png(10, 0x80000000)),
                Arguments.of("a JPEG cut short", Arrays.copyOf(jpeg(10, 10, NONE), 8)),
                Arguments.of("a JPEG of no height", jpeg(10, 0, NONE)),
                Arguments.of("a segment longer than the file", join(0xff, 0xd8, 0xff, 0xe1, 0xff, 0xff, 0)),
                Arguments.of("a segment of no length", join(0xff, 0xd8, 0xff, 0xe0, 0, 0, 0xff, 0xc0)),
                Arguments.of("no marker where one has to be", join(0xff, 0xd8, segment(0xe0, NONE), 0, 0, 0)),
                Arguments.of("a JPEG that ends before its size",
                        join(0xff, 0xd8, segment(0xd9, NONE), segment(0xc0, new byte[] {8, 0, 9, 0, 9}))),
                Arguments.of("a JPEG whose picture comes first",
                        join(0xff, 0xd8, segment(0xda, NONE), segment(0xc0, new byte[] {8, 0, 9, 0, 9}))),
                Arguments.of("a WebP of an unknown kind", webp("ALPH", 9, 9)),
                Arguments.of("a WebP with a wrong start of its frame", wrongFrame),
                Arguments.of("a lossless WebP with a wrong signature", wrongSignature));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refused")
    void refusesWhatIsNoPictureOrHasNoSize(String what, byte[] content) {
        assertThat(PictureHeader.read(content)).as(what).isEmpty();
    }
}
