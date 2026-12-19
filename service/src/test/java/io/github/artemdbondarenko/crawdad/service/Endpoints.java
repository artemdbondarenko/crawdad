package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.service.CrawdadServer.Endpoint;
import io.github.artemdbondarenko.crawdad.service.CrawdadServer.Heartbeat;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatModeStore;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import org.eclipse.jetty.util.thread.Scheduler;

/** Endpoints of a WebSocket for tests that drive one without a server. */
final class Endpoints {

    private Endpoints() {}

    /** The endpoint of a connection of the device {@code deviceId}, with no free mode available. */
    static Endpoint of(AgentAdapter adapter, ConnectionRegistry connections, String deviceId, Scheduler scheduler,
            Heartbeat heartbeat) {
        return new Endpoint(adapter, safeModes(adapter), (from, modeId) -> Optional.empty(), trustedFolder(),
                connections, device(deviceId, "laptop"), scheduler, heartbeat);
    }

    static Device device(String id, String name) {
        return new Device(id, name, "hash", Listener.LOOPBACK, Instant.EPOCH, null, null, null, null);
    }

    /** A folder the owner trusts, where nothing changes. */
    static FolderGate trustedFolder() {
        try {
            return new FolderGate(CrawdadServer.trustedFolder(), id -> true, trusted -> {});
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static NewChatMode safeModes(AgentAdapter adapter) {
        Path folder = Path.of("").toAbsolutePath();
        return newChats(new ModePolicy(Mode.checked(adapter.modes()), folder, folder, folder));
    }

    /** New chats with no mode set yet, and nothing saved. */
    static NewChatMode newChats(ModePolicy modes) {
        return new NewChatMode(modes, NewChatModeStore.inMemory(), "fake", Path.of("/no/work"),
                InstantSource.system());
    }
}
