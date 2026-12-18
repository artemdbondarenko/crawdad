package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.service.storage.JsonText;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What changed in a configuration since the owner trusted it ({@code TRUST-7}): the items that are new, changed or
 * removed, in the order the owner sees, and the number of the others.
 */
record ConfigurationDiff(List<Change> changes, int unchanged) {

    static final String CUT = "[The rest of the changes was cut.]";

    /** The largest diff of an item, by the bytes it takes in a message. */
    static final int LONGEST_DIFF = 32 * 1024;

    /** The largest table for comparing lines; past it, all lines that differ count as replaced. */
    private static final long MOST_CELLS = 1_000_000;

    enum What { NEW, CHANGED, REMOVED }

    /** {@code lines} are the changed lines of instructions, each with {@code +} or {@code -} in front, or null. */
    record Change(ConfigurationItem item, What what, String lines) {}

    /** What names an item; an adapter may list several with the same. */
    private record Key(ConfigurationItem.Kind kind, String path, String name) {
        private static Key of(ConfigurationItem item) {
            return new Key(item.kind(), item.path(), item.name());
        }
    }

    static ConfigurationDiff between(Configuration trusted, Configuration current) {
        Map<Key, List<ConfigurationItem>> before = new HashMap<>();
        trusted.items().forEach(item -> before.computeIfAbsent(Key.of(item), key -> new ArrayList<>()).add(item));
        // First the items that are the same, so that a changed one is not compared with the wrong one.
        List<ConfigurationItem> others = new ArrayList<>();
        for (ConfigurationItem item : current.items()) {
            if (!removeSame(before.getOrDefault(Key.of(item), new ArrayList<>()), item)) {
                others.add(item);
            }
        }
        List<Change> changes = new ArrayList<>();
        for (ConfigurationItem item : others) {
            List<ConfigurationItem> left = before.getOrDefault(Key.of(item), List.of());
            changes.add(left.isEmpty() ? new Change(item, What.NEW, lines(null, item.text()))
                    : new Change(item, What.CHANGED, lines(left.removeFirst().text(), item.text())));
        }
        before.values().forEach(left -> left.forEach(item -> changes.add(new Change(item, What.REMOVED, null))));
        changes.sort(Comparator.comparing(Change::item, Configuration.ORDER));
        return new ConfigurationDiff(Collections.unmodifiableList(changes), current.items().size() - others.size());
    }

    boolean isEmpty() {
        return changes.isEmpty();
    }

    private static boolean removeSame(List<ConfigurationItem> items, ConfigurationItem item) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).fingerprint().equals(item.fingerprint())) {
                items.remove(i);
                return true;
            }
        }
        return false;
    }

    /** The lines that differ; null when there is no text to show. */
    private static String lines(String before, String after) {
        if (after == null) {
            return null;
        }
        List<String> old = split(before == null ? "" : before);
        List<String> now = split(after);
        int start = 0;
        while (start < old.size() && start < now.size() && old.get(start).equals(now.get(start))) {
            start++;
        }
        int end = 0;
        while (end < old.size() - start && end < now.size() - start
                && old.get(old.size() - 1 - end).equals(now.get(now.size() - 1 - end))) {
            end++;
        }
        List<String> changed = compare(old.subList(start, old.size() - end), now.subList(start, now.size() - end));
        return cut(String.join("\n", changed));
    }

    /** By the longest common subsequence of the lines: the fewest lines that differ. */
    private static List<String> compare(List<String> old, List<String> now) {
        List<String> changed = new ArrayList<>();
        int i = 0;
        int j = 0;
        if ((long) old.size() * now.size() <= MOST_CELLS) {
            int[][] common = new int[old.size() + 1][now.size() + 1];
            for (int a = old.size() - 1; a >= 0; a--) {
                for (int b = now.size() - 1; b >= 0; b--) {
                    common[a][b] = old.get(a).equals(now.get(b)) ? common[a + 1][b + 1] + 1
                            : Math.max(common[a + 1][b], common[a][b + 1]);
                }
            }
            while (i < old.size() && j < now.size()) {
                if (old.get(i).equals(now.get(j))) {
                    i++;
                    j++;
                } else if (common[i + 1][j] >= common[i][j + 1]) {
                    changed.add("-" + old.get(i++));
                } else {
                    changed.add("+" + now.get(j++));
                }
            }
        }
        old.subList(i, old.size()).forEach(line -> changed.add("-" + line));
        now.subList(j, now.size()).forEach(line -> changed.add("+" + line));
        return changed;
    }

    private static List<String> split(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> lines = List.of(text.split("\n", -1));
        return text.endsWith("\n") ? lines.subList(0, lines.size() - 1) : lines;
    }

    private static String cut(String lines) {
        List<String> parts = JsonText.parts(lines, LONGEST_DIFF);
        if (parts.size() == 1) {
            return lines;
        }
        String kept = parts.getFirst();
        return kept + (kept.endsWith("\n") ? "" : "\n") + CUT;
    }
}
