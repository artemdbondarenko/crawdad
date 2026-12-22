package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechFiles.Archive;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechInstaller.InstallException;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechInstaller.Source;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * The owner's command {@code speech install} ({@code SPEECH-16}). It needs no running service, and a running one sees
 * the files with the next request.
 */
public final class InstallCommand {

    private InstallCommand() {}

    /**
     * Installs the recognizer in {@code dataDirectory} and tells the owner about it.
     *
     * @return whether the recognizer is in place now
     */
    public static boolean run(Path dataDirectory, PrintStream out, PrintStream err) {
        if (!SpeechFiles.supported()) {
            return unsupported(err);
        }
        return install(new SpeechFiles(dataDirectory), SpeechInstaller::overHttps, out, err);
    }

    static boolean unsupported(PrintStream err) {
        err.println("Voice input is not available on this system: its engine is offered for Linux on x86-64 only.");
        return false;
    }

    static boolean install(SpeechFiles files, Source source, PrintStream out, PrintStream err) {
        try {
            boolean downloaded = new SpeechInstaller(files, source).install(() -> announce(files, out));
            out.println(downloaded ? "Voice input is ready."
                    : "Voice input is ready: everything is in place, nothing was downloaded.");
            return true;
        } catch (InstallException e) {
            err.println(LogText.escape(e.getMessage()));
        } catch (IOException e) {
            err.println("crawdad speech install failed: " + LogText.cause(e));
        }
        return false;
    }

    private static void announce(SpeechFiles files, PrintStream out) {
        List<Archive> archives = files.set().archives();
        out.println("Downloading " + megabytes(archives.stream().mapToLong(Archive::size).sum()) + " into "
                + LogText.escape(files.root().toString()) + ":");
        for (Archive archive : archives) {
            out.println("- " + archive.contents() + ", " + megabytes(archive.size()));
            out.println("  " + archive.address());
        }
        out.println("The texts of the licenses are kept next to the files. This can take several minutes.");
        out.flush();
    }

    private static String megabytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }
}
