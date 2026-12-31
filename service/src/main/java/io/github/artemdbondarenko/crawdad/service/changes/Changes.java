package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFile;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesList;
import io.github.artemdbondarenko.crawdad.service.adapter.ProtectedPaths;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.Recent;
import io.github.artemdbondarenko.crawdad.service.changes.Revisions.Revision;
import io.github.artemdbondarenko.crawdad.service.changes.Revisions.UnknownRevisionException;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The changes in the working folder as the connections see them: decides when to count ({@code CHG-4}), tells every
 * client of another result ({@code CHG-11}) and answers what they ask, while the folder is trusted ({@code CHG-13}).
 *
 * <p>The state is guarded by {@code this}, which is never held while counting or reading; a client is sent its
 * messages under it, so that they keep their order.
 */
public final class Changes implements AutoCloseable {

    /** How often to look while a client shows the changes, at most. */
    static final Duration POLL = Duration.ofSeconds(3);
    /** How many times longer than a count the pause after it is, unless something has happened. */
    private static final int PAUSE = 10;
    /** After so many counts in a row that did not succeed the pause is always the long one. */
    private static final int MANY_FAILURES = 2;
    private static final Duration LOG_PAUSE = Duration.ofMinutes(1);
    private static final Duration STOP_TIME = Duration.ofSeconds(5);

    private static final Logger LOG = System.getLogger(Changes.class.getName());

    /** What a connection is doing. */
    private static final class Client {
        private boolean isWatching;
        /** The file it asked for last, until that is answered. */
        private Deadline reading;
        /** Held while a file is read for it, so that there is one at a time. */
        private final Object turn = new Object();
    }

    private final Path workingFolder;
    private final Count count;
    private final Revisions revisions;
    private final InstantSource clock;
    private final Duration poll;
    private final boolean isHome;
    private final ScheduledThreadPoolExecutor worker;
    private final Map<ChangesClient, Client> clients = new LinkedHashMap<>();
    /** How many files each device, by its id, read since the log told of it, if that is less than a minute ago. */
    private final Map<String, Integer> reads = new HashMap<>();
    private boolean isTrusted;
    private boolean isClosed;
    /** Something may have changed since the last count began. */
    private boolean isDue;
    /** The count under way. */
    private Deadline counting;
    private Future<?> next;
    private Future<?> hourOver;
    private long lastEnd = System.nanoTime();
    private long took;
    private int failures;
    private ChangesState logged = ChangesState.COUNTING;

