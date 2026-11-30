package io.github.artemdbondarenko.crawdad.adapter;

/**
 * Thrown by {@link AgentAdapterProvider#create(AdapterContext)} when the adapter cannot start, for a reason the owner
 * fixes, such as an agent that is not installed or not signed in. The service refuses to start with exit code
 * {@code 1} and prints the message as its one line, with no stack trace and no ERROR entry ({@code ADAPTER-13}).
 * The message is one line that says what fixes it.
 */
public class AdapterStartException extends Exception {

    private static final long serialVersionUID = 1L;

    public AdapterStartException(String message) {
        super(message);
    }

    public AdapterStartException(String message, Throwable cause) {
        super(message, cause);
    }
}
