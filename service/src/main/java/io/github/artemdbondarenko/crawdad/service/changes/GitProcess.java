package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ProcessBuilder.Redirect;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Runs git for one count, with an environment of its own and within the limits of {@code CHG-9}. Arguments are seen by
 * every user of the machine, so no path of the owner is among them.
 */
final class GitProcess {

    static final long MEMORY = 1024L * 1024 * 1024;
    static final int OUTPUT = 64 * 1024 * 1024;

    /** Everything git gets from its environment, before the places of one call. No program and no network. */
    private static final Map<String, String> ENVIRONMENT = Map.ofEntries(
            Map.entry("PATH", "/usr/bin:/bin"),
            Map.entry("LC_ALL", "C.UTF-8"),
            Map.entry("HOME", "/nonexistent"),
            Map.entry("GIT_CONFIG_NOSYSTEM", "1"),
            Map.entry("GIT_CONFIG_GLOBAL", "/dev/null"),
            Map.entry("GIT_ATTR_NOSYSTEM", "1"),
            Map.entry("GIT_NO_LAZY_FETCH", "1"),
            Map.entry("GIT_NO_REPLACE_OBJECTS", "1"),
            Map.entry("GIT_OPTIONAL_LOCKS", "0"),
            Map.entry("GIT_LITERAL_PATHSPECS", "1"),
            Map.entry("GIT_TERMINAL_PROMPT", "0"));
    /** Limits the memory and becomes git; what git maps from files is not counted. */
    private static final String LIMITED = "ulimit -d \"$0\" && exec \"$@\"";

    private static final ScheduledExecutorService ENDS = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("changes-deadline").factory());

    /** What git printed, and how it ended. */
    record Output(int code, byte[] out, byte[] err) {}

    private final Path program;
    private final Deadline deadline;
    private final long memory;
    private int outputLeft;

    GitProcess(Path program, Deadline deadline) {
        this(program, deadline, MEMORY, OUTPUT);
    }

    GitProcess(Path program, Deadline deadline, long memory, int output) {
        this.program = program;
        this.deadline = deadline;
        this.memory = memory;
        this.outputLeft = output;
    }

    /** What a git that succeeds prints; {@code places} change the environment, {@code null} takes a name out of it. */
    byte[] run(Path folder, Map<String, String> places, byte[] input, String... arguments) throws IOException {
        Output output = end(folder, places, input, arguments);
        if (output.code() != 0) {
            throw new IOException("git " + arguments[0] + " ended with " + output.code());
        }
        return output.out();
    }

    /** Runs git to its end, whatever that is. */
    Output end(Path folder, Map<String, String> places, byte[] input, String... arguments) throws IOException {
        try (Talk git = talk(folder, places, Redirect.PIPE, arguments)) {
            FutureTask<byte[]> errors = new FutureTask<>(() -> rest(git.process.getErrorStream(), OUTPUT));
            Thread.ofVirtual().start(errors);
            Thread.ofVirtual().start(() -> {
                try (OutputStream in = git.input()) {
                    in.write(input);
                } catch (IOException e) {
                    // Git ended without reading all of it: its code tells the rest.
                }
            });
            byte[] out = rest(git.output(), outputLeft);
            byte[] err = errors.get();
            outputLeft -= out.length + err.length;
            int code = git.process.waitFor();
            deadline.check();
            if (outputLeft < 0) {
                throw new IOException("git printed too much");
            }
            return new Output(code, out, err);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        }
    }

    private byte[] rest(InputStream stream, int limit) throws IOException {
        byte[] bytes;
        try {
            bytes = stream.readNBytes(limit + 1);
        } catch (IOException e) {
            deadline.check();
            throw e;
        }
        if (bytes.length > limit) {
            throw new IOException("git printed too much");
        }
        return bytes;
    }

    /** Starts a git that answers one question after another; it is ended with the count at the latest. */
    Talk talk(Path folder, Map<String, String> places, String... arguments) throws IOException {
        return talk(folder, places, Redirect.DISCARD, arguments);
    }

    private Talk talk(Path folder, Map<String, String> places, Redirect errors, String... arguments)
            throws IOException {
        deadline.check();
        List<String> command = new ArrayList<>(List.of("/bin/sh", "-c", LIMITED, String.valueOf(memory / 1024),
                program.toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).directory(folder.toFile()).redirectError(errors);
        builder.environment().clear();
        builder.environment().putAll(ENVIRONMENT);
        places.forEach((name, value) -> {
            if (value == null) {
                builder.environment().remove(name);
            } else {
                builder.environment().put(name, value);
            }
        });
        Process process = builder.start();
        deadline.started(process);
        return new Talk(process, deadline, ENDS.schedule(process::destroyForcibly, Math.max(0, deadline.nanosLeft()),
                TimeUnit.NANOSECONDS));
    }

    /** A git that is running. */
    static final class Talk implements AutoCloseable {

        private final Process process;
        private final Deadline deadline;
        private final ScheduledFuture<?> end;

        private Talk(Process process, Deadline deadline, ScheduledFuture<?> end) {
            this.process = process;
            this.deadline = deadline;
            this.end = end;
        }

        OutputStream input() {
            return process.getOutputStream();
        }

        InputStream output() {
            return process.getInputStream();
        }

        @Override
        public void close() {
            end.cancel(false);
            process.destroyForcibly();
            deadline.over(process);
        }
    }
}
