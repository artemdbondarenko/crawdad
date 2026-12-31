package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles.Status;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Which files of rules changed within the last hour, and whether the repository was replaced ({@code CHG-8}). The
 * status of a file says when it changed; a file that is new at its path changed when it was first seen there, since
 * a folder that is moved brings its rules with their old time.
 */
final class RecentChanges {

    static final Duration TOLD = Duration.ofHours(1);

    enum What { GITIGNORE, EXCLUDE, GLOBAL, REPOSITORY }

    /** A file of rules; {@code path} is {@link RawText}, relative to the working folder, or {@code null}. */
    record Rules(What what, String path) {}

    /** What changed, and when. */
    record Recent(What what, String path, Instant changedAt) {}

    /** A file as it was seen last: which it is, the time its status had, and when it changed by what is known. */
    private record Seen(long inode, Instant status, Instant changedAt) {}

    private Map<Rules, Seen> seen;
    private final Map<Rules, Instant> gone = new HashMap<>();
    private Map.Entry<String, Long> repository;
    private boolean isStarted;
    private Instant replacedAt;

    /** A count found the repository with this {@code .git}, by its path and its inode; {@code null} for none. */
    void sawRepository(Map.Entry<String, Long> found, Instant now) {
        if (isStarted && found != null && !found.equals(repository)) {
            replacedAt = now;
        }
        repository = found;
        isStarted = true;
    }

    /** A count read these files of rules, and no others; without a status the file is there, but nothing is known. */
    void sawRules(Map<Rules, Status> found, Instant now) {
        Map<Rules, Seen> next = new HashMap<>();
        found.forEach((rules, status) -> {
            Seen before = seen == null ? null : seen.get(rules);
            if (status != null) {
                next.put(rules, see(status, before, now));
            } else if (before != null) {
                next.put(rules, before);
            }
            gone.remove(rules);
        });
        if (seen != null) {
            seen.keySet().stream().filter(rules -> !found.containsKey(rules)).forEach(rules -> gone.put(rules, now));
        }
        gone.values().removeIf(at -> isOver(at, now));
        seen = next;
    }

    private Seen see(Status status, Seen before, Instant now) {
        boolean isKnown = before != null && before.inode() == status.inode();
        if (isKnown && before.status().equals(status.changed())) {
            return before;
        }
        // A clock that was set back gives times in the future; they would never be over.
        Instant changedAt = status.changed().isAfter(now) || seen != null && !isKnown ? now : status.changed();
        return new Seen(status.inode(), status.changed(), changedAt);
    }

    /** What changed within the hour before {@code now}, the newest first. */
    List<Recent> list(Instant now) {
        Stream<Recent> rules = seen == null ? Stream.of()
                : seen.entrySet().stream().map(entry -> recent(entry.getKey(), entry.getValue().changedAt()));
        Stream<Recent> without = gone.entrySet().stream().map(entry -> recent(entry.getKey(), entry.getValue()));
        Stream<Recent> replaced = replacedAt == null ? Stream.of()
                : Stream.of(new Recent(What.REPOSITORY, null, replacedAt));
        return Stream.of(rules, without, replaced).flatMap(all -> all)
                .filter(recent -> !isOver(recent.changedAt(), now))
                .sorted(Comparator.comparing(Recent::changedAt).reversed().thenComparing(Recent::what)
                        .thenComparing(Recent::path, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    /** Those of {@code recent} that are within the hour before {@code now} still. */
    static List<Recent> within(List<Recent> recent, Instant now) {
        return recent.stream().filter(change -> !isOver(change.changedAt(), now)).toList();
    }

    private static Recent recent(Rules rules, Instant at) {
        return new Recent(rules.what(), rules.path(), at);
    }

    private static boolean isOver(Instant at, Instant now) {
        return !at.plus(TOLD).isAfter(now);
    }
}
