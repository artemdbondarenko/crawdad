package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.speech.Frames.Frame;
import io.github.artemdbondarenko.crawdad.service.speech.Frames.Type;
import java.io.IOException;
import java.io.PrintStream;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Plays the process of the recognizer, without an engine. Its argument says how it starts; the "sound" of a recording
 * says what it does with it, see {@link #answer}.
 */
final class StandInRecognizer {

    private static final PrintStream OUT = System.out;
    private static final BlockingQueue<Frame> INPUT = new LinkedBlockingQueue<>();

    private StandInRecognizer() {}

    public static void main(String[] arguments) throws Exception {
        switch (arguments[0]) {
            case "ready" -> {
                send(Frame.of(Type.VERSION, Frames.NO_RECORDING, String.valueOf(Frames.VERSION)));
                send(Frame.of(Type.READY, Frames.NO_RECORDING, ""));
            }
            case "damaged" -> {
                send(Frame.of(Type.VERSION, Frames.NO_RECORDING, String.valueOf(Frames.VERSION)));
                send(Frame.of(Type.DAMAGED, Frames.NO_RECORDING, "encoder.int8.onnx"));
                return;
            }
            case "other-version" -> {
                send(Frame.of(Type.VERSION, Frames.NO_RECORDING, "0"));
                send(Frame.of(Type.READY, Frames.NO_RECORDING, ""));
            }
            case "not-ready" -> {
                send(Frame.of(Type.VERSION, Frames.NO_RECORDING, String.valueOf(Frames.VERSION)));
                send(Frame.of(Type.TEXT, Frames.NO_RECORDING, ""));
            }
            case "silent" -> { }
            default -> {
                return;
            }
        }
        Thread.ofPlatform().start(StandInRecognizer::read);
        while (true) {
            Frame frame = INPUT.take();
            if (frame.type() == Type.RECOGNIZE) {
                answer(frame);
            }
        }
    }

    /** Reads in a thread of its own, so that a cancelling is seen during the work; ends with the service. */
    private static void read() {
        try {
            while (true) {
                INPUT.add(Frames.read(System.in));
            }
        } catch (IOException e) {
            Runtime.getRuntime().halt(0);
        }
    }

    private static void answer(Frame recording) throws InterruptedException {
        long number = recording.number();
        // A request with sound must have an even length, so a word may have a space after it.
        switch (recording.text().strip()) {
            case "pid" -> send(Frame.of(Type.TEXT, number, String.valueOf(ProcessHandle.current().pid())));
            case "crash" -> Runtime.getRuntime().halt(1);
            case "hang" -> Thread.sleep(Long.MAX_VALUE);
            case "garbage" -> {
                OUT.print("What an engine prints on its own");
                OUT.flush();
            }
            case "wrong-type" -> send(Frame.of(Type.READY, number, ""));
            case "late-answer" -> {
                send(Frame.of(Type.TEXT, number - 1, "text of another recording"));
                send(Frame.of(Type.TEXT, number, "own text"));
            }
            // Works until it is cancelled, then says so.
            case "until-cancelled" -> {
                Frame next = INPUT.take();
                while (next.type() != Type.CANCEL || next.number() != number) {
                    next = INPUT.take();
                }
                send(new Frame(Type.CANCELLED, number, new byte[0]));
            }
            default -> send(Frame.of(Type.TEXT, number, recording.content().length + " bytes"));
        }
    }

    private static void send(Frame frame) {
        try {
            Frames.write(OUT, frame);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
