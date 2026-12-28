package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What Codex reads by itself from a repository, listed without Codex ({@code CODEX-24}). */
@Tag("CODEX-24")
class RepositoryConfigurationTest {

    @TempDir
    Path temp;

    /** A repository with {@code .git}, and the working folder {@code app} inside it. */
    private Path repository;
    private Path working;

    @BeforeEach
    void repository() throws Exception {
        repository = Files.createDirectories(temp.toRealPath().resolve("repository"));
        Files.createDirectory(repository.resolve(".git"));
        working = Files.createDirectory(repository.resolve("app"));
    }

    private List<ConfigurationItem> list() throws RepositoryConfigurationException {
        return list(List.of());
    }

    private List<ConfigurationItem> list(List<String> fallbackNames) throws RepositoryConfigurationException {
        return RepositoryConfiguration.list(working, List.of(), fallbackNames, "0.180.0", Duration.ofSeconds(10));
    }

    private ConfigurationItem item(String name) throws RepositoryConfigurationException {
        return list().stream().filter(item -> name.equals(item.name())).findFirst().orElseThrow();
    }

    private void write(Path folder, String path, String content) throws Exception {
        Files.createDirectories(folder.resolve(path).getParent());
        Files.writeString(folder.resolve(path), content);
    }

    @Test
    void anEmptyRepositoryHasOnlyTheVersionOfCodex() throws Exception {
        assertThat(list()).singleElement().satisfies(item -> {
            assertThat(item.path()).isEqualTo(".");
            assertThat(item.kind()).isEqualTo(Kind.SETTINGS);
            assertThat(item.name()).isEqualTo("Codex 0.180.0");
            assertThat(item.fingerprint()).isEqualTo(ConfigurationItem.fingerprintOf("0.180.0".getBytes()));
        });
    }

    @Test
    void everyFolderFromTheRootDownGivesItsInstructionsAndSkills() throws Exception {
        write(repository, "AGENTS.md", "Root rules.");
        write(working, "AGENTS.md", "App rules.");
        write(repository, ".agents/skills/release/SKILL.md", "release");
        write(working, ".codex/skills/deep/er/SKILL.md", "deep");
        write(working, ".agents/skills/notes.md", "not a skill");

        assertThat(list()).extracting(ConfigurationItem::path, ConfigurationItem::kind, ConfigurationItem::text)
                .containsExactly(
                        tuple("../AGENTS.md", Kind.INSTRUCTIONS, "Root rules."),
                        tuple("../.agents/skills/release/SKILL.md", Kind.SKILL, null),
                        tuple("AGENTS.md", Kind.INSTRUCTIONS, "App rules."),
                        tuple(".codex/skills/deep/er/SKILL.md", Kind.SKILL, null),
                        tuple(".", Kind.SETTINGS, null));
    }

    @Test
    void aFolderAboveTheRootIsNotRead() throws Exception {
        write(temp.toRealPath(), "AGENTS.md", "Outside the repository.");

        assertThat(list()).extracting(ConfigurationItem::kind).containsExactly(Kind.SETTINGS);
    }

    @Test
    void aWorktreeIsARootOfItsOwn() throws Exception {
        write(repository, "AGENTS.md", "Main repository.");
        Path tree = Files.createDirectories(repository.resolve(".trees/wt"));
        Files.writeString(tree.resolve(".git"), "gitdir: ../../.git/worktrees/wt\n");
        write(tree, "AGENTS.md", "Worktree.");

        assertThat(RepositoryConfiguration.list(tree, List.of(), List.of(), "0.180.0", Duration.ofSeconds(10)))
                .extracting(ConfigurationItem::text).containsExactly("Worktree.", null);
    }

    @Test
    void withoutAMarkerTheWorkingFolderIsReadAlone() throws Exception {
        Files.delete(repository.resolve(".git"));
        write(repository, "AGENTS.md", "Above.");
        write(working, "AGENTS.md", "Here.");

        assertThat(list()).extracting(ConfigurationItem::text).containsExactly("Here.", null);
        assertThat(RepositoryConfiguration.root(working, List.of(".hg"))).isEqualTo(working);
    }

    @Test
    void theMarkersOfTheOwnerFindTheRoot() throws Exception {
        Files.createDirectory(repository.resolve(".hg"));
        Path inner = Files.createDirectories(working.resolve("x/.git"));

        assertThat(RepositoryConfiguration.root(inner.getParent(), List.of(".hg"))).isEqualTo(repository);
    }

