package io.github.artemdbondarenko.crawdad.adapter;

/**
 * Thrown by {@link AgentAdapter#resumeSession(String)} when the session of the external id cannot be found, or the
 * adapter cannot resume sessions at all ({@code ADAPTER-27}). Nothing was resumed or started in its place. The
 * message must not hold the external id ({@code ADAPTER-29}).
 */
public class SessionGoneException extends Exception {

    private static final long serialVersionUID = 1L;

    public SessionGoneException(String message) {
        super(message);
    }

    public SessionGoneException(String message, Throwable cause) {
        super(message, cause);
    }
}
