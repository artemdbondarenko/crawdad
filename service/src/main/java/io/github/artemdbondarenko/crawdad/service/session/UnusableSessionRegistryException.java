package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.io.IOException;
import java.nio.file.Path;

/**
 * A registry of chats the service cannot use: unreadable, not a registry of chats, or of a format version it does
 * not know. The file is left as it is, and the start is refused rather than run with no chats ({@code START-9}).
 */
public final class UnusableSessionRegistryException extends IOException {

    private static final long serialVersionUID = 1L;

    UnusableSessionRegistryException(Path file, String problem, Throwable cause) {
        super("The registry of chats " + LogText.escape(file.toString()) + " " + problem
                + "; the file is left as it is", cause);
    }
}
