package io.github.artemdbondarenko.crawdad.service.storage;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A JSON file of the data directory that the service can do without: one that cannot be used counts as missing, with
 * a warning, because the owner is then only asked again. It is replaced whole, {@code 0600} ({@code FILE-4},
 * {@code FILE-5}).
 */
public final class SettingsFile<T> {

    private static final Logger LOG = System.getLogger(SettingsFile.class.getName());
    private static final int VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    private final Path file;
    private final Class<T> type;

    private SettingsFile(Path file, Class<T> type) {
        this.file = file;
        this.type = type;
    }

    /** The file {@code name} of the data directory, creating the directory {@code 0700} if needed. */
    public static <T> SettingsFile<T> in(DataDirectory directory, String name, Class<T> type) throws IOException {
        Objects.requireNonNull(type, "type");
        return new SettingsFile<>(DataDirectory.createPrivateDirectory(directory.data()).resolve(name), type);
    }

    /** What the file holds; empty when there is none, or when it cannot be used. */
    public Optional<T> read() {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try {
            JsonNode root = JSON.readTree(Files.readAllBytes(file));
            JsonNode version = root.path("version");
            if (!version.isInt() || version.intValue() != VERSION) {
                return unusable("its format version is not " + VERSION);
            }
            return Optional.of(JSON.treeToValue(root, type));
        } catch (JacksonException e) {
            // The message of the cause may quote the file, and the file may hold texts of the repository.
            return unusable("it is not what the service wrote");
        } catch (IOException e) {
            return unusable("it cannot be read: " + LogText.cause(e));
        }
    }

    public void write(T content) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        root.setAll((ObjectNode) JSON.<JsonNode>valueToTree(content));
        DataDirectory.writeAtomically(file, JSON.writeValueAsBytes(root));
    }

    private Optional<T> unusable(String why) {
        LOG.log(Level.WARNING, "The file " + LogText.safe(file.toString()) + " is not used: " + why);
        return Optional.empty();
    }
}
