package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.Archive;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.InstalledFile;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.storage.InstanceLock;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

/**
 * Downloads the engine and the model and installs them all at once ({@code SPEECH-17}): the files are gathered and
 * checked in a temporary folder next to the installed ones, which then takes their place. Only files of the list are
 * written, under the names of the list, so nothing else in an archive reaches the disk.
 */
final class SpeechInstaller {

    /**
     * The licenses of the engine, kept next to it: its archive has none. They are the files of these names in the
     * sources of sherpa-onnx 2.0.4 and of onnxruntime 1.28.2, which is inside it.
     */
    static final List<String> ENGINE_LICENSES = List.of("sherpa-onnx-LICENSE.txt", "onnxruntime-LICENSE.txt",
            "onnxruntime-ThirdPartyNotices.txt");

    private static final Duration LONGEST_SILENCE = Duration.ofMinutes(1);
    private static final String TEMPORARY = ".installing-";

    /** Opens what is at an address; tests give one that reads from a server of their own. */
    @FunctionalInterface
    interface Source {
        InputStream open(URI address) throws IOException;
    }

    /** The files could not be installed; the message is for the owner. */
    static final class InstallException extends IOException {

        private static final long serialVersionUID = 1L;

        InstallException(String message) {
            super(message);
        }

        InstallException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final SpeechFiles files;
    private final Source source;

    SpeechInstaller(SpeechFiles files, Source source) {
        this.files = Objects.requireNonNull(files, "files");
        this.source = Objects.requireNonNull(source, "source");
    }

    /**
     * Installs what is missing or damaged and removes other versions. When it fails, what was installed stays and what
     * was downloaded is removed; what a killed installation left is removed by the next one.
     *
     * @param beforeDownload called before the first download, and not at all when everything is in place
     * @return whether anything was downloaded: false when everything is in place
     * @throws InstallException when a download fails, a checksum is wrong or another installation is running
     */
    boolean install(Runnable beforeDownload) throws IOException {
        // Also creates the folder, open to the owner only.
        try (InstanceLock lock = InstanceLock.acquire(files.root())) {
            deleteLeftovers();
            boolean download = files.firstDamaged().isPresent();
            if (download) {
                beforeDownload.run();
                Path temporary = Files.createTempDirectory(files.root(), TEMPORARY);
                try {
                    gather(temporary);
                    putInPlace(temporary);
                } finally {
                    delete(temporary);
                }
            }
            deleteOtherVersions();
            return download;
        } catch (InstanceLock.AlreadyRunningException e) {
            throw new InstallException("Another installation of the recognizer is running", e);
        }
    }

    private void gather(Path folder) throws IOException {
        for (Archive archive : files.set().archives()) {
            Path packed = folder.resolve("archive");
            download(archive, packed);
            unpack(archive, packed, folder);
            Files.delete(packed);
        }
        for (String license : ENGINE_LICENSES) {
            try (InputStream in = SpeechInstaller.class.getResourceAsStream("/speech/licenses/" + license)) {
                DataDirectory.writeAtomically(folder.resolve(license), in.readAllBytes());
            }
        }
    }

    private void download(Archive archive, Path target) throws IOException {
        try (InputStream in = source.open(archive.address())) {
            copy(in, target, archive.address().toString(), archive.size(), archive.sha256());
        } catch (InstallException e) {
            throw e;
        } catch (IOException e) {
            throw new InstallException("Could not download " + archive.address() + ": " + reason(e), e);
        }
    }

