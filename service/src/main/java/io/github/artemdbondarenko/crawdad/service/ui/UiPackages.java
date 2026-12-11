package io.github.artemdbondarenko.crawdad.service.ui;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Chooses the active UI package at start ({@code UIPKG-2}): {@code ui/current/}, otherwise the only subfolder of
 * {@code ui/}, otherwise the built-in {@code default}. A subfolder that is a symbolic link is never chosen. The
 * choice is written as INFO ({@code UIPKG-3}); the folder is only read, never created or changed ({@code UIPKG-1}).
 */
public final class UiPackages {

    public static final String CURRENT = "current";

    private static final Logger LOG = System.getLogger(UiPackages.class.getName());

    /** A package of the owner: its name, the name of its subfolder, and that folder. */
    public record OwnPackage(String name, Path folder) {

        public OwnPackage {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(folder, "folder");
        }
    }

    private UiPackages() {}

    /** The owner's package in {@code ui}, the folder of packages; empty when {@code default} is used. */
    public static Optional<OwnPackage> choose(Path ui) {
        Optional<OwnPackage> chosen = find(ui);
        LOG.log(Level.INFO, chosen.map(own -> "UI package: " + LogText.safe(own.name()))
                .orElse("UI package: the built-in default"));
        return chosen;
    }

    private static Optional<OwnPackage> find(Path ui) {
        List<Path> folders;
        try {
            folders = subfolders(ui);
        } catch (NoSuchFileException | NotDirectoryException e) {
            return Optional.empty();
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Cannot read the folder of UI packages " + LogText.safe(ui.toString())
                    + "; the built-in package is used: " + LogText.cause(e));
            return Optional.empty();
        }
        for (Path folder : folders) {
            if (folder.getFileName().toString().equals(CURRENT)) {
                return Optional.of(new OwnPackage(CURRENT, folder));
            }
        }
        if (folders.size() == 1) {
            Path only = folders.getFirst();
            return Optional.of(new OwnPackage(only.getFileName().toString(), only));
        }
        if (folders.size() > 1) {
            LOG.log(Level.WARNING, "Several UI packages and no " + CURRENT + " in " + LogText.safe(ui.toString())
                    + "; the built-in package is used");
        }
        return Optional.empty();
    }

    /** The subfolders of {@code ui} that are folders themselves, not links to one. */
    private static List<Path> subfolders(Path ui) throws IOException {
        List<Path> folders = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(ui)) {
            for (Path entry : entries) {
                if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    folders.add(entry);
                }
            }
        }
        return folders;
    }
}
