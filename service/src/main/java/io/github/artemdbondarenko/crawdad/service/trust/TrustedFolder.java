package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What the service keeps of a folder the owner trusted for an adapter ({@code TRUST-9}). {@code trusted} turns false
 * when a check finds a change; the items stay, to show what changed since. {@code device} is the id of the paired
 * device the answer came from.
 */
record TrustedFolder(
        String adapter,
        String folder,
        Identity identity,
        boolean trusted,
        List<ConfigurationItem> items,
        String device,
        Instant at) {

    /** The folder itself, not its path: another folder in its place has another inode. */
    record Identity(long fileSystem, long inode) {
        static Identity of(Path folder) throws IOException {
            Map<String, Object> attributes = Files.readAttributes(folder, "unix:dev,ino");
            return new Identity((Long) attributes.get("dev"), (Long) attributes.get("ino"));
        }
    }

    TrustedFolder {
        Objects.requireNonNull(adapter, "adapter");
        Objects.requireNonNull(folder, "folder");
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(at, "at");
        items = List.copyOf(items);
    }

    TrustedFolder untrusted() {
        return new TrustedFolder(adapter, folder, identity, false, items, device, at);
    }

    boolean isOf(String otherAdapter, String otherFolder) {
        return adapter.equals(otherAdapter) && folder.equals(otherFolder);
    }

    /** Leaves out what is in the repository ({@code TRUST-11}). */
    @Override
    public String toString() {
        return "TrustedFolder[adapter=" + adapter + ", trusted=" + trusted + ", items=" + items.size() + "]";
    }
}
