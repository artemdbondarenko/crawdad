package io.github.artemdbondarenko.crawdad.service.speech;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import io.github.artemdbondarenko.crawdad.service.speech.Pieces.Piece;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.FileSet;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The real process of the recognizer with an engine that prints from C, as sherpa-onnx does, to the standard output
 * and the error output. Its text is what Linux says about the process.
 */
final class NoisyRecognizer implements Engine {

    private static final MethodHandle WRITE = Linker.nativeLinker().downcallHandle(
            Linker.nativeLinker().defaultLookup().find("write").orElseThrow(),
            FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG));

    private NoisyRecognizer() {}

    public static void main(String[] arguments) throws Exception {
        RecognizerMain.run(new SpeechFiles(Path.of(""), new FileSet("1", List.of())), folder -> new NoisyRecognizer());
    }

    private static void print(int descriptor) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment text = arena.allocateFrom("What an engine prints on its own\n");
            long written = (long) WRITE.invokeExact(descriptor, text, text.byteSize());
            if (written != text.byteSize()) {
                throw new IllegalStateException("The engine must be able to print");
            }
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public Heard hear(byte[] sound, Piece piece) {
        print(1);
        print(2);
        if (piece.length() == Pieces.SHORTEST) {
            sleep();
        }
        return new Heard("nice " + nice() + ", dumps " + (canBeDumped() ? "allowed" : "forbidden"), new float[] {0});
    }

    private static void sleep() {
        try {
            Thread.sleep(Long.MAX_VALUE);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String nice() {
        try {
            String stat = Files.readString(Path.of("/proc/thread-self/stat"));
            // The name in brackets may hold spaces; the priority is the 17th field after it.
            return stat.substring(stat.lastIndexOf(')') + 2).split(" ")[16];
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code PR_GET_DUMPABLE}. */
    private static boolean canBeDumped() {
        MethodHandle prctl = Linker.nativeLinker().downcallHandle(
                Linker.nativeLinker().defaultLookup().find("prctl").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, JAVA_INT), Linker.Option.firstVariadicArg(1));
        try {
            return (int) prctl.invokeExact(3) != 0;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {}
}
