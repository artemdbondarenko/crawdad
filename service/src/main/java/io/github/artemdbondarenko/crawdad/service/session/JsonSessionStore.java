package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * The registry of chats in {@code sessions.json} in the data directory: a format {@code version} and the entries,
 * replaced whole and atomically at every save, {@code 0600} in a {@code 0700} directory ({@code FILE-4}).
 */
public final class JsonSessionStore implements SessionStore {

    public static final String FILE_NAME = "sessions.json";

    private static final int VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    private record FileContent(Integer version, List<SessionEntry> sessions) {}

    private final Path file;

    private JsonSessionStore(Path file) {
        this.file = file;
    }

    /** The store of the data directory, creating the directory {@code 0700} if needed; the file is not touched. */
    public static JsonSessionStore in(DataDirectory directory) throws IOException {
        Objects.requireNonNull(directory, "directory");
        return new JsonSessionStore(DataDirectory.createPrivateDirectory(directory.data()).resolve(FILE_NAME));
    }

    public Path file() {
        return file;
    }

    @Override
    public List<SessionEntry> load() throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UnusableSessionRegistryException(file, "cannot be read: "
                    + (e instanceof AccessDeniedException ? "permission denied" : LogText.safe(String.valueOf(e))), e);
        }
        FileContent content;
        try {
            content = JSON.readValue(bytes, FileContent.class);
        } catch (JacksonException e) {
            // The cause is left out: its message may quote the file, and the file holds the owner's texts.
            throw new UnusableSessionRegistryException(file, "is not a registry of chats", null);
        }
        if (content == null || content.version() == null || content.sessions() == null
                || content.sessions().contains(null)) {
            throw new UnusableSessionRegistryException(file, "is not a registry of chats", null);
        }
        if (content.version() > VERSION) {
            throw new UnusableSessionRegistryException(file, "was written by a newer version of Crawdad (format "
                    + "version " + content.version() + "); start that version", null);
        }
        if (content.version() != VERSION) {
            throw new UnusableSessionRegistryException(file, "has a format version this service does not know: "
                    + content.version(), null);
        }
        return List.copyOf(content.sessions());
    }

    @Override
    public void save(List<SessionEntry> entries) throws IOException {
        DataDirectory.writeAtomically(file, JSON.writeValueAsBytes(new FileContent(VERSION, List.copyOf(entries))));
    }
}
