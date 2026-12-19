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
        Device device = new Device(deviceId, "laptop", "hash", Listener.LOOPBACK, Instant.EPOCH, null, null, null,
                null);
        return new Endpoint(adapter, safeModes(adapter), (from, modeId) -> Optional.empty(), connections, device,
                scheduler, heartbeat);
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
