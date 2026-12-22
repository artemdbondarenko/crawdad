package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The engine and the model of the recognizer: what they are, and whether they are in {@code speech/<version>} of
 * the data directory. The version changes together with the list, so files of an older Crawdad count as not
 * installed.
 */
public final class SpeechFiles {

    /**
     * What this version of Crawdad needs. To update the engine or the model, change the addresses, the sizes and the
     * checksums here, the version, and the license texts in {@code speech/licenses} of the resources.
     */
    static final FileSet CURRENT = new FileSet("1", List.of(
            new Archive("the engine sherpa-onnx 2.0.4 (Apache-2.0) with onnxruntime 1.28.2 (MIT), parts of which have"
                    + " licenses of their own, such as Eigen (MPL-2.0)",
                    URI.create("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/"
                            + "sherpa-onnx-v2.0.4-linux-x64-shared-no-tts-lib.tar.bz2"),
                    10_496_079, "dcf27991f0c4becbc631087df6bb7459ebd9a87cbf7d92d5fbd4c77a7ba61293",
                    List.of(
                            new InstalledFile("libonnxruntime.so", 27_026_609,
                                    "4b3607aebd1784b26b6f9b20e4bd974c7ab8287043e4d095cb7d2cb40b5e566e"),
                            new InstalledFile("libsherpa-onnx-c-api.so", 7_299_880,
                                    "a01f09f095921f3c920d4ab9034d91a8517970741eac6e818fbb8385ce921a3f"))),
            new Archive("the model GigaAM-v4 (MIT)",
                    URI.create("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
                            + "sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28.tar.bz2"),
                    166_999_918, "e4221f872c942dd8b552df3c855eb7a7a01ab11893a0aceae7578bef2b5b2b23",
                    List.of(
                            new InstalledFile("encoder.int8.onnx", 240_077_125,
                                    "fb46dc31e87e4984dae9a2505dceb2cb9bf7b45dc12992dd09425dc0a773ce9d"),
                            new InstalledFile("decoder.onnx", 4_600_143,
                                    "af4b2b18119edd8886f7f1707e425fdf6d33b04fecee10694946c097b75073d2"),
                            new InstalledFile("joiner.onnx", 2_712_927,
                                    "5dd00da87105cefba92ee239a04d6e1fdb8b22c3e8240223aa435da732828aee"),
                            new InstalledFile("tokens.txt", 9_982,
                                    "4af4f59269ff664ea6a55838b12fa0cb5e07bd5e019202b4d38b3fbc9275e923"),
                            // The license of the model.
                            new InstalledFile("LICENSE", 1_061,
                                    "d02ed0afc408cb4ed5eb34b233096ad8c3db8b6751cd9385276a6725dbf92925")))));

    /** A file kept from an archive, under the name it has there; the folders of the archive are left out. */
    record InstalledFile(String name, long size, String sha256) {}

    /**
     * An archive {@code .tar.bz2} to download, and what is kept from it.
     *
     * @param contents what it is and under which licenses, for the owner
     */
    record Archive(String contents, URI address, long size, String sha256, List<InstalledFile> files) {}

    /** Everything the recognizer needs, installed as a whole. */
    record FileSet(String version, List<Archive> archives) {

        Stream<InstalledFile> files() {
            return archives.stream().flatMap(archive -> archive.files().stream());
        }
    }

    private final Path root;
    private final FileSet set;

    /** The files under {@code dataDirectory}, the folder {@code crawdad} with everything the service keeps. */
    public SpeechFiles(Path dataDirectory) {
        this(dataDirectory, CURRENT);
    }

    SpeechFiles(Path dataDirectory, FileSet set) {
        this.root = Objects.requireNonNull(dataDirectory, "dataDirectory").toAbsolutePath().resolve(DataDirectory.SPEECH);
        this.set = Objects.requireNonNull(set, "set");
    }

    /** Whether the engine is offered for this system ({@code SPEECH-19}). */
    public static boolean supported() {
        return supported(System.getProperty("os.name"), System.getProperty("os.arch"));
    }

    static boolean supported(String system, String architecture) {
        return "Linux".equals(system) && ("amd64".equals(architecture) || "x86_64".equals(architecture));
    }

    /** The folder of all versions. */
    Path root() {
        return root;
    }

    FileSet set() {
        return set;
    }

    /** The folder of the version this Crawdad needs; its path is absolute. */
    public Path folder() {
        return root.resolve(set.version());
    }

    /**
     * Whether every file is there and has its size. Quick enough for each request; that the files are the right ones
     * is what {@link #firstDamaged()} tells.
     */
    public boolean installed() {
        return set.files().allMatch(this::hasItsSize);
    }

    /** The name of the first file that is missing or does not match its SHA-256; reads all of them. */
    public Optional<String> firstDamaged() throws IOException {
        for (InstalledFile file : set.files().toList()) {
            if (!hasItsSize(file) || !sha256(folder().resolve(file.name())).equals(file.sha256())) {
                return Optional.of(file.name());
            }
        }
        return Optional.empty();
    }

    private boolean hasItsSize(InstalledFile file) {
        Path path = folder().resolve(file.name());
        try {
            return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == file.size();
        } catch (IOException e) {
            // Gone between the two questions.
            return false;
        }
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform has SHA-256", e);
        }
    }
}
