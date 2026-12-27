package io.github.artemdbondarenko.crawdad.adapter;

/**
 * What became of a change of the agent's record of a session: its name or its place in the archive
 * ({@code ADAPTER-50}).
 */
public enum ChangeOutcome {

    /** The record is as it was asked to be, also when it was so before. */
    DONE,

    /** The adapter does not support this change. */
    UNSUPPORTED,

    /** The adapter supports it, but it did not work this time. */
    FAILED
}
