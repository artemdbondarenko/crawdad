package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.artemdbondarenko.crawdad.service.speech.Engine.Heard;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Frame;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Type;
import io.github.artemdbondarenko.crawdad.service.speech.Pieces.Piece;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException.Kind;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.Archive;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.FileSet;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.InstalledFile;
import java.io.EOFException;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The process of the recognizer without its engine; {@link RealSpeechTest} has one. */
@Timeout(60)
class RecognizerMainTest {

    private static final int RATE = Pieces.RATE;
    private static final float[] SURE = {0, 0};
    private static final float[] UNSURE = {-3, -3};

    @TempDir
    Path data;

    private final PipedOutputStream requests = new PipedOutputStream();
    private final PipedInputStream answers = new PipedInputStream(1 << 16);
    private final CountDownLatch ended = new CountDownLatch(1);

    /** An engine for {@link #serve}; the length of a piece tells the test which one it is. */
    @FunctionalInterface
    private interface Hearing {
        Heard hear(Piece piece) throws Exception;
    }

    private static Engine engine(Hearing hearing) {
        return new Engine() {
            @Override
            public Heard hear(byte[] sound, Piece piece) {
                try {
                    return hearing.hear(piece);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }

            @Override
            public void close() {}
        };
    }

    private void serve(SpeechFiles files, Engine.Loader loader) throws IOException {
        PipedInputStream input = new PipedInputStream(requests, 1 << 20);
        PipedOutputStream output = new PipedOutputStream(answers);
        Thread.ofPlatform().daemon().start(() -> {
            try (output) {
                RecognizerMain.serve(input, output, files, loader, ended::countDown);
            } catch (IOException | InterruptedException e) {
                // The answers end.
            }
        });
        assertThat(Frames.read(answers).text()).isEqualTo(String.valueOf(Frames.VERSION));
    }

    private void serve(Hearing hearing) throws IOException {
        serve(new SpeechFiles(data, new FileSet("1", List.of())), folder -> engine(hearing));
        assertThat(Frames.read(answers).type()).isEqualTo(Type.READY);
    }

    private void recognize(long number, int seconds) throws IOException {
        Frames.write(requests, new Frame(Type.RECOGNIZE, number, new byte[seconds * RATE * 2]));
    }

    private RecognizerProcess process(Class<?> mainClass) {
        return new RecognizerProcess(() -> RecognizerCommand.of(mainClass, data).start(),
                RecognizerProcess.Limits.DEFAULT);
    }

    @Test
    @Tag("SPEECH-14")
    void theTextsOfThePiecesAreJoinedAndWhatIsNotSureIsLeftOut() throws Exception {
        String[] texts = {" First. ", "Okay.", " ", "Second."};
        float[][] sure = {SURE, UNSURE, SURE, SURE};
        int[] piece = {0};
        serve(heard -> new Heard(texts[piece[0]], sure[piece[0]++]));

        recognize(7, 60);
        Frame answer = Frames.read(answers);

        assertThat(answer.type()).isEqualTo(Type.TEXT);
        assertThat(answer.number()).isEqualTo(7);
        assertThat(answer.text()).isEqualTo("First. Second.");
        assertThat(piece[0]).isEqualTo(4);
    }

    @Test
    @Tag("SPEECH-14")
    void aRecordingWithoutSpeechHasAnEmptyText() throws Exception {
        serve(piece -> new Heard("Okay.", UNSURE));

        recognize(1, 1);
        assertThat(Frames.read(answers).text()).isEmpty();
        recognize(2, 0);
        Frame answer = Frames.read(answers);
        assertThat(answer.type()).isEqualTo(Type.TEXT);
        assertThat(answer.number()).isEqualTo(2);
        assertThat(answer.text()).isEmpty();
    }

    @Test
    @Tag("SPEECH-13")
    void aPieceTooShortForAWordIsNotGivenToTheEngine() throws Exception {
        serve(piece -> new Heard("Text.", SURE));

        Frames.write(requests, new Frame(Type.RECOGNIZE, 1, new byte[2 * Pieces.SHORTEST - 2]));
        assertThat(Frames.read(answers).text()).isEmpty();
        Frames.write(requests, new Frame(Type.RECOGNIZE, 2, new byte[2 * Pieces.SHORTEST]));
        assertThat(Frames.read(answers).text()).isEqualTo("Text.");
    }

    @Test
    @Tag("SPEECH-7")
    void aCancelledRecordingIsDroppedAfterThePieceInWork() throws Exception {
        CountDownLatch working = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        int[] pieces = {0};
        serve(piece -> {
            pieces[0]++;
            working.countDown();
            goOn.await();
            // The cancelling is read by another thread.
            Thread.sleep(300);
            return new Heard("Text.", SURE);
        });

        recognize(1, 80);
        working.await();
        Frames.write(requests, new Frame(Type.CANCEL, 1, new byte[0]));
        goOn.countDown();

        Frame dropped = Frames.read(answers);
        assertThat(dropped.type()).isEqualTo(Type.CANCELLED);
        assertThat(dropped.number()).isEqualTo(1);
        assertThat(pieces[0]).isEqualTo(1);
        // A late cancelling of an answered recording does not touch the next one.
        Frames.write(requests, new Frame(Type.CANCEL, 1, new byte[0]));
        recognize(2, 1);
        assertThat(Frames.read(answers).text()).isEqualTo("Text.");
    }

    @Test
    @Tag("SPEECH-11")
    void theEndOfTheRequestsEndsTheProcessInTheMiddleOfTheWork() throws Exception {
        CountDownLatch working = new CountDownLatch(1);
        serve(piece -> {
            working.countDown();
            Thread.sleep(Long.MAX_VALUE);
            return null;
        });
        recognize(1, 1);
        working.await();

        requests.close();

        assertThat(ended.await(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @Tag("SPEECH-18")
    void aDamagedFileIsNamedAndTheEngineIsNotLoaded() throws Exception {
        SpeechFiles files = new SpeechFiles(data, new FileSet("1", List.of(
                new Archive("an archive", URI.create("https://example.com/engine"), 1, "", List.of(
                        new InstalledFile("engine.so", 6,
                                HexFormat.of().formatHex(SpeechFiles.sha256().digest("engine".getBytes()))))))));
        Files.createDirectories(files.folder());
        Files.writeString(files.folder().resolve("engine.so"), "enginE");
        boolean[] loaded = {false};

        serve(files, folder -> {
            loaded[0] = true;
            throw new IOException("must not be loaded");
        });

        Frame state = Frames.read(answers);
        assertThat(state.type()).isEqualTo(Type.DAMAGED);
        assertThat(state.text()).isEqualTo("engine.so");
        EOFException end = catchThrowableOfType(EOFException.class, () -> Frames.read(answers));
        assertThat(end).isNotNull();
        assertThat(loaded[0]).isFalse();
    }

    @Test
    @Tag("SPEECH-18")
    void theRealProcessSaysThatNothingIsInstalled() {
        try (RecognizerProcess recognizer = process(RecognizerMain.class)) {
            ExecutionException failure = catchThrowableOfType(ExecutionException.class,
                    () -> recognizer.recognize(new byte[2]).get(30, TimeUnit.SECONDS));

            RecognizerException reason = (RecognizerException) failure.getCause();
            assertThat(reason.kind()).isEqualTo(Kind.NOT_INSTALLED);
            assertThat(reason.damagedFile()).contains("libonnxruntime.so");
        }
    }

    @Test
    @Tag("SPEECH-15")
    void whatTheEnginePrintsIsThrownAwayAndTheProcessIsGuarded() throws Exception {
        try (RecognizerProcess recognizer = process(NoisyRecognizer.class)) {
            CompletableFuture<String> first = recognizer.recognize(new byte[RATE]);
            CompletableFuture<String> second = recognizer.recognize(new byte[RATE]);

            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo("nice 10, dumps forbidden");
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo("nice 10, dumps forbidden");
        }
    }

    @Test
    @Tag("SPEECH-11")
    void theProcessEndsWhenItsInputDoesAlsoWhileTheEngineWorks() throws Exception {
        Process process = RecognizerCommand.of(NoisyRecognizer.class, data).start();
        try {
            assertThat(Frames.read(process.getInputStream()).type()).isEqualTo(Type.VERSION);
            assertThat(Frames.read(process.getInputStream()).type()).isEqualTo(Type.READY);
            // The shortest piece makes this engine work without an end.
            Frames.write(process.getOutputStream(), new Frame(Type.RECOGNIZE, 1, new byte[2 * Pieces.SHORTEST]));

            process.getOutputStream().close();

            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    @Tag("SPEECH-15")
    void atMostHalfOfTheCoresAndFourAreUsed() {
        assertThat(List.of(1, 2, 4, 6, 8, 64).stream().map(RecognizerMain::threads)).containsExactly(1, 1, 2, 3, 4, 4);
    }
}
