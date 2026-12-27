package io.github.artemdbondarenko.crawdad.service.session;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Values by their id, in the order they were added, each with a number that stays its own when others are removed: a
 * page of the list of chats can name where the next one begins ({@code SES-19}). Not thread-safe.
 */
final class NumberedMap<V> {

    /** A value and its number. */
    record Numbered<V>(int number, V value) {}

    private final Map<String, Numbered<V>> byId = new HashMap<>();
    private final TreeMap<Integer, Numbered<V>> byNumber = new TreeMap<>();
    private int next;

    /** Adds {@code value} under an id that was not here before, with the next number; the first one is 0. */
    void add(String id, V value) {
        Numbered<V> added = new Numbered<>(next, value);
        if (byId.putIfAbsent(id, added) != null) {
            throw new IllegalArgumentException("The id is here already");
        }
        byNumber.put(next++, added);
    }

    /** The value of {@code id}, or null. */
    V get(String id) {
        Numbered<V> found = byId.get(id);
        return found == null ? null : found.value();
    }

    /** Removes the value of {@code id}, if there is one. No other value ever gets its number. */
    void remove(String id) {
        Numbered<V> removed = byId.remove(id);
        if (removed != null) {
            byNumber.remove(removed.number());
        }
    }

    List<String> ids() {
        return List.copyOf(byId.keySet());
    }

    List<V> values() {
        return byNumber.values().stream().map(Numbered::value).toList();
    }

    /** The values with {@code number} and later ones. */
    List<Numbered<V>> from(int number) {
        return List.copyOf(byNumber.tailMap(number, true).values());
    }

    /** The number the next value will get: greater than that of any value there was. */
    int next() {
        return next;
    }
}
