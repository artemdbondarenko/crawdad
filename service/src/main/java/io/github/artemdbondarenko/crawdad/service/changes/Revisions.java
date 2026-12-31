package io.github.artemdbondarenko.crawdad.service.changes;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The results of the last two counts that found something, each under a name that is never given again
 * ({@code CHG-12}). What neither of them needs is deleted ({@code CHG-15}).
 */
final class Revisions {

    private static final int KEPT = 2;

    /** A result; {@code name} is {@code null} when there is nothing in it to list. */
    record Revision(String name, CountResult result) {}

    /** There is no such revision any more, or no such file in it. */
    static final class UnknownRevisionException extends Exception {

        private static final long serialVersionUID = 1L;
    }

    private final Count count;
    /** Differs with every start of the service. */
    private final String start;
    private final Deque<Revision> kept = new ArrayDeque<>();
    private Revision current = new Revision(null, CountResult.failed(ChangesState.COUNTING));
    private long names;

    Revisions(Count count) {
        this.count = count;
        byte[] random = new byte[8];
        new SecureRandom().nextBytes(random);
        this.start = HexFormat.of().formatHex(random);
    }

    synchronized Revision current() {
        return current;
    }

    /** Takes the result of a count; returns whether it differs from the one before. */
    synchronized boolean add(CountResult result) {
        if (result.equals(current.result())) {
            return false;
        }
        boolean isEmpty = result.state() != ChangesState.READY && result.recent().isEmpty();
        current = new Revision(isEmpty ? null : start + "-" + ++names, result);
        if (!isEmpty) {
            kept.addFirst(current);
            if (kept.size() > KEPT) {
                kept.removeLast();
            }
        }
        return true;
    }

    /** Forgets every revision; {@code state} says why there is none. */
    synchronized void forget(ChangesState state) {
        kept.clear();
        current = new Revision(null, CountResult.failed(state));
    }

    /** Deletes the contents that no revision needs. */
    void tidy() throws IOException {
        Set<String> needed = new HashSet<>();
        synchronized (this) {
            kept.stream().flatMap(revision -> revision.result().files().stream())
                    .flatMap(file -> Stream.of(file.oldObject(), file.newObject())).forEach(needed::add);
        }
        count.keep(needed);
    }

    synchronized Revision find(String name) throws UnknownRevisionException {
        return kept.stream().filter(revision -> revision.name().equals(name)).findFirst()
                .orElseThrow(UnknownRevisionException::new);
    }

    /** The lines of a file in pages; {@code file} is its place in the list of the revision. */
    List<List<FileLine>> lines(String revision, int file, Deadline deadline)
            throws UnknownRevisionException, IOException {
        deadline.check();
        List<ChangedFile> files = find(revision).result().files();
        if (file < 0 || file >= files.size()) {
            throw new UnknownRevisionException();
        }
        return LinePages.of(count.lines(files.get(file), deadline));
    }
}
