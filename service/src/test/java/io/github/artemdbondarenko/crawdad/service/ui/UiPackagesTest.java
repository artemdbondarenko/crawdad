package io.github.artemdbondarenko.crawdad.service.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import io.github.artemdbondarenko.crawdad.service.ui.UiPackages.OwnPackage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which UI package is active after start ({@code UIPKG-1}–{@code UIPKG-3}). */
class UiPackagesTest {

    @TempDir
    Path data;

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
    private final Logger log = Logger.getLogger(UiPackages.class.getName());

    private Path ui;

    @BeforeEach
    void collectLog() {
        log.addHandler(collect);
        ui = data.resolve("ui");
    }

    @AfterEach
    void stopCollecting() {
        log.removeHandler(collect);
    }

    @Test
    @Tag("UIPKG-2")
    @Tag("UIPKG-3")
    @Tag("LOG-2")
    void usesTheBuiltInPackageWithoutTheFolder() {
        assertThat(UiPackages.choose(ui)).isEmpty();

        assertThat(messages(Level.INFO)).containsExactly("UI package: the built-in default");
        assertThat(ui).doesNotExist();
    }

    @Test
    @Tag("UIPKG-2")
    void usesTheBuiltInPackageForAnEmptyFolderOrAFile() throws IOException {
        Files.createDirectory(ui);
        assertThat(UiPackages.choose(ui)).isEmpty();

        Path file = Files.writeString(data.resolve("ui-file"), "not a folder");
        assertThat(UiPackages.choose(file)).isEmpty();
        assertThat(messages(Level.WARNING)).isEmpty();
    }

    @Test
    @Tag("UIPKG-2")
    @Tag("UIPKG-3")
    @Tag("LOG-2")
    void choosesCurrentAmongSeveral() throws IOException {
        Files.createDirectories(ui.resolve("dark"));
        Files.createDirectories(ui.resolve("current"));
        Files.createDirectories(ui.resolve("light"));

        assertThat(UiPackages.choose(ui)).contains(new OwnPackage("current", ui.resolve("current")));
        assertThat(messages(Level.INFO)).containsExactly("UI package: current");
        assertThat(messages(Level.WARNING)).isEmpty();
    }

    @Test
    @Tag("UIPKG-2")
    void choosesTheOnlySubfolderAndIgnoresFiles() throws IOException {
        Files.createDirectories(ui.resolve("dark"));
        Files.writeString(ui.resolve("notes.txt"), "a file is not a package");

        assertThat(UiPackages.choose(ui)).contains(new OwnPackage("dark", ui.resolve("dark")));
        assertThat(messages(Level.INFO)).containsExactly("UI package: dark");
    }

    @Test
    @Tag("UIPKG-2")
    void neverChoosesASubfolderThatIsALink() throws IOException {
        Path elsewhere = Files.createDirectories(data.resolve("elsewhere"));
        Files.createDirectories(ui);
        Files.createSymbolicLink(ui.resolve("current"), elsewhere);

        // The only folder is a link: nothing to choose.
        assertThat(UiPackages.choose(ui)).isEmpty();

        // A link named current does not win over the only real folder either.
        Files.createDirectory(ui.resolve("dark"));
        assertThat(UiPackages.choose(ui)).contains(new OwnPackage("dark", ui.resolve("dark")));
    }

    @Test
    @Tag("UIPKG-2")
    @Tag("LOG-2")
    void usesTheBuiltInPackageAndWarnsForSeveralWithoutCurrent() throws IOException {
        Files.createDirectories(ui.resolve("dark"));
        Files.createDirectories(ui.resolve("light"));

        assertThat(UiPackages.choose(ui)).isEmpty();

        assertThat(messages(Level.WARNING)).containsExactly(
                "Several UI packages and no current in " + ui + "; the built-in package is used");
        assertThat(messages(Level.INFO)).containsExactly("UI package: the built-in default");
    }

    @Test
    @Tag("UIPKG-2")
    void usesTheBuiltInPackageAndWarnsWhenTheFolderCannotBeRead() throws IOException {
        Files.createDirectories(ui.resolve("dark"));
        Files.setPosixFilePermissions(ui, PosixFilePermissions.fromString("-wx------"));
        try {
            assumeThat(Files.isReadable(ui)).as("the user can read any folder, as root does").isFalse();

            assertThat(UiPackages.choose(ui)).isEmpty();

            assertThat(messages(Level.WARNING)).singleElement().asString()
                    .startsWith("Cannot read the folder of UI packages " + ui);
        } finally {
            Files.setPosixFilePermissions(ui, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    @Tag("UIPKG-1")
    void changesNothingInTheFolder() throws IOException {
        Files.createDirectories(ui.resolve("current"));
        Files.writeString(ui.resolve("current/layout.json"), "{}");
        Files.createDirectories(ui.resolve("dark"));
        FileTime past = FileTime.fromMillis(1_000_000_000_000L);
        for (Path path : List.of(ui.resolve("current/layout.json"), ui.resolve("current"), ui.resolve("dark"), ui)) {
            Files.setLastModifiedTime(path, past);
        }
        Map<Path, FileTime> before = snapshot();

        Optional<OwnPackage> chosen = UiPackages.choose(ui);

        assertThat(chosen).isPresent();
        assertThat(snapshot()).isEqualTo(before);
    }

    private Map<Path, FileTime> snapshot() throws IOException {
        try (Stream<Path> paths = Files.walk(ui)) {
            return paths.collect(Collectors.toMap(path -> path, path -> {
                try {
                    return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
    }

    private List<String> messages(Level level) {
        return records.stream().filter(record -> record.getLevel() == level).map(LogRecord::getMessage).toList();
    }
}
