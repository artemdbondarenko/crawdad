package io.github.artemdbondarenko.crawdad.adapter;

/**
 * Thrown by {@link AgentAdapter#forkSession} when there is no fork, for whatever reason ({@code ADAPTER-59}). Nothing was
 * started in its place. The message must not hold an external id ({@code ADAPTER-29}).
 */
public class SessionForkException extends Exception {

    private static final long serialVersionUID = 1L;

    public SessionForkException(String message) {
        super(message);
    }

    public SessionForkException(String message, Throwable cause) {
        super(message, cause);
    }
}
