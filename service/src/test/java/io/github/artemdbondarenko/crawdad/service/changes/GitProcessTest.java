package io.github.artemdbondarenko.crawdad.service.changes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIOException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The limits of a process; a shell plays git, since git cannot be asked to waste anything. */
@Tag("CHG-9")
@Timeout(30)
class GitProcessTest {

    private static final Path SHELL = Path.of("/bin/sh");

    @TempDir
    Path folder;

    private byte[] run(GitProcess process, String script) throws IOException {
        return process.run(folder, Map.of(), new byte[0], "-c", script);
    }

    private static Deadline seconds(int seconds) {
        return Deadline.in(Duration.ofSeconds(seconds));
    }

    @Test
    void theEnvironmentHasNothingOfTheService() throws IOException {
        String environment = RawText.of(run(new GitProcess(SHELL, seconds(10)), "/usr/bin/env"));
        assertThat(environment).contains("GIT_NO_LAZY_FETCH=1", "HOME=/nonexistent").doesNotContain("USER=",
                System.getProperty("user.home"));
    }

    @Test
    void theMemoryIsLimited() throws IOException {
        // The shell keeps what it is given in its memory.
        String script = "x=$(/usr/bin/head -c 60000000 /dev/zero | /usr/bin/tr '\\0' a); echo ${#x}";
        assertThat(RawText.of(run(new GitProcess(SHELL, seconds(20)), script))).isEqualTo("60000000\n");
        GitProcess small = new GitProcess(SHELL, seconds(20), 32L * 1024 * 1024, GitProcess.OUTPUT);
        assertThatIOException().isThrownBy(() -> run(small, script));
    }

    @Test
    void theOutputOfAllCallsTogetherIsLimited() throws IOException {
        GitProcess process = new GitProcess(SHELL, seconds(20), GitProcess.MEMORY, 1_000);
        String script = "/usr/bin/head -c 600 /dev/zero";
        assertThat(run(process, script)).hasSize(600);
        assertThatIOException().isThrownBy(() -> run(process, script)).withMessage("git printed too much");
        assertThatIOException().isThrownBy(() -> run(new GitProcess(SHELL, seconds(20), GitProcess.MEMORY, 1_000),
                "exec /usr/bin/cat /dev/zero"));
    }

    @Test
    void aProcessEndsWithItsTime() {
        assertThatExceptionOfType(Deadline.TooSlowException.class)
                .isThrownBy(() -> run(new GitProcess(SHELL, seconds(1)), "exec /usr/bin/sleep 20"));
        assertThatExceptionOfType(Deadline.TooSlowException.class)
                .isThrownBy(() -> run(new GitProcess(SHELL, seconds(0)), "exit 0"));
    }

    @ParameterizedTest
    @CsvSource({"git version 2.45.0, true", "git version 2.55.0.windows.1, true", "git version 3.0, true",
        "git version 2.44.4, false", "git version 1.99.1, false", "something, false"})
    @Tag("CHG-3")
    void anOldGitIsNotTaken(String version, boolean enough) {
        assertThat(GitProgram.isNewEnough(version + "\n")).isEqualTo(enough);
    }
}
