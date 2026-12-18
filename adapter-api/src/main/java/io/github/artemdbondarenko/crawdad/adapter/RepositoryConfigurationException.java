package io.github.artemdbondarenko.crawdad.adapter;

/**
 * Thrown by {@link AgentAdapter#repositoryConfiguration} when the adapter cannot give the whole list: a file cannot
 * be read, or a limit is passed ({@code ADAPTER-43}). The message is one line for the owner that names the file or
 * the limit.
 */
public class RepositoryConfigurationException extends Exception {

    private static final long serialVersionUID = 1L;

    public RepositoryConfigurationException(String message) {
        super(message);
    }

    public RepositoryConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}
