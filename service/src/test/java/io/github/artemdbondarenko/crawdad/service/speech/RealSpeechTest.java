package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.speech.RecognizerProcess.Limits;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

/**
 * The real engine and model, installed in the data directory. CI has neither, so it runs only when
 * {@code CRAWDAD_REAL_SPEECH} names a folder of recordings: {@code <name>.wav} of 16000 samples a second, one channel,
 * 16 bit, each with {@code <name>.txt}, the words said in it.
 */
@EnabledIf("isWanted")
class RealSpeechTest {

    /** Words the model may get wrong; the names of tools are often misspelled. */
    private static final double WRONG_WORDS = 0.5;

    private RecognizerProcess recognizer;

    static boolean isWanted() {
        return System.getenv("CRAWDAD_REAL_SPEECH") != null;
    }

    @BeforeEach
    void start() {
        Path data = DataDirectory.fromEnvironmentQuietly().data();
        assertThat(new SpeechFiles(data).installed()).as("the recognizer is installed in %s", data).isTrue();
        recognizer = new RecognizerProcess(() -> RecognizerCommand.of(RecognizerMain.class, data).start(),
                Limits.DEFAULT);
    }

    @AfterEach
    void stop() {
        if (recognizer != null) {
            recognizer.close();
        }
    }

    private static List<Path> recordings() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getenv("CRAWDAD_REAL_SPEECH")))) {
            return files.filter(file -> file.toString().endsWith(".wav")).sorted().toList();
        }
    }

    private static byte[] sound(Path recording) throws Exception {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(recording.toFile())) {
            AudioFormat format = in.getFormat();
            assertThat(format.getSampleRate()).isEqualTo(16_000);
            assertThat(format.getFrameSize()).isEqualTo(2);
            assertThat(format.isBigEndian()).isFalse();
            return in.readAllBytes();
        }
    }

    private String text(byte[] sound) throws Exception {
        return recognizer.recognize(sound).get(5, TimeUnit.MINUTES);
    }

    private static List<String> words(String text) {
        return Stream.of(text.toLowerCase().split("[^\\p{L}\\p{N}]+")).filter(word -> !word.isEmpty()).toList();
    }

    /** How many words have to be changed, added or left out to get from one text to the other. */
    private static int wrongWords(List<String> said, List<String> heard) {
        int[] row = new int[heard.size() + 1];
        for (int j = 0; j < row.length; j++) {
            row[j] = j;
        }
        for (String word : said) {
            int diagonal = row[0]++;
            for (int j = 1; j < row.length; j++) {
                int changed = diagonal + (word.equals(heard.get(j - 1)) ? 0 : 1);
                diagonal = row[j];
                row[j] = Math.min(changed, Math.min(row[j], row[j - 1]) + 1);
            }
        }
        return row[heard.size()];
    }

    @Test
    @Tag("SPEECH-14")
    void theWordsOfTheRecordingsAreRecognized() throws Exception {
        List<Path> recordings = recordings();
        assertThat(recordings).isNotEmpty();
        List<String> failures = new ArrayList<>();
        for (Path recording : recordings) {
            String said = Files.readString(Path.of(recording.toString().replaceFirst("\\.wav$", ".txt")));
            byte[] sound = sound(recording);
            long begun = System.nanoTime();
            String heard = text(sound);
            int wrong = wrongWords(words(said), words(heard));
            String report = "%s: %d of %d words wrong, %d ms: %s".formatted(recording.getFileName(), wrong,
                    words(said).size(), (System.nanoTime() - begun) / 1_000_000, heard);
            System.out.println(report);
            if (wrong > words(said).size() * WRONG_WORDS) {
                failures.add(report);
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    @Tag("SPEECH-14")
    void silenceAndTheShortestSoundHaveNoText() throws Exception {
        assertThat(text(new byte[2 * 5 * 16_000])).isEmpty();
        assertThat(text(new byte[2])).isEmpty();
        assertThat(text(new byte[2 * Pieces.SHORTEST])).isEmpty();
        assertThat(text(new byte[0])).isEmpty();
    }

    @Test
    @Tag("SPEECH-13")
    void fiveMinutesAreRecognizedWithinTheLimit() throws Exception {
        ByteArrayOutputStream long5 = new ByteArrayOutputStream();
        List<Path> recordings = recordings();
        for (int i = 0; long5.size() < Frames.MAX_CONTENT; i++) {
            long5.write(sound(recordings.get(i % recordings.size())));
        }
        byte[] sound = Arrays.copyOf(long5.toByteArray(), Frames.MAX_CONTENT);
        long begun = System.nanoTime();

        assertThat(words(text(sound))).hasSizeGreaterThan(100);

        System.out.println("5 minutes: " + (System.nanoTime() - begun) / 1_000_000 + " ms");
    }
}
