package io.github.artemdbondarenko.crawdad.codex;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.toml.TomlMapper;

/**
 * What Codex reads by itself from the repository when a thread starts in the working folder, listed with the
 * adapter's own code ({@code CODEX-24}, {@code ADAPTER-40}–{@code ADAPTER-44}). Codex looks in the working folder and
 * in every folder above it up to the root of the project. Nothing of what is read is ever run.
 */
final class RepositoryConfiguration {

    /** The limits of {@code ADAPTER-43}. */
    static final int MOST_ITEMS = 1000;
    static final int LARGEST_FILE = 1024 * 1024;
    static final int MOST_BYTES = 16 * 1024 * 1024;
    static final int DEEPEST = 16;
    /** How long the list may take ({@code CODEX-24}). */
    static final Duration TIME = Duration.ofSeconds(10);

    /** The marker of the root of a project when the owner's Codex names none. */
    static final List<String> DEFAULT_MARKERS = List.of(".git");
    /** The files of instructions Codex reads in a folder, the first that is there, before the fallback names. */
    private static final List<String> INSTRUCTIONS = List.of("AGENTS.override.md", "AGENTS.md");
    private static final String SKILL = "SKILL.md";
    private static final String CONFIG = ".codex/config.toml";
    private static final String HOOKS = ".codex/hooks.json";
    private static final String RULES = ".codex/rules";
    private static final String AGENTS = ".codex/agents";

    private static final TomlMapper TOML = new TomlMapper();

    /** A file that was read: its content and whether a link inside the repository leads to it. */
    private record Read(byte[] content, Link link) {}

    private final Path working;
    private final Path root;
    private final List<String> fallbackNames;
    private final List<ConfigurationItem> items = new ArrayList<>();
    private long bytes;

    private RepositoryConfiguration(Path working, Path root, List<String> fallbackNames) {
        this.working = working;
        this.root = root;
        this.fallbackNames = fallbackNames;
    }

