package io.github.artemdbondarenko.crawdad.service.mode;

import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.storage.SettingsFile;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The mode new chats start in, for each adapter and working folder, in {@code new-chat-modes.json} in the data
 * directory ({@code SES-34}). All methods hold the store's monitor.
 */
public final class NewChatModeStore {

    static final String FILE_NAME = "new-chat-modes.json";

    private record Entry(String adapter, String workdir, ChosenMode mode) {
        private Entry {
            Objects.requireNonNull(adapter, "adapter");
            Objects.requireNonNull(workdir, "workdir");
            Objects.requireNonNull(mode, "mode");
        }

        private boolean isOf(String otherAdapter, Path folder) {
            return adapter.equals(otherAdapter) && workdir.equals(folder.toString());
        }
    }

    private record Content(List<Entry> modes) {
        private Content {
            modes = List.copyOf(modes);
        }
    }

    private final SettingsFile<Content> file;
    private List<Entry> entries;

    private NewChatModeStore(SettingsFile<Content> file) {
        this.file = file;
        this.entries = file.read().map(Content::modes).orElse(List.of());
    }

    /** Reads the modes of the data directory; a file that cannot be used counts as missing, with a warning. */
    public static NewChatModeStore in(DataDirectory directory) throws IOException {
        return new NewChatModeStore(SettingsFile.in(directory, FILE_NAME, Content.class));
    }

    /** What the owner set for the adapter in the folder, if anything. */
    public synchronized Optional<ChosenMode> find(String adapter, Path workingDirectory) {
        return entries.stream().filter(entry -> entry.isOf(adapter, workingDirectory)).map(Entry::mode).findFirst();
    }

    /** Sets the mode for this adapter and folder only; when it cannot be saved, the old one stays. */
    public synchronized void set(String adapter, Path workingDirectory, ChosenMode mode) throws IOException {
        List<Entry> changed = new ArrayList<>(entries);
        changed.removeIf(entry -> entry.isOf(adapter, workingDirectory));
        changed.add(new Entry(adapter, workingDirectory.toString(), mode));
        file.write(new Content(changed));
        entries = List.copyOf(changed);
    }
}
