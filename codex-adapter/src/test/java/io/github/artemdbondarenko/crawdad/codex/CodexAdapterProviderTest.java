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

    private final AdapterContext context = new AdapterContext() {
        @Override
        public Path workingDirectory() {
            return temp;
        }

        @Override
        public Path runtimeDirectory() {
            return temp.resolve("run");
        }
    };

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
    @Tag("CODEX-2")
    void codexRunsInAnEmptyFolderOfTheRuntimeDirectoryOpenToTheOwnerOnly() throws Exception {
        Path codex = codexIn(temp.resolve("bin"));
        Path folder = Files.createDirectories(temp.resolve("run/codex/kept"));
        Files.writeString(folder.resolve("left"), "from an earlier run");
        CodexAdapter adapter = CodexAdapterProvider.create(context, codex.getParent().toString());
        try {
            List<AgentEvent> events = new ArrayList<>();
            adapter.sendMessage(adapter.startSession("default").id(), "show-cwd", "default", events::add);

            assertThat(events).filteredOn(AgentEvent.Delta.class::isInstance).map(AgentEvent.Delta.class::cast)
                    .map(AgentEvent.Delta::text).containsExactly(temp.resolve("run/codex").toRealPath().toString());
            assertThat(temp.resolve("run/codex")).isEmptyDirectory();
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(temp.resolve("run/codex"))))
                    .isEqualTo("rwx------");
        } finally {
            adapter.close();
        }
    }

    @Test
    @Tag("CODEX-2")
    @Tag("ADAPTER-13")
    void aRuntimeDirectoryInsideARepositoryRefusesTheStart() throws Exception {
        Files.createDirectories(temp.resolve("repository/.git"));
        Path runtime = Files.createDirectories(temp.resolve("repository/run"));

        assertThatThrownBy(() -> CodexAdapterProvider.processDirectory(runtime))
                .isInstanceOf(AdapterStartException.class)
                .hasMessage("Codex CLI would start in " + runtime.resolve("codex") + ", which lies inside the"
                        + " repository " + temp.resolve("repository")
                        + "; set XDG_RUNTIME_DIR to a folder outside every repository");
        assertThat(runtime.resolve("codex")).doesNotExist();
    }

    @Test
    @Tag("CODEX-2")
    void aLinkLeftInTheFolderOfCodexIsRemovedNotFollowed() throws Exception {
        Path kept = Files.writeString(Files.createDirectories(temp.resolve("elsewhere")).resolve("kept"), "kept");
        Path folder = Files.createDirectories(temp.resolve("run/codex"));
        Files.createSymbolicLink(folder.resolve("link"), kept.getParent());

        assertThat(CodexAdapterProvider.processDirectory(temp.resolve("run"))).isEmptyDirectory();
        assertThat(kept).hasContent("kept");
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
