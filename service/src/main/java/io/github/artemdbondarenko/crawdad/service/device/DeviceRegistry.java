package io.github.artemdbondarenko.crawdad.service.device;

import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry.Connection;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * The paired devices, kept in {@code devices.json} in the data directory. The file holds only the
 * SHA-256 of each key; the key itself leaves the registry once, in {@link NewDevice}. Names are unique
 * among active devices. Every change is written atomically before it becomes visible; all methods
 * hold the registry's monitor, so a caller can extend that lock to its own state.
 */
public final class DeviceRegistry {

    public static final String FILE_NAME = "devices.json";

    /** The WebSocket close status a revoked device's connections end with; the client does not reconnect. */
    public static final int UNPAIRED_STATUS = 4001;

    public static final String UNPAIRED_REASON = "unpaired";

    private static final Logger LOG = System.getLogger(DeviceRegistry.class.getName());

    private static final int VERSION = 1;
    private static final int KEY_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    /** A device just added and its key, to be handed to the device and then forgotten. */
    public record NewDevice(Device device, String key) {

        /** Keeps the key out of logs and error messages. */
        @Override
        public String toString() {
            return "NewDevice[device=" + device + ", key=<hidden>]";
        }
    }

    /** What {@link #revoke} did. */
    public sealed interface RevokeResult {

        record Revoked(Device device) implements RevokeResult {}

        /** No active device has the name; {@code active} lists the names that do exist. */
        record NotFound(List<String> active) implements RevokeResult {}

        record AlreadyRevoked(Instant revokedAt) implements RevokeResult {}
    }

    private record FileContent(Integer version, List<Device> devices) {}

    private final Path file;
    private final Clock clock;
    private List<Device> devices;
    private Consumer<Instant> whenRevoked = at -> {};
    /** When the registry was opened holding no device, active or revoked; null when it held one. */
    private final Instant openedEmptyAt;

    private DeviceRegistry(Path file, Clock clock, List<Device> devices) {
        this.file = file;
        this.clock = clock;
        this.devices = devices;
        this.openedEmptyAt = devices.isEmpty() ? clock.instant() : null;
    }

    /**
     * A registry file the service cannot use: unreadable, not a registry, or of a format version it does not
     * know. The file is left as it is, and the start is refused rather than run with no devices ({@code START-7}).
     */
    public static final class UnusableRegistryException extends IOException {

        private static final long serialVersionUID = 1L;

        UnusableRegistryException(Path file, String problem, Throwable cause) {
            super("The device registry " + LogText.escape(file.toString()) + " " + problem
                    + "; the file is left as it is", cause);
        }
    }