    /** {@code poll} is the shortest pause between two counts while a client shows the changes. */
    Changes(Path workingFolder, Count count, InstantSource clock, Duration poll) {
        this.workingFolder = workingFolder;
        this.count = count;
        this.revisions = new Revisions(count);
        this.clock = clock;
        this.poll = poll;
        this.isHome = count.isHome(workingFolder);
        this.worker = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon().name("crawdad-changes").factory());
        worker.setRemoveOnCancelPolicy(true);
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        revisions.forget(isHome ? ChangesState.HOME_FOLDER : ChangesState.UNTRUSTED);
    }

    /**
     * For {@code workingFolder}, keeping its files under {@code dataDirectory}; what an earlier run left there is
     * deleted ({@code CHG-15}). Nothing is counted before {@link #trustChanged}.
     */
    public static Changes in(Path workingFolder, Path dataDirectory) {
        RepositoryFinder finder = new RepositoryFinder(Path.of(System.getProperty("user.home")),
                ProtectedPaths.forThisMachine(dataDirectory), NativeFiles.user());
        InstantSource clock = InstantSource.system();
        Changes changes = new Changes(workingFolder,
                new Count(finder, System.getenv(), dataDirectory.resolve("changes"), Count.TIME, clock), clock,
                POLL);
        changes.worker.execute(changes::clear);
        return changes;
    }

    /** For a start that does not say what the working folder is: nothing is ever counted. */
    public static Changes none() {
        Path everything = Path.of("/");
        RepositoryFinder finder = new RepositoryFinder(everything, List.of(), NativeFiles.user());
        InstantSource clock = InstantSource.system();
        return new Changes(everything,
                new Count(finder, Map.of(), Path.of("/nonexistent/changes"), Count.TIME, clock), clock, POLL);
    }

    /** Tells {@code client} what is known; from now on it hears of every other result. */
    public synchronized void connected(ChangesClient client) {
        if (isClosed) {
            return;
        }
        forgetOld();
        if (clients.isEmpty()) {
            isDue = true;
        }
        clients.put(client, new Client());
        client.send(ChangesMessages.changed(revisions.current()));
        plan();
    }

    public synchronized void disconnected(ChangesClient client) {
        Client gone = clients.remove(client);
        if (gone != null) {
            endReading(gone);
            plan();
        }
    }

    /** A tool call or an answer of the agent has ended. */
    public synchronized void workEnded() {
        isDue = true;
        plan();
    }

    /**
     * The owner trusts the folder from now on, or does not. Without the trust everything that was found is forgotten
     * and deleted; this does not wait for a count to end.
     */
    public synchronized void trustChanged(boolean trusted) {
        if (trusted == isTrusted || isClosed) {
            return;
        }
        isTrusted = trusted;
        if (isHome) {
            return;
        }
        if (trusted) {
            isDue = true;
            revisions.forget(ChangesState.COUNTING);
        } else {
            endAll();
            logged = ChangesState.UNTRUSTED;
            failures = 0;
            revisions.forget(ChangesState.UNTRUSTED);
            worker.execute(this::clear);
        }
        tell();
        plan();
    }

    /** Whether the owner can see the changes on {@code client}. */
    public synchronized void watch(ChangesClient client, boolean open) {
        Client watching = clients.get(client);
        if (watching != null) {
            watching.isWatching = open;
            plan();
        }
    }

    /** Sends {@code client} a page of what a revision lists. */
    public synchronized void list(ChangesClient client, ChangesList asked) {
        if (!mayAsk(client)) {
            return;
        }
        ProtocolMessage answer;
        try {
            answer = ChangesMessages.page(revisions.find(asked.revision()), asked.cursor())
                    .orElseGet(Changes::unknownCursor);
        } catch (UnknownRevisionException e) {
            answer = unknownRevision();
        }
        client.send(answer);
    }

    /**
     * Sends {@code client} a page of the lines of a file, from a thread of its own. The file it asked for before is
     * not sent any more, unless it was already.
     */
    public void file(ChangesClient client, ChangesFile asked) {
        Client reader;
        Deadline reading = Deadline.in(Count.LINES_TIME);
        synchronized (this) {
            reader = clients.get(client);
            if (reader == null || !mayAsk(client)) {
                return;
            }
            endReading(reader);
            reader.reading = reading;
        }
        Thread.ofVirtual().name("crawdad-changed-file").start(() -> {
            synchronized (reader.turn) {
                ProtocolMessage answer = lines(asked, reading);
                synchronized (this) {
                    if (reader.reading != reading || client.gone()) {
                        return;
                    }
                    reader.reading = null;
                    client.send(answer);
                    if (asked.cursor() == null && answer instanceof ProtocolMessage.ChangesFilePage) {
                        logRead(client.device());
                    }
                }
            }
        });
    }

    private ProtocolMessage lines(ChangesFile asked, Deadline reading) {
        OptionalInt file = ChangesMessages.number(asked.fileId());
        try {
            List<List<FileLine>> pages = revisions.lines(asked.revision(), file.orElse(-1), reading);
            return ChangesMessages.lines(asked.revision(), asked.fileId(), pages, asked.cursor())
                    .orElseGet(Changes::unknownCursor);
        } catch (UnknownRevisionException e) {
            return unknownRevision();
        } catch (IOException | RuntimeException e) {
            // Its contents may have been deleted meanwhile, with the revision.
            return isKept(asked.revision())
                    ? error(ErrorCode.CHANGE_UNAVAILABLE, "The changes of this file cannot be given")
                    : unknownRevision();
        }
    }

    private boolean isKept(String revision) {
        try {
            revisions.find(revision);
            return true;
        } catch (UnknownRevisionException e) {
            return false;
        }
    }

    private boolean mayAsk(ChangesClient client) {
        if (client.gone()) {
            return false;
        }
        if (!isTrusted) {
            client.send(error(ErrorCode.FOLDER_UNTRUSTED, "The owner has not trusted the working folder"));
        }
        return isTrusted;
    }

    private static ProtocolMessage unknownRevision() {
        return error(ErrorCode.UNKNOWN_REVISION, "There is no such revision or file any more");
    }

    private static ProtocolMessage unknownCursor() {
        return error(ErrorCode.UNKNOWN_CURSOR, "Unknown cursor");
    }

    private static ProtocolMessage error(ErrorCode code, String message) {
        return new ProtocolMessage.Error(null, code, message);
    }

    /** Sets the time of the next count and of the end of the hour of the oldest recent change. */
    private void plan() {
        cancel(next);
        cancel(hourOver);
        if (isClosed || isHome || !isTrusted || clients.isEmpty()) {
            return;
        }
        List<Recent> recent = revisions.current().result().recent();
        if (!recent.isEmpty()) {
            Duration left = Duration.between(clock.instant(), recent.getLast().changedAt().plus(RecentChanges.TOLD));
            hourOver = worker.schedule(this::tellTheHourIsOver, left.toMillis() + 1, TimeUnit.MILLISECONDS);
        }
        boolean isWatched = clients.values().stream().anyMatch(client -> client.isWatching);
        if (counting != null || !isDue && !isWatched) {
            return;
        }
        long pause = pause(took, failures, isDue ? 0 : poll.toNanos());
        next = worker.schedule(this::count, lastEnd + pause - System.nanoTime(), TimeUnit.NANOSECONDS);
    }

    /**
     * How long after a count that took so long the next one may start ({@code CHG-9}). {@code poll} is the shortest
     * pause when nothing has happened, and 0 when something has.
     */
    static long pause(long took, int failures, long poll) {
        return failures >= MANY_FAILURES || poll > 0 ? Math.max(took * PAUSE, poll) : took;
    }

    private static void cancel(Future<?> planned) {
        if (planned != null) {
            planned.cancel(false);
        }
    }

    /** One count, on the thread of the worker. */
    private void count() {
        Deadline deadline = count.deadline();
        synchronized (this) {
            if (isClosed || !isTrusted || clients.isEmpty()) {
                return;
            }
            isDue = false;
            counting = deadline;
        }
        long start = System.nanoTime();
        CountResult result;
        try {
            result = count.count(workingFolder, deadline);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "The count of the changes failed: " + e.getClass().getSimpleName());
            result = CountResult.failed(ChangesState.UNREADABLE);
        }
        synchronized (this) {
            if (counting != deadline) {
                // The trust was taken back, or the service stops: nothing of it is kept.
                return;
            }
            counting = null;
            lastEnd = System.nanoTime();
            took = lastEnd - start;
            failures = result.state() == ChangesState.READY ? 0 : failures + 1;
            log(result);
            if (revisions.add(result)) {
                tell();
            }
            plan();
        }
        try {
            revisions.tidy();
        } catch (IOException e) {
            logNotDeleted(e);
        }
    }

    private synchronized void tellTheHourIsOver() {
        forgetOld();
        plan();
    }

    /** Leaves out the recent changes whose hour is over ({@code CHG-8}), and tells everyone if there are any. */
    private void forgetOld() {
        CountResult result = revisions.current().result();
        Instant now = clock.instant();
        if (revisions.add(result.with(RecentChanges.within(result.recent(), now)))) {
            tell();
        }
    }

    private void tell() {
        Revision current = revisions.current();
        clients.keySet().forEach(client -> client.send(ChangesMessages.changed(current)));
    }

    private void endAll() {
        if (counting != null) {
            counting.endNow();
            counting = null;
        }
        clients.values().forEach(Changes::endReading);
    }

    private static void endReading(Client reader) {
        if (reader.reading != null) {
            reader.reading.endNow();
            reader.reading = null;
        }
    }

    /** Deletes what the counts keep on the disk; runs on the thread of the worker, after the count under way. */
    private void clear() {
        try {
            count.clear();
        } catch (IOException e) {
            logNotDeleted(e);
        }
    }

    /** Without the message of the failure: it names a path. */
    private static void logNotDeleted(IOException e) {
        LOG.log(Level.WARNING, "What the counts of the changes keep cannot be deleted: "
                + e.getClass().getSimpleName());
    }

    /** Numbers only ({@code LOG-11}), when the state is another one than before. */
    private void log(CountResult result) {
        if (result.state() == logged) {
            return;
        }
        logged = result.state();
        String milliseconds = String.valueOf(Duration.ofNanos(took).toMillis());
        switch (logged) {
            case READY -> LOG.log(Level.INFO, "The changes in the working folder can be counted: {0} files, {1} ms",
                    String.valueOf(result.fileCount()), milliseconds);
            case NO_GIT, FOREIGN_REPOSITORY, UNREADABLE, TOO_SLOW -> LOG.log(Level.WARNING,
                    "The changes in the working folder cannot be counted: {0}, {1} ms",
                    logged.name().toLowerCase(Locale.ROOT), milliseconds);
            case HOME_FOLDER, UNTRUSTED, NO_REPOSITORY, COUNTING -> { }
        }
    }

    /** The first file is told at once, those of the next minute with it over ({@code CHG-14}). */
    private void logRead(Device device) {
        if (reads.computeIfPresent(device.id(), (id, files) -> files + 1) == null) {
            logReads(device, 1);
        }
    }

    private void logReads(Device device, int files) {
        LOG.log(Level.INFO, "Device {0} reads changed files: {1}", LogText.safe(device.name()), String.valueOf(files));
        reads.put(device.id(), 0);
        if (!isClosed) {
            worker.schedule(() -> logMinute(device), LOG_PAUSE.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** A minute after the log told of {@code device}: tells how many files it has read since, if any. */
    synchronized void logMinute(Device device) {
        int files = reads.remove(device.id());
        if (files > 0) {
            logReads(device, files);
        }
    }

    /** Stops counting and deletes what is kept on the disk ({@code CHG-15}). */
    @Override
    public void close() {
        Future<?> cleared;
        synchronized (this) {
            if (isClosed) {
                return;
            }
            endAll();
            isClosed = true;
            plan();
            cleared = worker.submit(this::clear);
        }
        try {
            cleared.get(STOP_TIME.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            LOG.log(Level.WARNING, "What the counts of the changes keep was not deleted in time");
        } finally {
            worker.shutdownNow();
        }
    }
}
