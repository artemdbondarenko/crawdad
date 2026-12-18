package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;

/** Everything an agent reads from the working folder, in the order the owner sees ({@code TRUST-7}). */
record Configuration(List<ConfigurationItem> items) {

    private static final Comparator<String> NONE_FIRST = Comparator.nullsFirst(Comparator.naturalOrder());

    static final Comparator<ConfigurationItem> ORDER = Comparator.comparing(ConfigurationItem::kind)
            .thenComparing(ConfigurationItem::path)
            .thenComparing(ConfigurationItem::name, NONE_FIRST)
            .thenComparing(ConfigurationItem::fingerprint);

    Configuration {
        items = items.stream().sorted(ORDER).toList();
    }

    /** One SHA-256 of all items and all the owner is shown of them, whatever order the adapter lists them in. */
    String fingerprint() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            for (ConfigurationItem item : items) {
                write(out, item.kind().name());
                write(out, item.path());
                write(out, item.name());
                write(out, item.fingerprint());
                write(out, item.link() == null ? null : item.link().name());
                out.writeBoolean(item.checked());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Writing to memory cannot fail", e);
        }
        return ConfigurationItem.fingerprintOf(bytes.toByteArray());
    }

    /** With its length in front, so that no two lists of items give the same bytes. */
    private static void write(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(-1);
            return;
        }
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(text.length);
        out.write(text);
    }
}
