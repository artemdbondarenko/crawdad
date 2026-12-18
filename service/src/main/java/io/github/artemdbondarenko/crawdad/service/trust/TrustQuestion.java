package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TrustItem;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/**
 * What the owner is asked to trust, from one listing of the configuration: every page comes from it, whatever happens
 * in the folder meanwhile ({@code TRUST-6}).
 */
public final class TrustQuestion {

    /** The largest message ({@code MSG-1}). */
    static final int PAGE_BYTES = 64 * 1024;

    private final String adapter;
    private final String folder;
    private final String fingerprint;
    private final int unchanged;
    /** The items of each page; one page without items when nothing changed. */
    private final List<List<TrustItem>> pages = new ArrayList<>();

    /** Fails when an item does not fit a page alone: what cannot be shown cannot be trusted. */
    TrustQuestion(String adapter, String folder, String fingerprint, ConfigurationDiff diff)
            throws RepositoryConfigurationException {
        this.adapter = adapter;
        this.folder = folder;
        this.fingerprint = fingerprint;
        this.unchanged = diff.unchanged();
        // With the longest cursor there can be, so that the real one fits too.
        int empty = size(new FolderTrustPage(adapter, folder, fingerprint, unchanged, List.of(),
                String.valueOf(Integer.MAX_VALUE)));
        List<TrustItem> page = new ArrayList<>();
        int used = empty;
        for (ConfigurationDiff.Change change : diff.changes()) {
            TrustItem item = shown(change);
            int bytes = size(new FolderTrustPage(adapter, folder, fingerprint, unchanged, List.of(item),
                    String.valueOf(Integer.MAX_VALUE))) - empty;
            if (empty + bytes > PAGE_BYTES) {
                throw new RepositoryConfigurationException("An item of the kind " + item.kind()
                        + " in the configuration has a path or a name too long to show");
            }
            // One byte more for the comma between two items.
            if (used + bytes + 1 > PAGE_BYTES && !page.isEmpty()) {
                pages.add(List.copyOf(page));
                page.clear();
                used = empty;
            }
            page.add(item);
            used += bytes + 1;
        }
        pages.add(List.copyOf(page));
    }

    /**
     * The first page for null, or the one that {@code cursor} of the page before names.
     *
     * @throws IllegalArgumentException when no page of this question gave the cursor
     */
    public FolderTrustPage page(String cursor) {
        // The cursor of a page is its number; the first page has none.
        int index = cursor == null ? 0 : IntStream.range(1, pages.size())
                .filter(number -> cursor.equals(String.valueOf(number)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown cursor"));
        return new FolderTrustPage(adapter, folder, fingerprint, unchanged, pages.get(index),
                index + 1 < pages.size() ? String.valueOf(index + 1) : null);
    }

    private static TrustItem shown(ConfigurationDiff.Change change) {
        ConfigurationItem item = change.item();
        return new TrustItem(item.path(), lowerCase(item.kind()), item.name(), lowerCase(change.what()),
                item.link() == null ? null : lowerCase(item.link()), item.checked(), change.lines());
    }

    private static String lowerCase(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static int size(FolderTrustPage page) {
        return ProtocolCodec.write(page).getBytes(StandardCharsets.UTF_8).length;
    }
}