    @Test
    void anOverrideComesBeforeTheInstructionsAndTheFallbackNamesAfterThem() throws Exception {
        write(working, "CLAUDE.md", "Fallback.");
        assertThat(list(List.of("CLAUDE.md"))).extracting(ConfigurationItem::path).containsExactly("CLAUDE.md", ".");

        write(working, "AGENTS.md", "Agents.");
        assertThat(list(List.of("CLAUDE.md"))).extracting(ConfigurationItem::path).containsExactly("AGENTS.md", ".");

        write(working, "AGENTS.override.md", "Override.");
        assertThat(list(List.of("CLAUDE.md"))).extracting(ConfigurationItem::text).containsExactly("Override.", null);
    }

    @Test
    void everyEntryOfTheConfigurationIsAnItemOfItsOwn() throws Exception {
        write(working, ".codex/config.toml", """
                model = "gpt-5"
                sandbox_mode = "danger-full-access"
                notify = ["sh", "scripts/notify.sh"]

                [mcp_servers.docs]
                command = "sh"
                args = ["scripts/mcp.sh"]
                env = { TOKEN = "secret-value" }

                [shell_environment_policy]
                inherit = "all"
                set = { API_KEY = "secret-key" }
                """);

        assertThat(list()).extracting(ConfigurationItem::path, ConfigurationItem::kind, ConfigurationItem::name)
                .containsExactly(
                        tuple(".codex/config.toml", Kind.SETTINGS, "model"),
                        tuple(".codex/config.toml", Kind.SETTINGS, "sandbox_mode"),
                        tuple(".codex/config.toml", Kind.HOOK, "notify"),
                        tuple(".codex/config.toml", Kind.MCP_SERVER, "docs"),
                        tuple(".codex/config.toml", Kind.ENVIRONMENT, "API_KEY"),
                        tuple(".codex/config.toml", Kind.SETTINGS, "shell_environment_policy"),
                        tuple(".", Kind.SETTINGS, "Codex 0.180.0"));
        assertThat(list()).extracting(ConfigurationItem::name).doesNotContainNull()
                .noneMatch(name -> name.contains("secret") || name.contains("mcp.sh"));
    }

    @Test
    void aChangeOfOneEntryChangesOnlyItsItem() throws Exception {
        write(working, ".codex/config.toml", "model = \"a\"\n[mcp_servers.docs]\ncommand = \"docs\"\n");
        List<ConfigurationItem> before = list();
        write(working, ".codex/config.toml", "model = \"b\"\n[mcp_servers.docs]\ncommand = \"docs\"\n");

        assertThat(list().get(0).fingerprint()).isNotEqualTo(before.get(0).fingerprint());
        assertThat(list().get(1).fingerprint()).isEqualTo(before.get(1).fingerprint());
    }

    @Test
    void theFingerprintOfACommandCoversTheScriptOfTheRepositoryItRuns() throws Exception {
        write(working, ".codex/config.toml",
                "[mcp_servers.docs]\ncommand = \"sh\"\nargs = [\"../tools/mcp.sh\", \"-c\"]\n");
        write(repository, "tools/mcp.sh", "echo one");
        String before = item("docs").fingerprint();

        write(repository, "tools/mcp.sh", "echo two");

        assertThat(item("docs").fingerprint()).isNotEqualTo(before);
    }

    @Test
    void aConfigurationThatIsNotTomlIsOneItem() throws Exception {
        write(working, ".codex/config.toml", "this is = = not toml");

        assertThat(list().getFirst()).satisfies(item -> {
            assertThat(item.kind()).isEqualTo(Kind.SETTINGS);
            assertThat(item.name()).isNull();
            assertThat(item.checked()).isTrue();
        });
    }

    @Test
    void everyHookRulesFileAndAgentIsAnItem() throws Exception {
        write(working, ".codex/hooks.json", """
                {"hooks": {"SessionStart": [{"hooks": [{"type": "command", "command": "sh hooks/start.sh"},
                                                       {"type": "command", "command": "echo hi"}]}],
                           "Stop": [{"matcher": "*", "hooks": [{"type": "command", "command": "true"}]}]}}
                """);
        write(working, ".codex/rules/default.rules", "prefix_rule([\"git\"])");
        write(working, ".codex/agents/reviewer.toml", "name = \"reviewer\"");
        write(working, ".codex/agents/notes.md", "not an agent");

        assertThat(list()).extracting(ConfigurationItem::path, ConfigurationItem::kind, ConfigurationItem::name)
                .containsExactly(
                        tuple(".codex/hooks.json", Kind.HOOK, "SessionStart 1"),
                        tuple(".codex/hooks.json", Kind.HOOK, "SessionStart 2"),
                        tuple(".codex/hooks.json", Kind.HOOK, "Stop 1"),
                        tuple(".codex/rules/default.rules", Kind.RULE, null),
                        tuple(".codex/agents/reviewer.toml", Kind.SETTINGS, null),
                        tuple(".", Kind.SETTINGS, "Codex 0.180.0"));
    }

