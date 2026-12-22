package io.github.artemdbondarenko.crawdad.service.speech;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;

/** What the process of the recognizer asks of Linux for itself ({@code SPEECH-15}); Java has no call for these. */
final class ProcessGuard {

    private static final int O_WRONLY = 1;
    private static final int PR_SET_DUMPABLE = 4;
    private static final int PRIO_PROCESS = 0;
    /** Half way to the lowest priority, 19. */
    private static final int LOWER_PRIORITY = 10;

    private ProcessGuard() {}

    /** Sends whatever is written to the standard output and the error output, also by native code, nowhere. */
    static void throwOutputAway() throws IOException {
        MethodHandle open = function("open", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT),
                Linker.Option.firstVariadicArg(2));
        MethodHandle dup2 = function("dup2", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment nowhere = arena.allocateFrom("/dev/null");
            int descriptor = checked("open", (int) open.invokeExact(nowhere, O_WRONLY));
            checked("dup2", (int) dup2.invokeExact(descriptor, 1));
            checked("dup2", (int) dup2.invokeExact(descriptor, 2));
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    /** No memory dump, and no reading of the memory by other processes; {@code /proc/self/fd} is closed after it. */
    static void forbidDumps() throws IOException {
        MethodHandle prctl = function("prctl",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG),
                Linker.Option.firstVariadicArg(1));
        try {
            checked("prctl", (int) prctl.invokeExact(PR_SET_DUMPABLE, 0L, 0L, 0L, 0L));
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    /** Lowers the priority of this thread and of those it starts, which is how Linux counts it. */
    static void lowerPriority() throws IOException {
        MethodHandle setpriority = function("setpriority",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT));
        try {
            checked("setpriority", (int) setpriority.invokeExact(PRIO_PROCESS, 0, LOWER_PRIORITY));
        } catch (Throwable e) {
            throw failed(e);
        }
    }

    private static MethodHandle function(String name, FunctionDescriptor type, Linker.Option... options)
            throws IOException {
        Linker linker = Linker.nativeLinker();
        return linker.downcallHandle(linker.defaultLookup().find(name)
                .orElseThrow(() -> new IOException("No " + name + " in the C library")), type, options);
    }

    private static int checked(String name, int result) throws IOException {
        if (result < 0) {
            throw new IOException(name + " failed");
        }
        return result;
    }

    private static IOException failed(Throwable e) {
        return e instanceof IOException known ? known : new IOException(e);
    }
}