    /**
     * Reads the registry from the data directory, creating the directory 0700 if needed. A missing file is a
     * registry with no devices, told in the log, since a file deleted or moved by mistake unpairs every device
     * ({@code START-7}).
     */
    public static DeviceRegistry open(DataDirectory directory, Clock clock) throws IOException {
        Objects.requireNonNull(clock, "clock");
        Path file = DataDirectory.createPrivateDirectory(directory.data()).resolve(FILE_NAME);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            LOG.log(Level.WARNING, "No device registry at " + LogText.safe(file.toString())
                    + "; no device is paired");
            return new DeviceRegistry(file, clock, List.of());
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UnusableRegistryException(file, "cannot be read: "
                    + (e instanceof AccessDeniedException ? "permission denied" : LogText.safe(String.valueOf(e))), e);
        }
        FileContent content;
        try {
            content = JSON.readValue(bytes, FileContent.class);
        } catch (JacksonException e) {
            throw new UnusableRegistryException(file, "is not a device registry", e);
        }
        if (content.version() == null || content.devices() == null) {
            throw new UnusableRegistryException(file, "is not a device registry", null);
        }
        if (content.version() > VERSION) {
            throw new UnusableRegistryException(file, "was written by a newer version of Crawdad (format version "
                    + content.version() + "); start that version", null);
        }
        if (content.version() != VERSION) {
            throw new UnusableRegistryException(file, "has a format version this service does not know: "
                    + content.version(), null);
        }
        return new DeviceRegistry(file, clock, List.copyOf(content.devices()));
    }

    /**
     * Adds a device paired through {@code listener} under {@code name}, or under {@code name-2},
     * {@code name-3}… when an active device already has it.
     */
    public synchronized NewDevice add(String name, Listener listener) throws IOException {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A device needs a name");
        }
        Objects.requireNonNull(listener, "listener");
        byte[] secret = new byte[KEY_BYTES];
        RANDOM.nextBytes(secret);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Device device = new Device(UUID.randomUUID().toString(), freeName(name), HEX.formatHex(sha256(key)),
                listener, clock.instant(), null, null, null, null);
        List<Device> changed = new ArrayList<>(devices);
        changed.add(device);
        save(changed);
        return new NewDevice(device, key);
    }

    private String freeName(String name) {
        String candidate = name;
        for (int suffix = 2; activeByName(candidate).isPresent(); suffix++) {
            candidate = name + "-" + suffix;
        }
        return candidate;
    }

    /** The active device whose key this is, if it was paired through the same listener. */
    public synchronized Optional<Device> authenticate(String key, Listener listener) {
        if (key == null || key.isEmpty()) {
            return Optional.empty();
        }
        byte[] presented = sha256(key);
        Device found = null;
        // Every stored hash is compared in constant time, so timing does not tell which one is close.
        for (Device device : devices) {
            if (device.keySha256() != null && MessageDigest.isEqual(presented, HEX.parseHex(device.keySha256()))) {
                found = device;
            }
        }
        return Optional.ofNullable(found).filter(device -> device.active() && device.listener() == listener);
    }

    /** Stores the time, address and {@code User-Agent} of a successful handshake; nothing else changes. */
    public synchronized Device recordLogin(String id, String address, String userAgent) throws IOException {
        List<Device> changed = new ArrayList<>(devices);
        for (int i = 0; i < changed.size(); i++) {
            if (changed.get(i).id().equals(id)) {
                Device seen = changed.get(i).withLogin(clock.instant(), address, userAgent);
                changed.set(i, seen);
                save(changed);
                return seen;
            }
        }
        throw new IllegalArgumentException("No device with id " + id);
    }

    /**
     * Revokes the active device with the name: its key hash is erased and the date recorded, then every
     * connection of it in {@code connections} is closed with {@link #UNPAIRED_STATUS}. A handshake admits
     * and registers its connection under this monitor too, so none slips past. A failed write closes nothing.
     */
    public synchronized RevokeResult revoke(String name, ConnectionRegistry connections) throws IOException {
        Objects.requireNonNull(connections, "connections");
        Optional<Device> active = activeByName(name);
        if (active.isPresent()) {
            Device revoked = active.get().withRevocation(clock.instant());
            List<Device> changed = new ArrayList<>(devices);
            changed.set(changed.indexOf(active.get()), revoked);
            save(changed);
            List<Connection> open = connections.connectionsOf(revoked.id());
            open.forEach(connection -> connection.close(UNPAIRED_STATUS, UNPAIRED_REASON));
            LOG.log(Level.INFO, "Device revoked: {0}, closed {1} connections", LogText.safe(revoked.name()),
                    String.valueOf(open.size()));
            whenRevoked.accept(revoked.revokedAt());
            return new RevokeResult.Revoked(revoked);
        }
        Optional<Instant> lastRevoked = devices.stream()
                .filter(device -> device.name().equals(name))
                .map(Device::revokedAt)
                .max(Instant::compareTo);
        if (lastRevoked.isPresent()) {
            return new RevokeResult.AlreadyRevoked(lastRevoked.get());
        }
        return new RevokeResult.NotFound(devices(false).stream().map(Device::name).toList());
    }

    /**
     * What else a revocation takes back; called with its time under this monitor, once the revocation is saved and
     * the connections are told to close. It must not throw.
     */
    public synchronized void whenRevoked(Consumer<Instant> action) {
        whenRevoked = Objects.requireNonNull(action, "action");
    }

    /** When a device was last revoked, if ever. */
    public synchronized Optional<Instant> lastRevocation() {
        return devices.stream().map(Device::revokedAt).filter(Objects::nonNull).max(Instant::compareTo);
    }

    /**
     * What came before this moment the start takes back — free modes and trust ({@code SES-35}, {@code TRUST-10}):
     * the latest revocation, or the opening of a registry with no device, which the owner may have emptied by hand
     * ({@code FILE-6}), whichever is later.
     */
    public synchronized Optional<Instant> takeBackBefore() {
        return Stream.concat(lastRevocation().stream(), Stream.ofNullable(openedEmptyAt)).max(Instant::compareTo);
    }

    /** Whether the list holds a device, active or revoked: then a new device needs a confirmation. */
    public synchronized boolean everHeld() {
        return !devices.isEmpty();
    }

    /** Whether a device that is not revoked is left to confirm a new one. */
    public synchronized boolean hasActive() {
        return devices.stream().anyMatch(Device::active);
    }

    public synchronized boolean isActive(String id) {
        return devices.stream().anyMatch(device -> device.id().equals(id) && device.active());
    }

    /** Devices in the order they were paired; revoked ones only when {@code all} is set. */
    public synchronized List<Device> devices(boolean all) {
        return devices.stream().filter(device -> all || device.active()).toList();
    }

    private Optional<Device> activeByName(String name) {
        return devices.stream().filter(device -> device.active() && device.name().equals(name)).findFirst();
    }

    private void save(List<Device> changed) throws IOException {
        byte[] content = JSON.writeValueAsBytes(new FileContent(VERSION, changed));
        DataDirectory.writeAtomically(file, content);
        devices = List.copyOf(changed);
    }

    private static byte[] sha256(String key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