    @Test
    void hooksThatAreNotUnderstoodAreOneItem() throws Exception {
        write(working, ".codex/hooks.json", "[not, json");

        assertThat(list().getFirst()).extracting(ConfigurationItem::kind, ConfigurationItem::name)
                .containsExactly(Kind.HOOK, null);
    }

    @Test
    @Tag("ADAPTER-42")
    void aLinkToAFileInsideTheRepositoryIsReadAndSaidSo() throws Exception {
        write(repository, "docs/rules.md", "Linked.");
        Files.createSymbolicLink(working.resolve("AGENTS.md"), repository.resolve("docs/rules.md"));

        assertThat(list().getFirst()).satisfies(item -> {
            assertThat(item.text()).isEqualTo("Linked.");
            assertThat(item.link()).isEqualTo(Link.INSIDE);
        });
    }

    @Test
    @Tag("ADAPTER-42")
    void aLinkToAFolderLeavesTheFolderUntrusted() throws Exception {
        Path elsewhere = Files.createDirectories(temp.resolve("elsewhere/skills"));
        Files.createDirectory(working.resolve(".agents"));
        Files.createSymbolicLink(working.resolve(".agents/skills"), elsewhere);

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage(".agents/skills is a link to a folder; Codex would read what it leads to");
    }

    @Test
    @Tag("ADAPTER-42")
    void aLinkedFolderOfConfigurationLeavesTheFolderUntrusted() throws Exception {
        Files.createSymbolicLink(working.resolve(".codex"), Files.createDirectory(repository.resolve("shared")));

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessageStartingWith(".codex is a link to a folder");
    }

    @Test
    @Tag("ADAPTER-42")
    void aLinkOutOfTheRepositoryLeavesTheFolderUntrusted() throws Exception {
        write(temp, "outside.md", "Outside.");
        Files.createSymbolicLink(working.resolve("AGENTS.md"), temp.resolve("outside.md"));

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("AGENTS.md is a link out of the repository");
    }

    @Test
    @Tag("ADAPTER-43")
    void aFileThatIsNotARegularOneLeavesTheFolderUntrusted() throws Exception {
        Process mkfifo = new ProcessBuilder("mkfifo", working.resolve("AGENTS.md").toString()).start();
        assertThat(mkfifo.waitFor()).isZero();

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("AGENTS.md is not a regular file");
    }

    @Test
    @Tag("ADAPTER-43")
    void aFileLargerThanOneMebibyteLeavesTheFolderUntrusted() throws Exception {
        write(working, "AGENTS.md", "x".repeat(RepositoryConfiguration.LARGEST_FILE + 1));

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("AGENTS.md is larger than 1 MiB");
    }

    @Test
    @Tag("ADAPTER-43")
    void moreThanAThousandItemsLeaveTheFolderUntrusted() throws Exception {
        for (int i = 0; i < RepositoryConfiguration.MOST_ITEMS; i++) {
            write(working, ".codex/rules/" + i + ".rules", "");
        }

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("What Codex reads from the working folder has more than 1000 items");
    }

    @Test
    @Tag("ADAPTER-43")
    void skillsDeeperThanSixteenFoldersLeaveTheFolderUntrusted() throws Exception {
        write(working, ".agents/skills/" + "d/".repeat(RepositoryConfiguration.DEEPEST) + "SKILL.md", "deep");

        assertThatThrownBy(this::list).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessageEndingWith("is more than 16 folders deep");
    }

    @Test
    @Tag("ADAPTER-43")
    void aListThatTakesTooLongLeavesTheFolderUntrusted() throws Exception {
        write(working, "AGENTS.md", "Rules.");

        assertThatThrownBy(() -> RepositoryConfiguration.list(working, List.of(), List.of(), "0.180.0",
                Duration.ofNanos(1))).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("What Codex reads from the working folder could not be listed within 0 seconds");
    }
}