    /**
     * The items of everything Codex reads from the repository of {@code working}, an absolute folder with its links
     * resolved, and the item of the version of Codex, within {@code time}.
     *
     * @param markers       the {@code project_root_markers} of the owner's Codex; empty for the default
     * @param fallbackNames the {@code project_doc_fallback_filenames} of the owner's Codex
     * @throws RepositoryConfigurationException with one line for the owner when the list cannot be made whole
     */
    static List<ConfigurationItem> list(Path working, List<String> markers, List<String> fallbackNames,
            String version, Duration time) throws RepositoryConfigurationException {
        FutureTask<List<ConfigurationItem>> listed = new FutureTask<>(() -> {
            RepositoryConfiguration configuration = new RepositoryConfiguration(working,
                    root(working, markers.isEmpty() ? DEFAULT_MARKERS : markers), fallbackNames);
            configuration.collect();
            configuration.items.add(new ConfigurationItem(".", Kind.SETTINGS, "Codex " + version,
                    ConfigurationItem.fingerprintOf(version.getBytes(StandardCharsets.UTF_8)), null, true, null));
            if (configuration.items.size() > MOST_ITEMS) {
                throw new RepositoryConfigurationException("What Codex reads from the working folder has more"
                        + " than " + MOST_ITEMS + " items");
            }
            return List.copyOf(configuration.items);
        });
        Thread.ofVirtual().name("codex-configuration").start(listed);
        try {
            return listed.get(time.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // A file that blocks, such as a pipe put in place of a file, keeps its thread; the list is refused.
            listed.cancel(true);
            throw new RepositoryConfigurationException("What Codex reads from the working folder could not be"
                    + " listed within " + time.toSeconds() + " seconds");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RepositoryConfigurationException refused) {
                throw refused;
            }
            throw new RepositoryConfigurationException("What Codex reads from the working folder could not be"
                    + " listed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RepositoryConfigurationException("Interrupted while the configuration was listed", e);
        }
    }

    /** The nearest folder from {@code working} up that holds a marker, or {@code working} when none does. */
    static Path root(Path working, List<String> markers) {
        for (Path folder = working; folder != null; folder = folder.getParent()) {
            for (String marker : markers) {
                Path candidate;
                try {
                    candidate = folder.resolve(marker);
                } catch (InvalidPathException e) {
                    continue;
                }
                if (!marker.isEmpty() && Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                    return folder;
                }
            }
        }
        return working;
    }

    /** Every folder from the root down to the working folder, in that order. */
    private void collect() throws RepositoryConfigurationException {
        List<Path> folders = new ArrayList<>();
        for (Path folder = working; folder.startsWith(root); folder = folder.getParent()) {
            folders.addFirst(folder);
            if (folder.equals(root)) {
                break;
            }
        }
        for (Path folder : folders) {
            instructions(folder);
            boolean agents = directory(folder.resolve(".agents"));
            boolean codex = directory(folder.resolve(".codex"));
            if (agents && directory(folder.resolve(".agents/skills"))) {
                skills(folder.resolve(".agents/skills"), 1);
            }
            if (codex) {
                if (directory(folder.resolve(".codex/skills"))) {
                    skills(folder.resolve(".codex/skills"), 1);
                }
                config(folder);
                hooks(folder);
                each(folder, RULES, Kind.RULE, name -> true);
                each(folder, AGENTS, Kind.SETTINGS, name -> name.endsWith(".toml"));
            }
        }
    }

    /** The first file of instructions that is there: an override, {@code AGENTS.md}, then the fallback names. */
    private void instructions(Path folder) throws RepositoryConfigurationException {
        Set<String> names = new LinkedHashSet<>(INSTRUCTIONS);
        names.addAll(fallbackNames);
        for (String name : names) {
            Read read = file(folder.resolve(name));
            if (read != null) {
                items.add(new ConfigurationItem(shown(folder.resolve(name)), Kind.INSTRUCTIONS, null,
                        ConfigurationItem.fingerprintOf(read.content()), read.link(), true,
                        new String(read.content(), StandardCharsets.UTF_8)));
                return;
            }
        }
    }

    /** Every {@code SKILL.md} in the folder of skills and below it, each a skill. */
    private void skills(Path folder, int depth) throws RepositoryConfigurationException {
        if (depth > DEEPEST) {
            throw new RepositoryConfigurationException(shown(folder) + " is more than " + DEEPEST + " folders deep");
        }
        for (Path entry : entries(folder)) {
            if (directory(entry)) {
                skills(entry, depth + 1);
            } else if (entry.getFileName().toString().equals(SKILL)) {
                Read read = file(entry);
                if (read != null) {
                    items.add(new ConfigurationItem(shown(entry), Kind.SKILL, null,
                            ConfigurationItem.fingerprintOf(read.content()), read.link(), true, null));
                }
            }
        }
    }

    /** Every entry of {@code .codex/config.toml} as an item of its own. */
    private void config(Path folder) throws RepositoryConfigurationException {
        Path path = folder.resolve(CONFIG);
        Read read = file(path);
        if (read == null) {
            return;
        }
        String shown = shown(path);
        JsonNode parsed;
        try {
            parsed = TOML.readTree(read.content());
        } catch (JacksonException e) {
            // Codex would refuse it as well; the owner still sees the file change.
            items.add(new ConfigurationItem(shown, Kind.SETTINGS, null,
                    ConfigurationItem.fingerprintOf(read.content()), read.link(), true, null));
            return;
        }
        for (Map.Entry<String, JsonNode> entry : parsed.properties()) {
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            switch (key) {
                case "mcp_servers" -> {
                    if (!value.isObject()) {
                        add(shown, Kind.MCP_SERVER, key, value, List.of(), folder, read.link());
                        continue;
                    }
                    for (Map.Entry<String, JsonNode> server : value.properties()) {
                        List<String> named = new ArrayList<>();
                        named.add(server.getValue().path("command").asString(""));
                        server.getValue().path("args").forEach(argument -> named.add(argument.asString("")));
                        add(shown, Kind.MCP_SERVER, server.getKey(), server.getValue(), named, folder, read.link());
                    }
                }
                case "notify" -> {
                    List<String> named = new ArrayList<>();
                    value.forEach(argument -> named.add(argument.asString("")));
                    add(shown, Kind.HOOK, key, value, named, folder, read.link());
                }
                case "shell_environment_policy" -> {
                    if (value.path("set").isObject()) {
                        for (Map.Entry<String, JsonNode> variable : value.path("set").properties()) {
                            add(shown, Kind.ENVIRONMENT, variable.getKey(), variable.getValue(), List.of(), folder,
                                    read.link());
                        }
                        ObjectNode rest = ((ObjectNode) value).deepCopy();
                        rest.remove("set");
                        if (!rest.isEmpty()) {
                            add(shown, Kind.SETTINGS, key, rest, List.of(), folder, read.link());
                        }
                    } else {
                        add(shown, Kind.SETTINGS, key, value, List.of(), folder, read.link());
                    }
                }
                default -> add(shown, Kind.SETTINGS, key, value, List.of(), folder, read.link());
            }
        }
    }

    /** Every hook of {@code .codex/hooks.json} as an item of its own, named by its event. */
    private void hooks(Path folder) throws RepositoryConfigurationException {
        Path path = folder.resolve(HOOKS);
        Read read = file(path);
        if (read == null) {
            return;
        }
        String shown = shown(path);
        JsonNode parsed;
        try {
            parsed = AppServer.JSON.readTree(read.content());
        } catch (JacksonException e) {
            parsed = null;
        }
        if (parsed == null || !parsed.isObject() || !parsed.path("hooks").isObject()) {
            items.add(new ConfigurationItem(shown, Kind.HOOK, null, ConfigurationItem.fingerprintOf(read.content()),
                    read.link(), true, null));
            return;
        }
        for (Map.Entry<String, JsonNode> event : parsed.path("hooks").properties()) {
            int number = 0;
            for (JsonNode group : event.getValue()) {
                Iterable<JsonNode> hooks = group.path("hooks").isArray() ? group.path("hooks") : List.of(group);
                for (JsonNode hook : hooks) {
                    ObjectNode whole = AppServer.JSON.createObjectNode();
                    whole.set("matcher", group.path("matcher"));
                    whole.set("hook", hook);
                    List<String> named = List.of(hook.path("command").asString("").split("\\s+"));
                    add(shown, Kind.HOOK, event.getKey() + " " + ++number, whole, named, folder, read.link());
                }
            }
        }
        ObjectNode rest = ((ObjectNode) parsed).deepCopy();
        rest.remove("hooks");
        if (!rest.isEmpty()) {
            add(shown, Kind.HOOK, null, rest, List.of(), folder, read.link());
        }
    }

    /** Every file of {@code subfolder} that {@code wanted} names, each an item of {@code kind}. */
    private void each(Path folder, String subfolder, Kind kind, Predicate<String> wanted)
            throws RepositoryConfigurationException {
        Path path = folder.resolve(subfolder);
        if (!directory(path)) {
            return;
        }
        for (Path entry : entries(path)) {
            if (!wanted.test(entry.getFileName().toString()) || directory(entry)) {
                continue;
            }
            Read read = file(entry);
            if (read != null) {
                items.add(new ConfigurationItem(shown(entry), kind, null,
                        ConfigurationItem.fingerprintOf(read.content()), read.link(), true, null));
            }
        }
    }

    /**
     * An item of an entry, whose fingerprint covers the entry and every file inside the repository that one of
     * {@code named} is, relative to {@code folder} or absolute.
     */
    private void add(String path, Kind kind, String name, JsonNode value, List<String> named, Path folder,
            Link link) throws RepositoryConfigurationException {
        ByteArrayOutputStream covered = new ByteArrayOutputStream();
        covered.writeBytes(AppServer.JSON.writeValueAsBytes(value));
        for (String word : named) {
            Path file = inRepository(folder, word.replaceAll("^['\"]|['\"]$", ""));
            if (file != null) {
                Read read = file(file);
                if (read != null) {
                    covered.writeBytes(("\n" + shown(file) + "\n").getBytes(StandardCharsets.UTF_8));
                    covered.writeBytes(read.content());
                }
            }
        }
        items.add(new ConfigurationItem(path, kind, name, ConfigurationItem.fingerprintOf(covered.toByteArray()), link,
                true, null));
    }

    /** {@code word} as a regular file inside the repository, or null when it is none. */
    private Path inRepository(Path folder, String word) {
        if (word.isEmpty()) {
            return null;
        }
        try {
            Path path = folder.resolve(word).normalize();
            if (!path.startsWith(root)) {
                return null;
            }
            BasicFileAttributes attributes = attributes(path);
            return attributes != null && !attributes.isDirectory() ? path : null;
        } catch (InvalidPathException | RepositoryConfigurationException e) {
            // Not a path at all, such as an argument longer than a name may be.
            return null;
        }
    }

    /**
     * Whether {@code path} is a folder to enter: false when there is nothing there or it is a file.
     *
     * @throws RepositoryConfigurationException when it, or a folder on the way, is a link to a folder
     */
    private boolean directory(Path path) throws RepositoryConfigurationException {
        BasicFileAttributes attributes = attributes(path);
        if (attributes == null) {
            return false;
        }
        if (attributes.isSymbolicLink()) {
            if (Files.isDirectory(path)) {
                throw new RepositoryConfigurationException(shown(path) + " is a link to a folder; Codex would read"
                        + " what it leads to");
            }
            return false;
        }
        return attributes.isDirectory();
    }

    /**
     * The content of the file {@code path}, or null when there is none.
     *
     * @throws RepositoryConfigurationException when it is a link to a folder or out of the repository, is not a
     *                                          regular file, or passes a limit
     */
    private Read file(Path path) throws RepositoryConfigurationException {
        BasicFileAttributes attributes = attributes(path);
        if (attributes == null) {
            return null;
        }
        Path target = path;
        Link link = null;
        if (attributes.isSymbolicLink()) {
            try {
                target = path.toRealPath();
            } catch (NoSuchFileException e) {
                // A link that leads nowhere: Codex reads nothing there either.
                return null;
            } catch (IOException e) {
                throw new RepositoryConfigurationException(shown(path) + " cannot be read", e);
            }
            if (Files.isDirectory(target)) {
                throw new RepositoryConfigurationException(shown(path) + " is a link to a folder; Codex would read"
                        + " what it leads to");
            }
            if (!target.startsWith(root)) {
                throw new RepositoryConfigurationException(shown(path) + " is a link out of the repository");
            }
            link = Link.INSIDE;
            attributes = attributes(target);
            if (attributes == null) {
                return null;
            }
        } else if (attributes.isDirectory()) {
            return null;
        }
        if (!attributes.isRegularFile()) {
            throw new RepositoryConfigurationException(shown(path) + " is not a regular file");
        }
        try (InputStream in = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
            byte[] content = in.readNBytes(LARGEST_FILE + 1);
            if (content.length > LARGEST_FILE) {
                throw new RepositoryConfigurationException(shown(path) + " is larger than 1 MiB");
            }
            bytes += content.length;
            if (bytes > MOST_BYTES) {
                throw new RepositoryConfigurationException("What Codex reads from the working folder is larger than"
                        + " 16 MiB");
            }
            return new Read(content, link);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            throw new RepositoryConfigurationException(shown(path) + " cannot be read", e);
        }
    }

    /** The entries of {@code folder}, by name. */
    private List<Path> entries(Path folder) throws RepositoryConfigurationException {
        Map<String, Path> sorted = new TreeMap<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
            for (Path entry : stream) {
                sorted.put(entry.getFileName().toString(), entry);
            }
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException e) {
            throw new RepositoryConfigurationException(shown(folder) + " cannot be read", e);
        }
        return List.copyOf(sorted.values());
    }

    private static BasicFileAttributes attributes(Path path) throws RepositoryConfigurationException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            throw new RepositoryConfigurationException(path.getFileName() + " cannot be read", e);
        }
    }

    /** {@code path} as the owner sees it: relative to the working folder. */
    private String shown(Path path) {
        return working.relativize(path).toString();
    }
}
