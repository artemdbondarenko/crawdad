package io.github.artemdbondarenko.crawdad.service.changes;

/**
 * What came of a count, and why the working folder could not be compared with its last commit ({@code CHG-1});
 * {@link #COUNTING} before the first one is over, {@link #UNTRUSTED} when there may be none.
 */
enum ChangesState {
    HOME_FOLDER, UNTRUSTED, NO_GIT, NO_REPOSITORY, FOREIGN_REPOSITORY, UNREADABLE, TOO_SLOW, COUNTING, READY
}
