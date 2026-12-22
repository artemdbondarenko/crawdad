package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.service.speech.Frames.Frame;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Type;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class FramesTest {

    private static byte[] written(Frame... frames) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Frame frame : frames) {
            Frames.write(out, frame);
        }
        return out.toByteArray();
    }

    @Test
    @Tag("SPEECH-12")
    void aFrameComesBackWithItsTypeNumberAndContent() throws Exception {
        byte[] sound = {0, 1, -1, 127, -128};
        ByteArrayInputStream in = new ByteArrayInputStream(written(new Frame(Type.RECOGNIZE, 1L << 40, sound),
                Frame.of(Type.TEXT, 7, "caf\u00e9"), new Frame(Type.CANCELLED, 8, new byte[0])));

        Frame first = Frames.read(in);
        assertThat(first.type()).isEqualTo(Type.RECOGNIZE);
        assertThat(first.number()).isEqualTo(1L << 40);
        assertThat(first.content()).isEqualTo(sound);
        assertThat(Frames.read(in).text()).isEqualTo("caf\u00e9");
        assertThat(Frames.read(in).number()).isEqualTo(8);
        assertThatThrownBy(() -> Frames.read(in)).isInstanceOf(EOFException.class);
    }

    @Test
    @Tag("SPEECH-12")
    void aFrameThatIsCutOffAnywhereIsAFailure() throws Exception {
        byte[] whole = written(Frame.of(Type.TEXT, 1, "text"));

        for (int length = 0; length < whole.length; length++) {
            byte[] part = Arrays.copyOf(whole, length);
            assertThatThrownBy(() -> Frames.read(new ByteArrayInputStream(part))).isInstanceOf(EOFException.class);
        }
    }

    @Test
    @Tag("SPEECH-12")
    void aFrameThatIsTooLargeOrOfNoTypeIsAFailure() {
        assertThatThrownBy(() -> Frames.write(new ByteArrayOutputStream(),
                new Frame(Type.RECOGNIZE, 1, new byte[Frames.MAX_CONTENT + 1]))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> Frames.read(header(0, Frames.MAX_CONTENT + 1))).hasMessageContaining("Not a frame");
        assertThatThrownBy(() -> Frames.read(header(0, -1))).hasMessageContaining("Not a frame");
        assertThatThrownBy(() -> Frames.read(header(Type.values().length, 0))).hasMessageContaining("Not a frame");
    }

    private static ByteArrayInputStream header(int type, int length) {
        return new ByteArrayInputStream(ByteBuffer.allocate(13).put((byte) type).putLong(1).putInt(length).array());
    }

    @Test
    @Tag("SPEECH-9")
    void aFrameDoesNotShowItsContent() {
        assertThat(Frame.of(Type.TEXT, 3, "secret")).hasToString("Frame[type=TEXT, number=3, 6 bytes]");
    }
}
