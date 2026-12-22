package io.github.artemdbondarenko.crawdad.service.speech;

/**
 * Where the fields are that Crawdad uses in the C structures of sherpa-onnx, in bytes. They hold for version 2.0.4 on
 * x86-64 only: when {@link SpeechFiles#CURRENT} gets another engine, compute them again with {@code offsetof} from
 * {@code c-api.h} of that version, and run {@code RealSpeechTest}.
 */
final class SherpaLayout {

    /** {@code SherpaOnnxOfflineRecognizerConfig}; what is left zero means the default of the engine. */
    static final long CONFIG_SIZE = 640;
    static final long ENCODER = 8;
    static final long DECODER = 16;
    static final long JOINER = 24;
    static final long TOKENS = 104;
    static final long NUM_THREADS = 112;
    static final long PROVIDER = 120;
    static final long MODEL_TYPE = 128;
    static final long DECODING_METHOD = 544;
    static final long BLANK_PENALTY = 592;

    /** {@code SherpaOnnxOfflineRecognizerResult}. */
    static final long RESULT_SIZE = 128;
    static final long TEXT = 0;
    static final long COUNT = 16;
    static final long LOG_PROBABILITIES = 80;

    private SherpaLayout() {}
}
