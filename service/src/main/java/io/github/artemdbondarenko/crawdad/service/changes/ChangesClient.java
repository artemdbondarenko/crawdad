package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.service.device.Device;

/** A connection of a paired device, as {@link Changes} see it. */
public interface ChangesClient {

    Device device();

    /** Whether the connection has closed or its device was revoked: it gets nothing any more. */
    boolean gone();

    /** Sends a message without waiting. It must not call {@link Changes}. */
    void send(ProtocolMessage message);
}
