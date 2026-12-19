package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.service.device.Device;

/** A connection of a paired device, as the chats see it. */
public interface ChatClient {

    Device device();

    /** Whether the connection has closed or its device was revoked: nothing it asked for is done any more. */
    boolean gone();

    /** Sends a message without waiting; nothing happens once the connection has closed. It must not call a chat. */
    void send(ProtocolMessage message);
}