    private static String reason(IOException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static void unpack(Archive archive, Path packed, Path folder) throws IOException {
        Map<String, InstalledFile> wanted = new HashMap<>();
        archive.files().forEach(file -> wanted.put(file.name(), file));
        try (TarArchiveInputStream tar = new TarArchiveInputStream(new BZip2CompressorInputStream(
                new BufferedInputStream(Files.newInputStream(packed)), true))) {
            for (TarArchiveEntry entry = tar.getNextEntry(); entry != null; entry = tar.getNextEntry()) {
                InstalledFile file = isRegularFile(entry) ? wanted.remove(lastName(entry.getName())) : null;
                if (file != null) {
                    copy(tar, folder.resolve(file.name()), file.name(), file.size(), file.sha256());
                }
            }
        }
        if (!wanted.isEmpty()) {
            throw new InstallException(archive.address() + " does not contain " + String.join(", ", wanted.keySet()));
        }
    }

    /** {@link TarArchiveEntry#isFile()} says so of links too. */
    private static boolean isRegularFile(TarArchiveEntry entry) {
        return entry.getLinkFlag() == TarConstants.LF_NORMAL || entry.getLinkFlag() == TarConstants.LF_OLDNORM;
    }

    private static String lastName(String entry) {
        return entry.substring(entry.lastIndexOf('/') + 1);
    }

    /** Writes the stream to the file, but fails when it is not what the list says; never writes more than its size. */
    private static void copy(InputStream in, Path target, String name, long size, String sha256) throws IOException {
        DataDirectory.writeAtomically(target, out -> {
            MessageDigest digest = SpeechFiles.sha256();
            byte[] buffer = new byte[1 << 16];
            long left = size;
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                left -= read;
                if (left < 0) {
                    break;
                }
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
            if (left != 0 || !HexFormat.of().formatHex(digest.digest()).equals(sha256)) {
                throw new InstallException("The checksum of " + name + " is wrong: it is not the file Crawdad expects");
            }
        });
    }

    /** One move when nothing is installed; a damaged folder of this version is moved away first, and back on failure. */
    private void putInPlace(Path gathered) throws IOException {
        Path folder = files.folder();
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(gathered, folder, StandardCopyOption.ATOMIC_MOVE);
            return;
        }
        Path aside = Files.createTempDirectory(files.root(), TEMPORARY);
        Path damaged = aside.resolve("damaged");
        Files.move(folder, damaged, StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.move(gathered, folder, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(damaged, folder, StandardCopyOption.ATOMIC_MOVE);
            throw e;
        } finally {
            delete(aside);
        }
    }

    private void deleteLeftovers() throws IOException {
        for (Path entry : entries()) {
            if (entry.getFileName().toString().startsWith(TEMPORARY)) {
                delete(entry);
            }
        }
    }

    private void deleteOtherVersions() throws IOException {
        for (Path entry : entries()) {
            if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS) && !entry.equals(files.folder())) {
                delete(entry);
            }
        }
    }

    private List<Path> entries() throws IOException {
        try (Stream<Path> entries = Files.list(files.root())) {
            return entries.toList();
        }
    }

    /** Deletes a folder with everything in it, if it is there; links are deleted, not followed. */
    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) {
                    throw failure;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static InputStream overHttps(URI address) throws IOException {
        if (!"https".equals(address.getScheme())) {
            throw new IOException("the address is not https");
        }
        return get(address);
    }

    static InputStream get(URI address) throws IOException {
        return get(address, LONGEST_SILENCE);
    }

    /**
     * Follows redirects, except from {@code https} to {@code http}.
     *
     * @param silence how long the server may send nothing before the download fails
     */
    static InputStream get(URI address, Duration silence) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(address).timeout(Duration.ofMinutes(1)).build();
        // Closed by the end of the process: closing it here would wait for the body, which is read later.
        HttpClient client = HttpClient.newBuilder().followRedirects(Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30)).build();
        HttpResponse<InputStream> response;
        try {
            response = client.send(request, BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
        if (response.statusCode() != 200) {
            response.body().close();
            throw new IOException("the server answered " + response.statusCode());
        }
        return new WatchedStream(response.body(), silence);
    }

    /** A download that ends with a failure when nothing comes for too long, though the connection does not break. */
    private static final class WatchedStream extends FilterInputStream {

        private final Duration silence;
        private final ScheduledExecutorService watch = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("speech-download").factory());
        private volatile boolean silent;

        WatchedStream(InputStream body, Duration silence) {
            super(body);
            this.silence = silence;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            ScheduledFuture<?> alarm = watch.schedule(this::giveUp, silence.toMillis(), TimeUnit.MILLISECONDS);
            try {
                int read = super.read(buffer, offset, length);
                if (!silent) {
                    return read;
                }
            } catch (IOException e) {
                if (!silent) {
                    throw e;
                }
            } finally {
                alarm.cancel(false);
            }
            throw new IOException("the server sent nothing for " + silence.toSeconds() + " seconds");
        }

        /** Closing the body wakes the read that waits for it. */
        private void giveUp() {
            silent = true;
            try {
                in.close();
            } catch (IOException e) {
                // The read tells the owner why.
            }
        }

        @Override
        public void close() throws IOException {
            watch.shutdownNow();
            super.close();
        }
    }
}
