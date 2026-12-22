package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.speech.Engine.Heard;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Frame;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Type;
import io.github.artemdbondarenko.crawdad.service.speech.Pieces.Piece;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The process of the recognizer: checks its files, loads the model and turns the recordings that come through its
 * standard input into text, one after another. {@link Frames} says how they talk. It ends with the service, whose end
 * closes the input.
 */
final class RecognizerMain {

    private RecognizerMain() {}

    /** The working folder is the data directory ({@link RecognizerCommand}). */
    public static void main(String[] arguments) throws Exception {
        run(new SpeechFiles(Path.of("")),
                folder -> new SherpaEngine(folder, threads(Runtime.getRuntime().availableProcessors())));
    }

    /** At most half of the cores and four ({@code SPEECH-15}). */
    static int threads(int cores) {
        return Math.clamp(cores / 2, 1, 4);
    }

    /** Guards the process and serves the standard streams. The order matters: the channel is opened first. */
    static void run(SpeechFiles files, Engine.Loader loader) throws Exception {
        try (OutputStream answers = new FileOutputStream("/proc/self/fd/1")) {
            ProcessGuard.throwOutputAway();
            ProcessGuard.forbidDumps();
            ProcessGuard.lowerPriority();
            serve(System.in, answers, files, loader, () -> Runtime.getRuntime().halt(0));
        }
    }

    /**
     * Answers the frames of {@code requests} until a failure, or until a file turns out to be damaged. When the
     * requests end, {@code end} is called from another thread, also in the middle of the work.
     */
    static void serve(InputStream requests, OutputStream answers, SpeechFiles files, Engine.Loader loader,
            Runnable end) throws IOException, InterruptedException {
        Inbox inbox = new Inbox(requests, end);
        Frames.write(answers, Frame.of(Type.VERSION, Frames.NO_RECORDING, String.valueOf(Frames.VERSION)));
        Optional<String> damaged = files.firstDamaged();
        if (damaged.isPresent()) {
            Frames.write(answers, Frame.of(Type.DAMAGED, Frames.NO_RECORDING, damaged.get()));
            return;
        }
        try (Engine engine = loader.load(files.folder())) {
            Frames.write(answers, Frame.of(Type.READY, Frames.NO_RECORDING, ""));
            while (true) {
                Frame recording = inbox.next();
                Frames.write(answers, answer(engine, recording, inbox));
            }
        }
    }

    private static Frame answer(Engine engine, Frame recording, Inbox inbox) {
        StringJoiner text = new StringJoiner(" ");
        for (Piece piece : Pieces.split(recording.content())) {
            if (inbox.isCancelled(recording.number())) {
                return Frame.of(Type.CANCELLED, recording.number(), "");
            }
            if (piece.length() < Pieces.SHORTEST) {
                continue;
            }
            Heard heard = engine.hear(recording.content(), piece);
            if (Pieces.isSpeech(heard.logProbabilities()) && !heard.text().isBlank()) {
                text.add(heard.text().strip());
            }
        }
        return Frame.of(Type.TEXT, recording.number(), text.toString());
    }

    /** Reads in a thread of its own, so that a cancelling or the end of the service is seen during the work. */
    private static final class Inbox {

        private final BlockingQueue<Frame> recordings = new LinkedBlockingQueue<>();

        /** The last one is enough: the service gives the next recording only after an answer. */
        private volatile long cancelled = Frames.NO_RECORDING;

        Inbox(InputStream requests, Runnable end) {
            Thread.ofPlatform().daemon().name("speech-requests").start(() -> {
                try {
                    while (true) {
                        Frame frame = Frames.read(requests);
                        if (frame.type() == Type.CANCEL) {
                            cancelled = frame.number();
                        } else {
                            recordings.add(frame);
                        }
                    }
                } catch (IOException e) {
                    end.run();
                }
            });
        }

        Frame next() throws InterruptedException {
            return recordings.take();
        }

        boolean isCancelled(long number) {
            return cancelled == number;
        }
    }
}
