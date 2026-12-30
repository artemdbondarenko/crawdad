package io.github.artemdbondarenko.crawdad.service.changes;

/** A line of a changed file without its end, or a part of one: {@code more} when the next part goes on with it. */
record FileLine(Change change, String text, boolean more) {

    enum Change { SAME, ADDED, REMOVED }
}
