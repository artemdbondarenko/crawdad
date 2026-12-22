package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecognizerCommandTest {

    @TempDir
    Path data;

    @Test
    @Tag("SPEECH-11")
    @Tag("SPEECH-15")
    void runsTheJavaOfTheServiceWithFullPathsAndWithoutCrashFiles() {
        String classPath = "app.jar" + File.pathSeparator + "/opt/lib.jar";

        List<String> command = RecognizerCommand.of("/opt/java", classPath, Probe.class, data, "one", "two").command();

        assertThat(command).startsWith("/opt/java/bin/java").endsWith(Probe.class.getName(), "one", "two")
                .contains("-Xmx64m", "-XX:-CreateCoredumpOnCrash", "-XX:+SuppressFatalErrorMessage",
                        "--enable-native-access=ALL-UNNAMED")
                .containsSequence("-cp", Path.of("app.jar").toAbsolutePath() + File.pathSeparator + "/opt/lib.jar");
        assertThat(RecognizerCommand.of(Probe.class, data).command().getFirst())
                .isEqualTo(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    }

    @Test
    @Tag("SPEECH-15")
    void runsInTheDataDirectoryWithNothingOfTheEnvironmentAndThrowsAwayWhatItPrints() {
        ProcessBuilder builder = RecognizerCommand.of(Probe.class, data);

        assertThat(builder.directory()).isEqualTo(data.toFile());
        assertThat(builder.environment()).containsOnlyKeys("LC_ALL");
        assertThat(builder.redirectError()).isEqualTo(Redirect.DISCARD);
        assertThat(builder.redirectOutput()).isEqualTo(Redirect.PIPE);
    }

    /** The folder has a name that is not ASCII on purpose: a home folder may have one. */
    @Test
    @Tag("SPEECH-15")
    void theProcessOpensAPathThatIsNotAscii() throws Exception {
        Path folder = Files.createDirectory(data.resolve("caf\u00e9"));
        Files.writeString(folder.resolve("file"), "found");

        Process process = RecognizerCommand.of(Probe.class, folder, folder.resolve("file").toString()).start();

        assertThat(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("found");
        assertThat(process.waitFor()).isZero();
    }

    /** Run in another JVM: prints the file given. */
    static final class Probe {

        public static void main(String[] arguments) throws IOException {
            System.out.print(Files.readString(Path.of(arguments[0])));
        }
    }
}
