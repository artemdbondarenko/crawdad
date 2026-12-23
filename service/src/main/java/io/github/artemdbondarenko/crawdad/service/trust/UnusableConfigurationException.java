package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;

/**
 * The service, and not the adapter, found that the configuration cannot be listed or shown. It has a code of its own;
 * a {@link RepositoryConfigurationException} of any other class holds the words of the adapter ({@code LANG-13}).
 */
public final class UnusableConfigurationException extends RepositoryConfigurationException {

    private static final long serialVersionUID = 1L;

    static final String UNLISTED = "The agent adapter failed to list what its agent reads";

    private final ErrorCode code;
    private final String itemKind;

    UnusableConfigurationException(ErrorCode code, String message, Throwable cause) {
        this(code, null, message, cause);
    }

    private UnusableConfigurationException(ErrorCode code, String itemKind, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.itemKind = itemKind;
    }

    /** What cannot be shown cannot be trusted ({@code TRUST-6}). */
    static UnusableConfigurationException itemTooLong(String kind) {
        return new UnusableConfigurationException(ErrorCode.CONFIGURATION_ITEM_TOO_LONG, kind, "An item of the kind "
                + kind + " in the configuration has a path or a name too long to show", null);
    }

    /** The error that tells a client of {@code e}. */
    public static ProtocolMessage.Error errorOf(RepositoryConfigurationException e) {
        if (e instanceof UnusableConfigurationException own) {
            return new ProtocolMessage.Error(null, null, own.code, own.itemKind, own.getMessage());
        }
        String reason = e.getMessage();
        return reason == null || reason.isBlank()
                ? new ProtocolMessage.Error(null, ErrorCode.CONFIGURATION_UNLISTED, UNLISTED)
                : new ProtocolMessage.Error(null, ErrorCode.ADAPTER_MESSAGE, reason);
    }
}
