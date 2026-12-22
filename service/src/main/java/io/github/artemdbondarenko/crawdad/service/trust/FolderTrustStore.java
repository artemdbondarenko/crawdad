package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.storage.SettingsFile;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The folders the owner trusted, for each adapter and folder, in {@code folder-trust.json} in the data directory
 * ({@code TRUST-9}). Trust that is taken back is gone at once, also when that cannot be saved; saving is then tried
 * again at every use. All methods hold the store's monitor.
 */
public final class FolderTrustStore {

    static final String FILE_NAME = "folder-trust.json";

    private static final Logger LOG = System.getLogger(FolderTrustStore.class.getName());

    private record Content(List<TrustedFolder> folders) {
        private Content {
            folders = List.copyOf(folders);
        }
    }

    /** Null for a store that keeps nothing. */
    private final SettingsFile<Content> file;
    private List<TrustedFolder> folders;
    private boolean unsaved;
    private int takenBack;

    private FolderTrustStore(SettingsFile<Content> file) {
        this.file = file;
        this.folders = file == null ? List.of() : file.read().map(Content::folders).orElse(List.of());
    }

    /**
     * Reads the trusted folders of the data directory, without those trusted before {@code takeBackBefore}: the
     * latest revocation of a device, or a device list found empty ({@code TRUST-10}). A file that cannot be used
     * counts as missing, with a warning.
     */
    public static FolderTrustStore in(DataDirectory directory, Optional<Instant> takeBackBefore) throws IOException {
        FolderTrustStore store = new FolderTrustStore(SettingsFile.in(directory, FILE_NAME, Content.class));
        takeBackBefore.ifPresent(store::dropUntil);
        return store;
    }

    /** A store that forgets everything when the service stops. */
    public static FolderTrustStore inMemory() {
        return new FolderTrustStore(null);
    }

    /** Takes back the trust in every folder, whichever device gave it ({@code TRUST-10}); returns in how many. */
    synchronized int takeBackAll() {
        takenBack++;
        int count = folders.size();
        if (count > 0) {
            replace(List.of());
            saveWhatIsLeft();
        }
        return count;
    }

    /** How often all trust was taken back: trust asked for before that must not be kept after it. */
    synchronized int takenBack() {
        return takenBack;
    }

    synchronized Optional<TrustedFolder> find(String adapter, String folder) {
        saveWhatIsLeft();
        return folders.stream().filter(entry -> entry.isOf(adapter, folder)).findFirst();
    }

    /**
     * Keeps {@code trusted} in place of what was there for its adapter and folder, once it is saved. Returns false and
     * keeps nothing when all trust was taken back since {@link #takenBack()} gave {@code seen}.
     */
    synchronized boolean trust(TrustedFolder trusted, int seen) throws IOException {
        if (takenBack != seen) {
            return false;
        }
        List<TrustedFolder> before = folders;
        boolean unsavedBefore = unsaved;
        replace(with(trusted));
        try {
            save();
        } catch (IOException e) {
            folders = before;
            unsaved = unsavedBefore;
            throw e;
        }
        return true;
    }

    /** Marks the folder as no longer trusted, if {@code trusted} is still what the store has of it. */
    synchronized void distrust(TrustedFolder trusted) {
        if (folders.contains(trusted)) {
            replace(with(trusted.untrusted()));
            saveWhatIsLeft();
        }
    }

    private synchronized void dropUntil(Instant moment) {
        List<TrustedFolder> later = folders.stream().filter(entry -> entry.at().isAfter(moment)).toList();
        if (later.size() < folders.size()) {
            LOG.log(Level.INFO, "Trust given before a device was revoked or the device list was emptied was taken back"
                    + " at start: {0} folders",
                    String.valueOf(folders.size() - later.size()));
            replace(later);
            saveWhatIsLeft();
        }
    }

    private List<TrustedFolder> with(TrustedFolder changed) {
        List<TrustedFolder> all = new ArrayList<>(folders);
        all.removeIf(entry -> entry.isOf(changed.adapter(), changed.folder()));
        all.add(changed);
        return all;
    }

    private void replace(List<TrustedFolder> changed) {
        folders = List.copyOf(changed);
        unsaved = true;
    }

    private void saveWhatIsLeft() {
        if (!unsaved) {
            return;
        }
        try {
            save();
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Trust taken back from a folder is not saved yet: " + LogText.cause(e));
        }
    }

    private void save() throws IOException {
        if (file != null) {
            file.write(new Content(folders));
        }
        unsaved = false;
    }
}
