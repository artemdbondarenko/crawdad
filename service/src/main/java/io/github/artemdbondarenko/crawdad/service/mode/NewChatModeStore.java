package io.github.artemdbondarenko.crawdad.service.mode;

import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.storage.SettingsFile;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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

    /** A reset that holds in memory only. */
    static final class UnsavedResetException extends Exception {

        private static final long serialVersionUID = 1L;

        private final int count;

        private UnsavedResetException(int count, IOException cause) {
            super(cause);
            this.count = count;
        }

        @Override
        public synchronized IOException getCause() {
            return (IOException) super.getCause();
        }

        /** How many modes were reset. */
        int count() {
            return count;
        }
    }

    /** Null for a store that keeps nothing. */
    private final SettingsFile<Content> file;
    private List<Entry> entries;

    private NewChatModeStore(SettingsFile<Content> file) {
        this.file = file;
        this.entries = file == null ? List.of() : file.read().map(Content::modes).orElse(List.of());
    }

    /** Reads the modes of the data directory; a file that cannot be used counts as missing, with a warning. */
    public static NewChatModeStore in(DataDirectory directory) throws IOException {
        return new NewChatModeStore(SettingsFile.in(directory, FILE_NAME, Content.class));
    }

    /** A store that forgets everything when the service stops. */
    public static NewChatModeStore inMemory() {
        return new NewChatModeStore(null);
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
        save(changed);
        entries = List.copyOf(changed);
    }

    /**
     * Sets every mode of {@code adapter} chosen up to {@code until} that is not one of {@code kept} to {@code safe},
     * and removes such modes of other adapters, whose modes are not known here. Returns how many; they are gone from
     * memory also when the file cannot be written.
     */
    synchronized int reset(String adapter, Set<String> kept, ChosenMode safe, Instant until)
            throws UnsavedResetException {
        List<Entry> changed = new ArrayList<>();
        int count = 0;
        for (Entry entry : entries) {
            boolean own = entry.adapter().equals(adapter);
            if (entry.mode().at().isAfter(until) || own && kept.contains(entry.mode().id())) {
                changed.add(entry);
                continue;
            }
            count++;
            if (own) {
                changed.add(new Entry(adapter, entry.workdir(), safe));
            }
        }
        if (count == 0) {
            return 0;
        }
        entries = List.copyOf(changed);
        try {
            save(changed);
        } catch (IOException e) {
            throw new UnsavedResetException(count, e);
        }
        return count;
    }

    private void save(List<Entry> changed) throws IOException {
        if (file != null) {
            file.write(new Content(changed));
        }
    }
}
