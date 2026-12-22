package io.github.artemdbondarenko.crawdad.service.speech;

import java.io.File;
import java.lang.ProcessBuilder.Redirect;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * How the process of the recognizer is started: the Java the service runs on, with the class path of the service. It
 * leaves no dump and no crash file, its folder is the data directory, and what it prints is thrown away
 * ({@code SPEECH-15}).
 */
final class RecognizerCommand {

    private RecognizerCommand() {}

    /** Runs {@code mainClass} of this program with {@code arguments} in {@code dataDirectory}. */
    static ProcessBuilder of(Class<?> mainClass, Path dataDirectory, String... arguments) {
        return of(System.getProperty("java.home"), System.getProperty("java.class.path"), mainClass, dataDirectory,
                arguments);
    }

    static ProcessBuilder of(String javaHome, String classPath, Class<?> mainClass, Path dataDirectory,
            String... arguments) {
        List<String> command = new ArrayList<>(List.of(
                // Not the java of PATH, which may be older.
                Path.of(javaHome, "bin", "java").toString(),
                "-Xmx64m",
                "-XX:-CreateCoredumpOnCrash",
                "-XX:+SuppressFatalErrorMessage",
                // The manifest of the jar allows it only for java -jar.
                "--enable-native-access=ALL-UNNAMED",
                "-cp", absolute(classPath),
                mainClass.getName()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(dataDirectory.toFile())
                .redirectError(Redirect.DISCARD);
        // Variables such as JAVA_TOOL_OPTIONS and LD_PRELOAD would change the process.
        builder.environment().clear();
        // Without a locale Java could not open a path that is not ASCII, such as a home folder with such a name.
        builder.environment().put("LC_ALL", "C.UTF-8");
        return builder;
    }

    /** The process runs in another folder than the service, so a relative part would lead nowhere. */
    private static String absolute(String classPath) {
        return Stream.of(classPath.split(Pattern.quote(File.pathSeparator)))
                .map(part -> Path.of(part).toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator));
    }
}
