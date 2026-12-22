package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.speech.Pieces.Piece;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PiecesTest {

    private static final int RATE = Pieces.RATE;

    /** Loud sound, quiet between the given seconds. */
    private static byte[] sound(double seconds, double... quiet) {
        byte[] sound = new byte[(int) (seconds * RATE) * 2];
        for (int i = 0; i < sound.length / 2; i++) {
            double at = (double) i / RATE;
            short sample = (short) (i % 2 == 0 ? 8000 : -8000);
            for (int gap = 0; gap < quiet.length; gap += 2) {
                if (at >= quiet[gap] && at < quiet[gap + 1]) {
                    sample = (short) (i % 2 == 0 ? 300 : -300);
                }
            }
            sound[2 * i] = (byte) sample;
            sound[2 * i + 1] = (byte) (sample >> 8);
        }
        return sound;
    }

    private static float[] probabilities(double... probabilities) {
        float[] logs = new float[probabilities.length];
        for (int i = 0; i < logs.length; i++) {
            logs[i] = (float) Math.log(probabilities[i]);
        }
        return logs;
    }

    @Test
    @Tag("SPEECH-14")
    void aRecordingOfUpTo24SecondsIsOnePiece() {
        assertThat(Pieces.split(sound(24))).containsExactly(new Piece(0, 24 * RATE));
        assertThat(Pieces.split(sound(0.5))).containsExactly(new Piece(0, RATE / 2));
        assertThat(Pieces.split(new byte[0])).isEmpty();
    }

    @Test
    @Tag("SPEECH-14")
    void aLongerRecordingIsCutInTheQuietPlacesAndNothingIsLost() {
        // The gap at 5 s is too early for a cut; the second one is found counting from the first cut.
        List<Piece> pieces = Pieces.split(sound(60, 5, 6, 18, 18.4, 37, 37.4));

        assertThat(pieces).hasSize(3);
        assertThat(pieces.getFirst().from()).isZero();
        assertThat((double) pieces.get(0).to() / RATE).isBetween(18.0, 18.4);
        assertThat(pieces.get(1).from()).isEqualTo(pieces.get(0).to());
        assertThat((double) pieces.get(1).to() / RATE).isBetween(37.0, 37.4);
        assertThat(pieces.get(2).from()).isEqualTo(pieces.get(1).to());
        assertThat(pieces.getLast().to()).isEqualTo(60 * RATE);
    }

    @Test
    @Tag("SPEECH-14")
    void theCutIsInTheMiddleOfAShortGapWhereverItIs() {
        for (double gap : new double[] {15, 15.02, 19.5, 23.8}) {
            Piece first = Pieces.split(sound(25, gap, gap + 0.2)).getFirst();

            assertThat((double) first.to() / RATE).as("gap at %s", gap).isBetween(gap + 0.09, gap + 0.11);
        }
    }

    @Test
    @Tag("SPEECH-14")
    void everyPieceOfARecordingWithoutAnyGapFitsTheModel() {
        List<Piece> pieces = Pieces.split(sound(300));

        assertThat(pieces).allSatisfy(piece -> assertThat(piece.length()).isBetween(1, Pieces.CUT_TO));
        assertThat(pieces.stream().mapToInt(Piece::length).sum()).isEqualTo(300 * RATE);
    }

    @Test
    @Tag("SPEECH-3")
    void samplesAreSignedAndLittleEndian() {
        byte[] sound = {0x01, 0x02, (byte) 0xff, (byte) 0xff, 0x00, (byte) 0x80, (byte) 0xff, 0x7f};

        assertThat(Pieces.sample(sound, 0)).isEqualTo((short) 0x0201);
        assertThat(Pieces.sample(sound, 1)).isEqualTo((short) -1);
        assertThat(Pieces.sample(sound, 2)).isEqualTo(Short.MIN_VALUE);
        assertThat(Pieces.sample(sound, 3)).isEqualTo(Short.MAX_VALUE);
    }

    @Test
    @Tag("SPEECH-14")
    void aPieceTheModelIsNotSureOfIsNotSpeech() {
        assertThat(Pieces.isSpeech(probabilities(0.5, 0.5))).isFalse();
        assertThat(Pieces.isSpeech(probabilities(0.3, 0.8))).isFalse();
        assertThat(Pieces.isSpeech(probabilities(0.8, 0.8))).isTrue();
        assertThat(Pieces.isSpeech(probabilities(0.35, 0.9))).isTrue();
        assertThat(Pieces.isSpeech(probabilities())).isFalse();
    }
}
