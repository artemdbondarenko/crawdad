package io.github.artemdbondarenko.crawdad.service.changes;

/** Why the working folder cannot be compared with its last commit ({@code CHG-1}). */
enum ChangesState { HOME_FOLDER, NO_REPOSITORY, FOREIGN_REPOSITORY, UNREADABLE }
