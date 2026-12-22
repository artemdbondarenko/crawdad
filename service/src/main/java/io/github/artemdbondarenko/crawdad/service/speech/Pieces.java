package io.github.artemdbondarenko.crawdad.service.speech;

import java.util.ArrayList;
import java.util.List;

/**
 * How a recording is cut for the model, and which pieces of it count as speech ({@code SPEECH-14}). The model takes
 * about 25 seconds at once, and loses words in pieces much shorter than that.
 */
final class Pieces {

    static final int RATE = 16_000;

    /** A longer recording is cut at the quietest place between these two, in samples. */
    static final int CUT_FROM = 15 * RATE;
    static final int CUT_TO = 24 * RATE;

    /** 100 ms, too short for a word; the engine ends its process when a piece has less than one frame. */
    static final int SHORTEST = RATE / 10;

    /** Below this the words were most often made up from noise. */
    static final double SURE = 0.6;

    private static final int BYTES = 2;

    /** Loudness is compared by frames of 20 ms, ten of them together. */
    private static final int FRAME = RATE / 50;
    private static final int QUIET_FRAMES = 10;

    /** Samples of a recording, from the first to before the last. */
    record Piece(int from, int to) {

        int length() {
            return to - from;
        }
    }

    private Pieces() {}

    /** The pieces of the sound in their order; together they are all of it. */
    static List<Piece> split(byte[] sound) {
        List<Piece> pieces = new ArrayList<>();
        int samples = sound.length / BYTES;
        int from = 0;
        while (samples - from > CUT_TO) {
            int cut = quietest(sound, from + CUT_FROM, from + CUT_TO);
            pieces.add(new Piece(from, cut));
            from = cut;
        }
        if (samples > from) {
            pieces.add(new Piece(from, samples));
        }
        return pieces;
    }

    /** The middle of the quietest 200 ms between two samples. */
    private static int quietest(byte[] sound, int from, int to) {
        long[] energy = new long[(to - from) / FRAME];
        for (int frame = 0; frame < energy.length; frame++) {
            for (int i = 0; i < FRAME; i++) {
                long sample = sample(sound, from + frame * FRAME + i);
                energy[frame] += sample * sample;
            }
        }
        long sum = 0;
        for (int frame = 0; frame < QUIET_FRAMES; frame++) {
            sum += energy[frame];
        }
        long least = sum;
        int first = 0;
        for (int next = QUIET_FRAMES; next < energy.length; next++) {
            sum += energy[next] - energy[next - QUIET_FRAMES];
            if (sum < least) {
                least = sum;
                first = next - QUIET_FRAMES + 1;
            }
        }
        return from + (first + QUIET_FRAMES / 2) * FRAME;
    }

    /** A sample of 16-bit signed little-endian sound. */
    static short sample(byte[] sound, int index) {
        return (short) ((sound[index * BYTES] & 0xff) | sound[index * BYTES + 1] << 8);
    }

    /** Whether the model is sure enough that it heard words: by the average probability of its symbols. */
    static boolean isSpeech(float[] logProbabilities) {
        double sum = 0;
        for (float logProbability : logProbabilities) {
            sum += Math.exp(logProbability);
        }
        return logProbabilities.length > 0 && sum / logProbabilities.length > SURE;
    }
}
