package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.service.CrawdadServer.Endpoint;
import io.github.artemdbondarenko.crawdad.service.CrawdadServer.Heartbeat;
import io.github.artemdbondarenko.crawdad.service.changes.Changes;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatModeStore;
import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.session.Chats;
import io.github.artemdbondarenko.crawdad.service.session.JsonSessionStore;
import io.github.artemdbondarenko.crawdad.service.session.JsonlTimelineStore;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies;
import io.github.artemdbondarenko.crawdad.service.session.SessionEntry;
import io.github.artemdbondarenko.crawdad.service.session.SessionRegistry;
import io.github.artemdbondarenko.crawdad.service.session.SessionState;
import io.github.artemdbondarenko.crawdad.service.session.SessionStore;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.stream.Stream;
import org.eclipse.jetty.util.thread.Scheduler;

/** Endpoints of a WebSocket for tests that drive one without a server. */
final class Endpoints {

    private Endpoints() {}

    /** The endpoint of a connection of the device {@code deviceId}, with no free mode available. */
    static Endpoint of(AgentAdapter adapter, ConnectionRegistry connections, String deviceId, Scheduler scheduler,
            Heartbeat heartbeat) {
        NewChatMode newChats = safeModes(adapter);
        FolderGate folder = trustedFolder();
        Chats chats = chats(adapter, newChats, folder, InstantSource.system(),
                task -> Thread.ofVirtual().start(task), CHAT);
        return new Endpoint(chats, newChats, (from, modeId) -> Optional.empty(), folder,
                connections, device(deviceId, "laptop"), scheduler, heartbeat, (answering, requestId, confirm) -> false,
                Changes.none());
    }

    /** The id of a chat that is in the registry from the start. */
    static final String CHAT = "00000000-0000-4000-8000-000000000001";

    /** The chats of a service with {@code existing} in its registry, all idle and titled with their ids. */
    static Chats chats(AgentAdapter adapter, NewChatMode newChats, FolderGate folder, InstantSource clock,
            Executor threads, String... existing) {
        try {
            Path temporary = Files.createTempDirectory("crawdad-test-");
            temporary.toFile().deleteOnExit();
            DataDirectory data = new DataDirectory(temporary.resolve("data"), temporary.resolve("run"));
            SessionStore store = JsonSessionStore.in(data);
            Instant then = Instant.parse("2026-12-12T10:00:00Z");
            store.save(Stream.of(existing).map(id -> new SessionEntry(id, newChats.adapter(),
                    newChats.workingDirectory().toString(), null, id, then, then, SessionState.IDLE, null)).toList());
            PictureStore pictures = PictureStore.in(data, Set.of(existing));
            return new Chats(adapter, SessionRegistry.open(store), JsonlTimelineStore.in(data), pictures,
                    new PictureCopies((path, from) -> AgentPictureFile.Problem.MISSING, pictures),
                    newChats, folder, Optional.empty(), clock, threads);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        return newChats(new ModePolicy(Mode.checked(adapter.modes(), adapter.hidesPaths()), folder, folder, folder));
    }

    /** New chats with no mode set yet, and nothing saved. */
    static NewChatMode newChats(ModePolicy modes) {
        return new NewChatMode(modes, NewChatModeStore.inMemory(), "fake", Path.of("/no/work"),
                InstantSource.system());
    }
}
