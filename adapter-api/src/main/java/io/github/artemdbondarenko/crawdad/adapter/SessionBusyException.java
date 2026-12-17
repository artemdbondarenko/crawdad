package io.github.artemdbondarenko.crawdad.adapter;

/**
 * Thrown by {@link AgentAdapter#resumeSession(String)} when the session of the external id is held by another
 * writer, such as another program of the owner ({@code ADAPTER-27}). Nothing was resumed or started in its place.
 * The message must not hold the external id ({@code ADAPTER-29}).
 */
public class SessionBusyException extends Exception {

    private static final long serialVersionUID = 1L;

    public SessionBusyException(String message) {
        super(message);
    }

    public SessionBusyException(String message, Throwable cause) {
        super(message, cause);
    }
}
