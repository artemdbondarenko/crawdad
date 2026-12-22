package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException.Kind;
import io.github.artemdbondarenko.crawdad.service.speech.RecognizerProcess.Launcher;
import io.github.artemdbondarenko.crawdad.service.speech.RecognizerProcess.Limits;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs the stand-in as a real child process. */
class RecognizerProcessTest {

    private static final Limits LONG = new Limits(Duration.ofSeconds(30), Duration.ofMinutes(5));

    @TempDir
    Path data;

    private final List<Process> started = new CopyOnWriteArrayList<>();
    private RecognizerProcess recognizer;

    @AfterEach
    void close() throws Exception {
        if (recognizer != null) {
            recognizer.close();
        }
        for (Process process : started) {
            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void use(String mode, Limits limits) {
        use(() -> RecognizerCommand.of(StandInRecognizer.class, data, mode).start(), limits);
    }

    private void use(Launcher launcher, Limits limits) {
        recognizer = new RecognizerProcess(() -> {
            Process process = launcher.start();
            started.add(process);
            return process;
        }, limits);
    }

    private CompletableFuture<String> recognize(String sound) {
        return recognizer.recognize(sound.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(CompletableFuture<String> recognized) throws Exception {
        return recognized.get(20, TimeUnit.SECONDS);
    }

    private static RecognizerException failure(CompletableFuture<String> recognized) {
        ExecutionException failure = catchThrowableOfType(ExecutionException.class, () -> text(recognized));
        assertThat(failure).hasCauseInstanceOf(RecognizerException.class);
        return (RecognizerException) failure.getCause();
    }

    private void awaitEnd(Process process) throws InterruptedException {
        assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @Tag("SPEECH-11")
    void oneProcessRecognizesOneRecordingAfterAnother() throws Exception {
        use("ready", LONG);

        CompletableFuture<String> first = recognize("pid");
        CompletableFuture<String> second = recognizer.recognize(new byte[Frames.MAX_CONTENT]);
        CompletableFuture<String> third = recognize("pid");

        assertThat(text(second)).isEqualTo(Frames.MAX_CONTENT + " bytes");
        assertThat(text(first)).isEqualTo(text(third)).isEqualTo(String.valueOf(started.getFirst().pid()));
        assertThat(started).hasSize(1);
    }

    @Test
    @Tag("SPEECH-2")
    void preparingStartsTheProcessTheRecordingThenUses() throws Exception {
        use("ready", LONG);

        recognizer.prepare();
        recognizer.prepare();

        assertThat(text(recognize("pid"))).isEqualTo(String.valueOf(started.getFirst().pid()));
        assertThat(started).hasSize(1);
    }

    @Test
    @Tag("SPEECH-12")
    void anAnswerWithAnotherNumberIsDropped() throws Exception {
        use("ready", LONG);

        assertThat(text(recognize("late-answer"))).isEqualTo("own text");
    }

    @Test
    @Tag("SPEECH-13")
    void afterAFailureTheNextRecordingStartsANewProcess() throws Exception {
        use("ready", LONG);

        for (String failing : List.of("crash", "garbage", "wrong-type")) {
            int before = started.size();
            RecognizerException failure = failure(recognize(failing));

            assertThat(failure.kind()).isEqualTo(Kind.ENDED);
            assertThat(failure.damagedFile()).isEmpty();
            awaitEnd(started.getLast());
            assertThat(text(recognize("again"))).isEqualTo("5 bytes");
            assertThat(started.size()).isGreaterThan(before);
        }
    }

    @Test
    @Tag("SPEECH-13")
    void aRecordingThatTakesTooLongIsGivenUpAndItsProcessStopped() throws Exception {
        use("ready", new Limits(Duration.ofSeconds(3), Duration.ofMinutes(5)));

        assertThat(failure(recognize("hang")).kind()).isEqualTo(Kind.TIME_LIMIT);

        awaitEnd(started.getFirst());
        assertThat(text(recognize("again"))).isEqualTo("5 bytes");
        assertThat(started).hasSize(2);
    }

    @Test
    @Tag("SPEECH-13")
    void theTimeLimitGrowsWithTheLengthOfTheRecording() throws Exception {
        use("silent", new Limits(Duration.ofMillis(200), Duration.ofMinutes(5)));
        long begun = System.nanoTime();

        // One second of sound.
        assertThat(failure(recognizer.recognize(new byte[32_000])).kind()).isEqualTo(Kind.TIME_LIMIT);

        assertThat(Duration.ofNanos(System.nanoTime() - begun)).isGreaterThanOrEqualTo(Duration.ofMillis(1200));
    }

    @Test
    @Tag("SPEECH-7")
    void cancellingEndsTheWorkAndKeepsTheProcess() throws Exception {
        use("ready", LONG);
        CompletableFuture<String> working = recognize("until-cancelled");
        CompletableFuture<String> waiting = recognize("crash");
        CompletableFuture<String> next = recognize("pid");

        waiting.cancel(false);
        working.cancel(false);

        // The one that waited was never given to the process, which would have ended.
        assertThat(text(next)).isEqualTo(String.valueOf(started.getFirst().pid()));
        assertThat(started).hasSize(1);
    }

    @Test
    @Tag("SPEECH-7")
    void cancellingWhileTheProcessWorksEndsTheWork() throws Exception {
        use("ready", LONG);
        String pid = text(recognize("pid"));
        CompletableFuture<String> working = recognize("until-cancelled");
        // Long enough for the process to have it.
        Thread.sleep(300);

        working.cancel(false);

        assertThat(text(recognize("pid"))).isEqualTo(pid);
    }

    @Test
    @Tag("SPEECH-13")
    void aProcessWithNothingToDoIsStopped() throws Exception {
        use("ready", new Limits(Duration.ofSeconds(30), Duration.ofMillis(300)));

        assertThat(text(recognize("again"))).isEqualTo("5 bytes");
        awaitEnd(started.getFirst());

        assertThat(text(recognize("again"))).isEqualTo("5 bytes");
        recognizer.prepare();
        awaitEnd(started.getLast());
    }

    @Test
    @Tag("SPEECH-18")
    void aDamagedFileIsNamedAndCountsAsNotInstalled() {
        use("damaged", LONG);

        RecognizerException failure = failure(recognize("sound"));

        assertThat(failure.kind()).isEqualTo(Kind.NOT_INSTALLED);
        assertThat(failure.damagedFile()).contains("encoder.int8.onnx");
        assertThat(failure).hasMessage("a file of the recognizer is missing or damaged: encoder.int8.onnx");
    }

    @Test
    @Tag("SPEECH-12")
    void aProcessOfAnotherVersionOrOneThatDoesNotGetReadyIsNotUsed() {
        for (String mode : List.of("other-version", "not-ready", "ends-at-once")) {
            use(mode, LONG);
            assertThat(failure(recognize("sound")).kind()).as(mode).isEqualTo(Kind.NOT_STARTED);
            recognizer.close();
        }
    }

    @Test
    @Tag("SPEECH-13")
    void aProcessThatCannotBeStartedIsAFailureOfTheRecordingOnly() {
        use(() -> {
            throw new IOException("no such program");
        }, LONG);

        recognizer.prepare();

        assertThat(failure(recognize("sound")).kind()).isEqualTo(Kind.NOT_STARTED);
    }

    @Test
    @Tag("SPEECH-11")
    void closingStopsTheProcessAndFailsWhatIsNotFinished() throws Exception {
        use("ready", LONG);
        assertThat(text(recognize("again"))).isEqualTo("5 bytes");
        CompletableFuture<String> working = recognize("hang");
        CompletableFuture<String> waiting = recognize("again");

        recognizer.close();

        awaitEnd(started.getFirst());
        assertThat(failure(working).kind()).isEqualTo(Kind.ENDED);
        assertThat(failure(waiting).kind()).isEqualTo(Kind.ENDED);
        assertThat(failure(recognize("again")).kind()).isEqualTo(Kind.ENDED);
        recognizer.prepare();
        recognizer.close();
        assertThat(started).hasSize(1);
    }
}
