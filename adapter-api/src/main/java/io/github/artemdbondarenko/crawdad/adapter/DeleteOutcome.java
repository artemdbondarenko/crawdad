package io.github.artemdbondarenko.crawdad.adapter;

/**
 * What became of the agent's record of a session that {@link AgentAdapter#deleteSession} was to delete
 * ({@code ADAPTER-49}).
 */
public enum DeleteOutcome {

    /** The agent erased its record. One that only hides it does not support deleting. */
    DELETED,

    /** There was no record any more. */
    GONE,

    /** The adapter does not support deleting; the record stays. */
    UNSUPPORTED,

    /** Another program holds the session, so the record stays; it may work later. */
    BUSY,

    /** The agent refused or failed, and the record stays. */
    FAILED,

    /** The agent did not answer in time: the record may be deleted or not. */
    UNKNOWN
}
