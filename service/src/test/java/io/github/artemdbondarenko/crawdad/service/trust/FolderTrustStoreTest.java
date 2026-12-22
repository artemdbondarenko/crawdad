package io.github.artemdbondarenko.crawdad.service.trust;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.trust.TrustedFolder.Identity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FolderTrustStoreTest {

    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");
    private static final String PRINT = "0".repeat(64);

    @TempDir
    Path temp;

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Handler collect = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };
    // Held in a field: java.util.logging keeps loggers only weakly.
    private final Logger log = Logger.getLogger("io.github.artemdbondarenko.crawdad.service");
    private DataDirectory directory;
    private Path file;
    private FolderTrustStore store;

    @BeforeEach
    void openStore() throws IOException {
        log.addHandler(collect);
        directory = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        file = directory.data().resolve("folder-trust.json");
        store = open(null);
    }

    @AfterEach
    void stopCollecting() {
        log.removeHandler(collect);
    }

    @Test
    @Tag("TRUST-9")
    void keepsWhatTheOwnerTrustedInAPrivateFile() throws IOException {
        TrustedFolder trusted = new TrustedFolder("fake", "/src/a", new Identity(7, 8), true, List.of(
                new ConfigurationItem("FAKE.md", Kind.INSTRUCTIONS, null, PRINT, Link.INSIDE, true, "Be brief.")), "d1",
                AT);

        assertThat(store.trust(trusted, 0)).isTrue();

        assertThat(file).hasContent("{\"version\":1,\"folders\":[{\"adapter\":\"fake\",\"folder\":\"/src/a\","
                + "\"identity\":{\"file_system\":7,\"inode\":8},\"trusted\":true,\"items\":[{\"path\":\"FAKE.md\","
                + "\"kind\":\"INSTRUCTIONS\",\"name\":null,\"fingerprint\":\"" + PRINT + "\",\"link\":\"INSIDE\","
                + "\"checked\":true,\"text\":\"Be brief.\"}],\"device\":\"d1\",\"at\":\"2026-12-12T10:00:00Z\"}]}");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        assertThat(open(null).find("fake", "/src/a")).contains(trusted);
        assertThat(trusted.toString()).doesNotContain("FAKE.md", "/src/a", "brief", PRINT);
    }

    @Test
    @Tag("TRUST-9")
    void everyPairHasItsOwnTrustAndANewOneReplacesTheOld() throws IOException {
        store.trust(trusted("fake", "/src/a", AT), 0);
        store.trust(trusted("fake", "/src/b", AT), 0);
        store.trust(trusted("codex", "/src/a", AT), 0);
        store.trust(trusted("fake", "/src/a", AT.plusSeconds(1)), 0);
        store.distrust(trusted("fake", "/src/b", AT));

        for (FolderTrustStore read : List.of(store, open(null))) {
            assertThat(read.find("fake", "/src/a")).contains(trusted("fake", "/src/a", AT.plusSeconds(1)));
            assertThat(read.find("fake", "/src/b")).contains(trusted("fake", "/src/b", AT).untrusted());
            assertThat(read.find("codex", "/src/a")).contains(trusted("codex", "/src/a", AT));
            assertThat(read.find("codex", "/src/b")).isEmpty();
        }
    }

    @Test
    @Tag("TRUST-8")
    void trustGivenMeanwhileIsNotTakenBackByAnOlderCheck() throws IOException {
        TrustedFolder old = trusted("fake", "/src/a", AT);
        TrustedFolder given = trusted("fake", "/src/a", AT.plusSeconds(1));
        store.trust(old, 0);
        store.trust(given, 0);

        store.distrust(old);

        assertThat(store.find("fake", "/src/a")).contains(given);
    }

    @Test
    @Tag("TRUST-10")
    void takingAllTrustBackDeletesWhatWasKept() throws IOException {
        store.trust(trusted("fake", "/src/a", AT), 0);
        store.trust(trusted("codex", "/src/b", AT), 0);

        assertThat(store.takeBackAll()).isEqualTo(2);

        assertThat(file).hasContent("{\"version\":1,\"folders\":[]}");
        assertThat(store.find("fake", "/src/a")).isEmpty();
        assertThat(store.takenBack()).isEqualTo(1);
        assertThat(store.trust(trusted("fake", "/src/a", AT), 0)).isFalse();
        assertThat(store.find("fake", "/src/a")).isEmpty();
    }

    @Test
    @Tag("TRUST-10")
    void trustGivenBeforeTheLatestRevocationIsDeletedAtStart() throws IOException {
        store.trust(trusted("fake", "/src/before", AT.minusSeconds(1)), 0);
        store.trust(trusted("fake", "/src/same", AT), 0);
        store.trust(trusted("fake", "/src/after", AT.plusSeconds(1)), 0);

        open(AT);

        assertThat(records).extracting(new SimpleFormatter()::formatMessage)
                .containsExactly("Trust given before a device was revoked or the device list was emptied was taken back"
                        + " at start: 2 folders");
        FolderTrustStore later = open(null);
        assertThat(later.find("fake", "/src/before")).isEmpty();
        assertThat(later.find("fake", "/src/same")).isEmpty();
        assertThat(later.find("fake", "/src/after")).isPresent();
    }

    @Test
    @Tag("TRUST-10")
    @Tag("TRUST-3")
    void trustThatCannotBeSavedAsTakenBackIsGoneAndSavedLater() throws IOException {
        store.trust(trusted("fake", "/src/a", AT), 0);
        block();

        assertThat(store.takeBackAll()).isEqualTo(1);
        assertThat(store.find("fake", "/src/a")).isEmpty();

        unblock();
        store.find("fake", "/src/a");
        assertThat(file).hasContent("{\"version\":1,\"folders\":[]}");

        store.trust(trusted("fake", "/src/a", AT), 1);
        block();
        store.distrust(trusted("fake", "/src/a", AT));
        assertThat(store.find("fake", "/src/a").orElseThrow().trusted()).isFalse();
        assertThat(records).isNotEmpty().allMatch(record -> record.getLevel() == Level.WARNING
                && record.getMessage().startsWith("Trust taken back from a folder is not saved yet: "));
        unblock();
        store.find("fake", "/src/a");
        assertThat(open(null).find("fake", "/src/a").orElseThrow().trusted()).isFalse();
    }

    @Test
    @Tag("TRUST-9")
    void trustThatCannotBeSavedIsNotGiven() throws IOException {
        block();

        assertThatThrownBy(() -> store.trust(trusted("fake", "/src/a", AT), 0)).isInstanceOf(IOException.class);

        assertThat(store.find("fake", "/src/a")).isEmpty();
        unblock();
        store.find("fake", "/src/a");
        assertThat(file).doesNotExist();
    }

    @Test
    @Tag("TRUST-1")
    void aFileThatCannotBeUsedTrustsNothing() throws IOException {
        for (String content : List.of("my secret text", "{\"version\":2}", "{\"version\":1,\"folders\":[{\"adapter\":\"fake\"}]}",
                "{\"version\":1,\"folders\":[null]}")) {
            Files.writeString(file, content);

            assertThat(open(null).find("fake", "/src/a")).isEmpty();
            assertThat(file).hasContent(content);
        }
        String start = "The file " + file + " is not used: ";
        assertThat(records).extracting(LogRecord::getLevel).containsOnly(Level.WARNING);
        // The text of the file stays out of the log.
        assertThat(records).extracting(LogRecord::getMessage).containsExactly(
                start + "it is not what the service wrote", start + "its format version is not 1",
                start + "it is not what the service wrote", start + "it is not what the service wrote");
    }

    private FolderTrustStore open(Instant latestRevocation) throws IOException {
        return FolderTrustStore.in(directory, Optional.ofNullable(latestRevocation));
    }

    /** A folder in the place of the file: it cannot be replaced, also by root. */
    private void block() throws IOException {
        Files.deleteIfExists(file);
        Files.createDirectories(file.resolve("in-the-way"));
    }

    private void unblock() throws IOException {
        Files.delete(file.resolve("in-the-way"));
        Files.delete(file);
    }

    private static TrustedFolder trusted(String adapter, String folder, Instant at) {
        return new TrustedFolder(adapter, folder, new Identity(1, 2), true, List.of(), "d1", at);
    }
}
