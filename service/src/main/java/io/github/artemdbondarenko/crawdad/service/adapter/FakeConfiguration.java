package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the fake agent lists as the configuration of a repository ({@code FAKE-11}): {@code FAKE.md} and
 * {@code fake-hooks.txt} of the working folder. It only reads them; nothing in them is ever run.
 */
final class FakeConfiguration {

    static final String INSTRUCTIONS = "FAKE.md";
    static final String HOOKS = "fake-hooks.txt";

    /** The limits of {@code ADAPTER-43}; two files of the largest size stay below the limit of all together. */
    static final int MOST_ITEMS = 1000;
    static final int LARGEST_FILE = 1024 * 1024;

    private static final Pattern HOOK = Pattern.compile("\\s*([^:]*[^:\\s])\\s*:\\s+\\S.*", Pattern.DOTALL);

    /** One char for each byte, so that a line gives back exactly its bytes, whatever they are. */
    private static final Charset BYTES = StandardCharsets.ISO_8859_1;

    /** A file that is there: where a link on its path leads, or null, and its content, or null for a folder. */
    private record Found(Path target, Link link, byte[] content) {}

    private FakeConfiguration() {}

    static List<ConfigurationItem> list(Path folder) throws RepositoryConfigurationException {
        List<ConfigurationItem> items = new ArrayList<>(hooks(folder));
        Found instructions = find(folder, INSTRUCTIONS);
        if (instructions != null) {
            items.add(instructions.content() == null ? behindLink(INSTRUCTIONS, Kind.INSTRUCTIONS, instructions)
                    : new ConfigurationItem(INSTRUCTIONS, Kind.INSTRUCTIONS, null,
                            ConfigurationItem.fingerprintOf(instructions.content()), instructions.link(), true,
                            new String(instructions.content(), StandardCharsets.UTF_8)));
        }
        if (items.size() > MOST_ITEMS) {
            throw new RepositoryConfigurationException("The configuration in the working folder has more than "
                    + MOST_ITEMS + " items");
        }
        return List.copyOf(items);
    }

    /** Each line {@code <name>: <command>} as a hook, and all other lines that are not blank as one item. */
    private static List<ConfigurationItem> hooks(Path folder) throws RepositoryConfigurationException {
        Found file = find(folder, HOOKS);
        if (file == null) {
            return List.of();
        }
        if (file.content() == null) {
            return List.of(behindLink(HOOKS, Kind.HOOK, file));
        }
        List<ConfigurationItem> items = new ArrayList<>();
        StringBuilder others = new StringBuilder();
        for (String line : new String(file.content(), BYTES).split("\n")) {
            Matcher hook = HOOK.matcher(line);
            if (hook.matches()) {
                String name = new String(hook.group(1).getBytes(BYTES), StandardCharsets.UTF_8);
                items.add(new ConfigurationItem(HOOKS, Kind.HOOK, name,
                        ConfigurationItem.fingerprintOf(line.getBytes(BYTES)), file.link(), true, null));
            } else if (!line.isBlank()) {
                others.append(line).append('\n');
            }
        }
        if (!others.isEmpty()) {
            items.add(new ConfigurationItem(HOOKS, Kind.SETTINGS, null,
                    ConfigurationItem.fingerprintOf(others.toString().getBytes(BYTES)), file.link(), true, null));
        }
        return items;
    }

    /** A folder behind a link is not entered: only where the link leads is known ({@code ADAPTER-42}). */
    private static ConfigurationItem behindLink(String name, Kind kind, Found found) {
        return new ConfigurationItem(name, kind, null,
                ConfigurationItem.fingerprintOf(found.target().toString().getBytes(StandardCharsets.UTF_8)),
                found.link(), false, null);
    }

    /** The file {@code name} of {@code folder}; null when there is none, or when it is neither a file nor a link to one. */
    private static Found find(Path folder, String name) throws RepositoryConfigurationException {
        Path file = folder.resolve(name);
        try {
            Link link = null;
            Path target = file;
            if (Files.isSymbolicLink(file)) {
                target = file.toRealPath();
                // The fake agent knows no repository but the working folder.
                link = target.startsWith(folder.toRealPath()) ? Link.INSIDE : Link.OUTSIDE;
                if (Files.isDirectory(target)) {
                    return new Found(target, link, null);
                }
            }
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            try (InputStream in = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
                byte[] content = in.readNBytes(LARGEST_FILE + 1);
                if (content.length > LARGEST_FILE) {
                    throw new RepositoryConfigurationException(name + " in the working folder is larger than 1 MiB");
                }
                return new Found(target, link, content);
            }
        } catch (NoSuchFileException e) {
            // A link that leads nowhere, or a file that has just gone: there is nothing to read.
            return null;
        } catch (IOException e) {
            throw new RepositoryConfigurationException(name + " in the working folder cannot be read", e);
        }
    }
}
