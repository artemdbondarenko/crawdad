package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.AdapterApi;
import io.github.artemdbondarenko.crawdad.adapter.AdapterContext;
import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapterProvider;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CodexAdapterProviderTest {

    @TempDir
    Path temp;

    private final AdapterContext context = () -> temp;

    /** An executable {@code codex} in {@code folder} that runs {@link StandInCodex}. */
    private static Path codexIn(Path folder) throws IOException {
        Files.createDirectories(folder);
        String command = String.join(" ", CodexAdapterTest.standIn("ok").stream()
                .map(argument -> "'" + argument.replace("'", "'\\''") + "'").toList());
        Path codex = Files.writeString(folder.resolve("codex"), "#!/bin/sh\nexec " + command + " \"$@\"\n");
        Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
        return codex;
    }

    @Test
    @Tag("CODEX-2")
    void codexIsTheFirstExecutableOnThePath() throws IOException {
        Path notExecutable = Files.createDirectories(temp.resolve("a"));
        Files.writeString(notExecutable.resolve("codex"), "");
        Path first = codexIn(temp.resolve("b"));
        codexIn(temp.resolve("c"));

        String path = String.join(":", "", temp.resolve("missing").toString(), notExecutable.toString(),
                first.getParent().toString(), temp.resolve("c").toString());

        assertThat(CodexAdapterProvider.find(path)).contains(first);
    }

    @Test
    @Tag("CODEX-2")
    void anEmptyEntryOfThePathIsNotTheCurrentFolder() {
        assertThat(CodexAdapterProvider.find("")).isEmpty();
        assertThat(CodexAdapterProvider.find(":")).isEmpty();
        assertThat(CodexAdapterProvider.find(null)).isEmpty();
        assertThat(CodexAdapterProvider.find("\0")).isEmpty();
    }

    @Test
    @Tag("CODEX-3")
    void withoutCodexOnThePathTheAdapterRefusesToStart() {
        assertThatThrownBy(() -> CodexAdapterProvider.create(context, temp.toString()))
                .isInstanceOf(AdapterStartException.class).hasMessage(CodexAdapterProvider.NOT_INSTALLED)
                .hasMessageContaining("codex login --with-api-key");
    }

    @Test
    @Tag("CODEX-2")
    void theProviderStartsTheCodexOfThePath() throws Exception {
        Path codex = codexIn(temp.resolve("bin"));
        CodexAdapter adapter = CodexAdapterProvider.create(context, codex.getParent().toString());
        try {
            List<AgentEvent> events = new ArrayList<>();
            adapter.sendMessage(adapter.startSession("default").id(), "hello", "default", events::add);

            assertThat(events).hasSize(4).last().isInstanceOf(AgentEvent.End.class);
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-1")
    void theJarNamesItsProvider() {
        assertThat(ServiceLoader.load(AgentAdapterProvider.class).stream().map(ServiceLoader.Provider::type))
                .containsExactly(CodexAdapterProvider.class);
    }

    @Test
    @Tag("CODEX-1")
    void theJarIsBuiltForTheVersionOfTheAdapterContract() throws IOException {
        Properties build = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/codex-adapter-build.properties")) {
            build.load(in);
        }

        assertThat(build.getProperty("name")).isEqualTo("codex");
        assertThat(build.getProperty("api.version")).isEqualTo(AdapterApi.VERSION);
        assertThat(AdapterApi.isValidName(build.getProperty("name"))).isTrue();
    }
}
