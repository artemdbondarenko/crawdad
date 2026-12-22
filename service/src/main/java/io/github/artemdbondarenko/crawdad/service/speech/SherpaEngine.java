package io.github.artemdbondarenko.crawdad.service.speech;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;

import io.github.artemdbondarenko.crawdad.service.speech.Pieces.Piece;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

/**
 * sherpa-onnx with GigaAM-v4, called through its C functions. CI has neither, so nothing of this class runs there:
 * whatever can be decided without the engine belongs elsewhere.
 */
final class SherpaEngine implements Engine {

    /** Without it the model silently skips unclear words; from 2.5 on it makes words up. */
    private static final float BLANK_PENALTY = 1.5f;

    private final Arena arena = Arena.ofConfined();
    private final MethodHandle createStream;
    private final MethodHandle acceptWaveform;
    private final MethodHandle decode;
    private final MethodHandle result;
    private final MethodHandle destroyResult;
    private final MethodHandle destroyStream;
    private final MethodHandle destroyRecognizer;
    private final MemorySegment recognizer;

    SherpaEngine(Path folder, int threads) throws IOException {
        // First, by its full path: the second library needs it and would look for it by name.
        SymbolLookup.libraryLookup(folder.resolve("libonnxruntime.so"), arena);
        SymbolLookup library = SymbolLookup.libraryLookup(folder.resolve("libsherpa-onnx-c-api.so"), arena);
        MethodHandle create = function(library, "SherpaOnnxCreateOfflineRecognizer",
                FunctionDescriptor.of(ADDRESS, ADDRESS));
        createStream = function(library, "SherpaOnnxCreateOfflineStream", FunctionDescriptor.of(ADDRESS, ADDRESS));
        acceptWaveform = function(library, "SherpaOnnxAcceptWaveformOffline",
                FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
        decode = function(library, "SherpaOnnxDecodeOfflineStream", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        result = function(library, "SherpaOnnxGetOfflineStreamResult", FunctionDescriptor.of(
                ADDRESS.withTargetLayout(MemoryLayout.sequenceLayout(SherpaLayout.RESULT_SIZE,
                        JAVA_BYTE)), ADDRESS));
        destroyResult = function(library, "SherpaOnnxDestroyOfflineRecognizerResult",
                FunctionDescriptor.ofVoid(ADDRESS));
        destroyStream = function(library, "SherpaOnnxDestroyOfflineStream", FunctionDescriptor.ofVoid(ADDRESS));
        destroyRecognizer = function(library, "SherpaOnnxDestroyOfflineRecognizer",
                FunctionDescriptor.ofVoid(ADDRESS));
        try (Arena once = Arena.ofConfined()) {
            recognizer = (MemorySegment) create.invokeExact(config(once, folder, threads));
        } catch (Throwable e) {
            throw failed(e);
        }
        if (recognizer.address() == 0) {
            throw new IOException("The engine did not take the model");
        }
    }

    private static MethodHandle function(SymbolLookup library, String name, FunctionDescriptor type)
            throws IOException {
        return Linker.nativeLinker().downcallHandle(
                library.find(name).orElseThrow(() -> new IOException("The engine has no " + name)), type);
    }

    private static MemorySegment config(Arena arena, Path folder, int threads) {
        MemorySegment config = arena.allocate(SherpaLayout.CONFIG_SIZE, 8);
        set(arena, config, SherpaLayout.ENCODER, folder.resolve("encoder.int8.onnx").toString());
        set(arena, config, SherpaLayout.DECODER, folder.resolve("decoder.onnx").toString());
        set(arena, config, SherpaLayout.JOINER, folder.resolve("joiner.onnx").toString());
        set(arena, config, SherpaLayout.TOKENS, folder.resolve("tokens.txt").toString());
        set(arena, config, SherpaLayout.PROVIDER, "cpu");
        set(arena, config, SherpaLayout.MODEL_TYPE, "nemo_transducer");
        set(arena, config, SherpaLayout.DECODING_METHOD, "greedy_search");
        config.set(JAVA_INT, SherpaLayout.NUM_THREADS, threads);
        config.set(JAVA_FLOAT, SherpaLayout.BLANK_PENALTY, BLANK_PENALTY);
        return config;
    }

    private static void set(Arena arena, MemorySegment config, long offset, String text) {
        config.set(ADDRESS, offset, arena.allocateFrom(text));
    }

    @Override
    public Heard hear(byte[] sound, Piece piece) {
        try (Arena once = Arena.ofConfined()) {
            MemorySegment samples = once.allocate(JAVA_FLOAT, piece.length());
            for (int i = 0; i < piece.length(); i++) {
                samples.setAtIndex(JAVA_FLOAT, i, Pieces.sample(sound, piece.from() + i) / 32768f);
            }
            MemorySegment stream = (MemorySegment) createStream.invokeExact(recognizer);
            try {
                acceptWaveform.invokeExact(stream, Pieces.RATE, samples, piece.length());
                decode.invokeExact(recognizer, stream);
                return heard(stream);
            } finally {
                destroyStream.invokeExact(stream);
            }
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    private Heard heard(MemorySegment stream) throws Throwable {
        MemorySegment heard = (MemorySegment) result.invokeExact(stream);
        try {
            int count = heard.get(JAVA_INT, SherpaLayout.COUNT);
            MemorySegment probabilities = heard.get(ADDRESS, SherpaLayout.LOG_PROBABILITIES);
            if (count > 0 && probabilities.address() == 0) {
                // Taking this for silence would hide that the engine is not the one the offsets are for.
                throw new IllegalStateException("The engine gave no probabilities");
            }
            return new Heard(
                    heard.get(ADDRESS, SherpaLayout.TEXT).reinterpret(Long.MAX_VALUE).getString(0),
                    count == 0 ? new float[0]
                            : probabilities.reinterpret(count * JAVA_FLOAT.byteSize()).toArray(JAVA_FLOAT));
        } finally {
            destroyResult.invokeExact(heard);
        }
    }

    @Override
    public void close() {
        try {
            destroyRecognizer.invokeExact(recognizer);
        } catch (Throwable e) {
            throw failed(e);
        }
        arena.close();
    }

    private static RuntimeException failed(Throwable e) {
        return e instanceof RuntimeException known ? known : new IllegalStateException("The engine failed", e);
    }
}
