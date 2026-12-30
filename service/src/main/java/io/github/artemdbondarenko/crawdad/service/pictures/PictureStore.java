package io.github.artemdbondarenko.crawdad.service.pictures;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The pictures of the chats as files of the data directory ({@code PIC-16}): {@code pictures/new/} holds those of the
 * owner without a message, {@code pictures/<session_id>/} those of a chat, as they were sent, and its folder
 * {@code agent/} those of the answers, so that they are counted apart. It keeps the limits of {@code PIC-18}
 * and never replaces a picture ({@code PIC-12}). Which device sent a picture without a message is known only in
 * memory, since such pictures do not outlive the service ({@code PIC-14}). Thread-safe.
 */
public final class PictureStore {

    /** The most bytes of a picture that is sent. */
    static final int MAX_BYTES = 7_000_000;
    /** The longest side of a picture that is sent, in pixels. */
    static final int MAX_SIDE = 3840;
    /** Pictures without a message one device may have, with those it is sending. */
    static final int MAX_NEW = 10;
    /** How long a picture waits for a message that names it. */
    static final Duration TERM = Duration.ofMinutes(10);

    private static final Logger LOG = System.getLogger(PictureStore.class.getName());
    private static final long MAX_ALL_BYTES = 2L * 1024 * 1024 * 1024;
    private static final String DIRECTORY = "pictures";
    private static final String NEW = "new";
    private static final String AGENT = "agent";
    private static final Pattern ID = Pattern.compile("[0-9a-f]{32}");

    /** Why a picture is not taken. */
    public enum Refusal { EXISTS, TOO_MANY_NEW, NO_SPACE, DISK_FULL }

    /** The store does not take a picture. */
    public static final class RefusedException extends Exception {

        private static final long serialVersionUID = 1L;

        private final Refusal refusal;

        RefusedException(Refusal refusal) {
            super(refusal.name());
            this.refusal = refusal;
        }

        public Refusal refusal() {
            return refusal;
        }
    }

    /** Runs a task after a delay. */
    @FunctionalInterface
    interface Timer {
        void schedule(Runnable task, Duration delay);
    }

    /** How a new file gets on the disk, and how much still fits there. */
    interface Disk {

        void write(Path file, byte[] content) throws IOException;

        long free(Path directory) throws IOException;

        Disk REAL = new Disk() {
            @Override
            public void write(Path file, byte[] content) throws IOException {
                DataDirectory.writeAtomically(file, content);
            }

            @Override
            public long free(Path directory) throws IOException {
                return Files.getFileStore(directory).getUsableSpace();
            }
        };
    }

    /** The place of a picture without a message, taken before its content comes; guarded by the store. */
    static final class Place {

        private final String device;
        private final String id;
        private final long bytes;
        /** Null until the picture is kept. */
        private PictureHeader header;
        /** The device was revoked while it was sending. */
        private boolean dropped;
        /** A message that names the picture waits for its turn. */
        private boolean held;
        /** The term is over; the picture stays only while it is held. */
        private boolean expired;

        private Place(String device, String id, long bytes) {
            this.device = device;
            this.id = id;
            this.bytes = bytes;
        }
    }

    /** The pictures of a message that waits for its turn: their term does not delete them ({@code PIC-14}). */
    public static final class Held {

        private final List<Place> places;

        private Held(List<Place> places) {
            this.places = List.copyOf(places);
        }

        public int size() {
            return places.size();
        }
    }

    /** A picture of a chat. */
    public record Attached(String id, PictureHeader header) {}

    /** The file of a picture, open for reading; whoever takes it closes {@code content}. */
    record Opened(String type, long bytes, FileChannel content) {}

    private final Path directory;
    private final Path fresh;
    private final long allLimit;
    private final Timer timer;
    private final Disk disk;
    /** Pictures without a message, and those being sent, by id. */
    private final Map<String, Place> places = new HashMap<>();
    /** The bytes of all pictures, with the space set aside for those being sent. */
    private long total;
    /** The bytes among them that are of the agent. */
    private long agentTotal;

    private PictureStore(Path directory, long allLimit, Timer timer, Disk disk) {
        this.directory = directory;
        this.fresh = directory.resolve(NEW);
        this.allLimit = allLimit;
        this.timer = timer;
        this.disk = disk;
    }

    /**
     * The pictures of the data directory. Those without a message and those of chats that are not among {@code chats}
     * are deleted ({@code PIC-14}, {@code PIC-16}).
     */
    public static PictureStore in(DataDirectory data, Set<String> chats) throws IOException {
        return open(data.data().resolve(DIRECTORY), chats, MAX_ALL_BYTES, (task, delay) ->
                CompletableFuture.delayedExecutor(delay.toMillis(), TimeUnit.MILLISECONDS).execute(task), Disk.REAL);
    }

    static PictureStore open(Path directory, Set<String> chats, long allLimit, Timer timer, Disk disk)
            throws IOException {
        PictureStore store = new PictureStore(directory, allLimit, timer, disk);
        DataDirectory.createPrivateDirectory(directory);
        store.sweep(chats);
        DataDirectory.createPrivateDirectory(store.fresh);
        return store;
    }

    static boolean isId(String id) {
        return ID.matcher(id).matches();
    }

    private void sweep(Set<String> chats) throws IOException {
        for (Path entry : list(directory)) {
            String name = entry.getFileName().toString();
            // Anything else there is not the service's own.
            if (!name.equals(NEW) && !isChatId(name)) {
                continue;
            }
            for (Path file : list(entry)) {
                total += size(file);
            }
            for (Path file : list(entry.resolve(AGENT))) {
                total += size(file);
                agentTotal += size(file);
            }
            if (!chats.contains(name)) {
                try {
                    deleteFolder(entry);
                } catch (IOException e) {
                    LOG.log(Level.WARNING, "Pictures left from an earlier run cannot be deleted: {0}: {1}",
                            name.equals(NEW) ? "without a message" : "chat " + name, kind(e));
                }
            }
        }
    }

    /**
     * Takes a place for a picture of {@code bytes} bytes that {@code device} is going to send under {@code id}. It must
     * be given back with {@link #release}, whatever comes of it.
     */
    synchronized Place reserve(String device, String id, long bytes) throws RefusedException {
        if (!isId(id)) {
            throw new IllegalArgumentException("Not an id of a picture");
        }
        if (places.containsKey(id)) {
            throw new RefusedException(Refusal.EXISTS);
        }
        if (places.values().stream().filter(place -> place.device.equals(device)).count() >= MAX_NEW) {
            throw new RefusedException(Refusal.TOO_MANY_NEW);
        }
        if (total + bytes > allLimit) {
            throw new RefusedException(Refusal.NO_SPACE);
        }
        Place place = new Place(device, id, bytes);
        places.put(id, place);
        total += bytes;
        return place;
    }

    /** Gives back the place of a picture that was not kept; does nothing for one that was. */
    synchronized void release(Place place) {
        if (place.header == null && places.remove(place.id, place)) {
            total -= place.bytes;
        }
    }

    /**
     * Keeps the picture whole or not at all, until its term is over. Returns false, and keeps nothing, when its device
     * was revoked meanwhile.
     */
    boolean keep(Place place, PictureHeader header, byte[] content) throws IOException, RefusedException {
        Objects.requireNonNull(header, "header");
        if (content.length != place.bytes) {
            throw new IllegalArgumentException("Not as many bytes as the place is for");
        }
        Path file = write(place.id, content);
        synchronized (this) {
            if (place.dropped) {
                Files.deleteIfExists(file);
                return false;
            }
            place.header = header;
        }
        timer.schedule(() -> expire(place), TERM);
        return true;
    }

    /** Writes a file that is in no chat yet; after a failure there is none. */
    private Path write(String id, byte[] content) throws IOException, RefusedException {
        Path file = fresh.resolve(id);
        try {
            disk.write(file, content);
        } catch (IOException e) {
            Files.deleteIfExists(file);
            if (disk.free(fresh) < content.length) {
                throw new RefusedException(Refusal.DISK_FULL);
            }
            throw e;
        }
        return file;
    }

    /**
     * Puts a picture of the agent into the chat under a new id, whole or not at all. The agent has half of the space of
     * all pictures. {@code wanted} is asked right before the picture gets into the chat; when it says no, nothing is
     * kept or returned. It has to say no from before {@link #deleteChat} is called for the chat ({@code PIC-25}), and
     * must not wait for a lock that is held during that call: it is asked under the lock of the store.
     */
    public Optional<Attached> keepOfAgent(String sessionId, PictureHeader header, byte[] content,
            BooleanSupplier wanted) throws IOException, RefusedException {
        Objects.requireNonNull(header, "header");
        Path chat = folderOf(sessionId);
        synchronized (this) {
            if (total + content.length > allLimit || agentTotal + content.length > allLimit / 2) {
                throw new RefusedException(Refusal.NO_SPACE);
            }
            total += content.length;
            agentTotal += content.length;
        }
        String id = UUID.randomUUID().toString().replace("-", "");
        boolean kept = false;
        try {
            Path file = write(id, content);
            synchronized (this) {
                try {
                    if (wanted.getAsBoolean()) {
                        moveToAgent(file, chat);
                        kept = true;
                    }
                } finally {
                    if (!kept) {
                        Files.deleteIfExists(file);
                    }
                }
            }
        } finally {
            if (!kept) {
                giveBack(content.length, fresh.resolve(id), chat.resolve(AGENT).resolve(id));
            }
        }
        return kept ? Optional.of(new Attached(id, header)) : Optional.empty();
    }

    /** The space of a picture that was not kept is free only when no file of it is left. */
    private synchronized void giveBack(int bytes, Path... files) {
        for (Path file : files) {
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
        }
        total -= bytes;
        agentTotal -= bytes;
    }

    private void moveToAgent(Path file, Path chat) throws IOException {
        Path folder = chat.resolve(AGENT);
        createFolder(chat);
        createFolder(folder);
        Path target = folder.resolve(file.getFileName());
        Files.move(file, target);
        try {
            DataDirectory.sync(folder);
            DataDirectory.sync(chat);
            DataDirectory.sync(directory);
        } catch (IOException e) {
            Files.deleteIfExists(target);
            throw e;
        }
    }

    /** The folder may be there already, but not as a link. */
    private static void createFolder(Path folder) throws IOException {
        if (Files.isSymbolicLink(folder)) {
            throw new FileAlreadyExistsException("A folder of pictures is a link");
        }
        DataDirectory.createPrivateDirectory(folder);
    }

    private synchronized void expire(Place place) {
        place.expired = true;
        if (places.get(place.id) == place && !place.held) {
            drop(place);
        }
    }

    /** Deletes the pictures without a message of devices that are not active any more; never throws ({@code PIC-14}). */
    public synchronized void revoke(Predicate<String> isActive) {
        for (Place place : List.copyOf(places.values())) {
            if (isActive.test(place.device)) {
                continue;
            }
            if (place.header == null) {
                // Whoever is sending it gives the place back.
                place.dropped = true;
            } else {
                drop(place);
            }
        }
    }

    /** Forgets a picture without a message; its space is free only once its file is deleted. */
    private void drop(Place place) {
        places.remove(place.id);
        try {
            Files.deleteIfExists(fresh.resolve(place.id));
            total -= place.bytes;
        } catch (IOException e) {
            LOG.log(Level.WARNING, "A picture without a message cannot be deleted: device {0}: {1}",
                    LogText.safe(place.device), kind(e));
        }
    }

    /**
     * Takes the pictures for a message, in the order of {@code ids}. Returns nothing, and changes nothing, unless each
     * one is without a message, was sent by {@code device} and is named once ({@code PIC-13}). They must be given back
     * with {@link #release(Held)}, whatever comes of the message.
     */
    public synchronized Optional<Held> hold(String device, List<String> ids) {
        List<Place> named = new ArrayList<>();
        for (String id : ids) {
            Place place = places.get(id);
            if (place == null || place.header == null || place.held || !place.device.equals(device)
                    || named.contains(place)) {
                return Optional.empty();
            }
            named.add(place);
        }
        named.forEach(place -> place.held = true);
        return Optional.of(new Held(named));
    }

    /** Lets go of the pictures that did not get into a chat, and deletes those whose term is over meanwhile. */
    public synchronized void release(Held pictures) {
        for (Place place : pictures.places) {
            if (places.get(place.id) == place) {
                place.held = false;
                if (place.expired) {
                    drop(place);
                }
            }
        }
    }

    /**
     * Puts the pictures into the chat. Returns nothing, and changes nothing, when one of them is not there any more,
     * since its device was revoked, or the chat has one with its id. When a file cannot be moved, none of them is in
     * the chat.
     */
    public synchronized Optional<List<Attached>> attach(Held pictures, String sessionId) throws IOException {
        if (pictures.places.isEmpty()) {
            return Optional.of(List.of());
        }
        Path chat = folderOf(sessionId);
        for (Place place : pictures.places) {
            if (places.get(place.id) != place || Files.exists(chat.resolve(place.id), LinkOption.NOFOLLOW_LINKS)
                    || Files.exists(chat.resolve(AGENT).resolve(place.id), LinkOption.NOFOLLOW_LINKS)) {
                return Optional.empty();
            }
        }
        createFolder(chat);
        List<String> moved = new ArrayList<>();
        try {
            for (Place place : pictures.places) {
                Files.move(fresh.resolve(place.id), chat.resolve(place.id));
                places.remove(place.id);
                moved.add(place.id);
            }
            DataDirectory.sync(chat);
            DataDirectory.sync(directory);
        } catch (IOException e) {
            try {
                detach(sessionId, moved);
            } catch (IOException left) {
                e.addSuppressed(left);
            }
            throw e;
        }
        return Optional.of(pictures.places.stream().map(place -> new Attached(place.id, place.header)).toList());
    }

    /** Deletes pictures that {@link #attach} put into the chat and whose message was not written. */
    public synchronized void detach(String sessionId, List<String> ids) throws IOException {
        Path chat = folderOf(sessionId);
        for (String id : ids) {
            deleteFile(chat.resolve(id));
        }
        DataDirectory.sync(chat);
    }

    /** Deletes a picture that {@link #keepOfAgent} put into the chat, if it is there still. */
    public synchronized void detachOfAgent(String sessionId, String id) throws IOException {
        Path file = folderOf(sessionId).resolve(AGENT).resolve(id);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            agentTotal -= deleteFile(file);
            DataDirectory.sync(file.getParent());
        }
    }

    /** Deletes every picture of the chat; what is left after a failure can be deleted again. */
    public synchronized void deleteChat(String sessionId) throws IOException {
        deleteFolder(folderOf(sessionId));
    }

    /** The picture of the owner or of the agent in the chat; none when the chat has no such picture. */
    Optional<Opened> read(String sessionId, String id) throws IOException {
        if (!isChatId(sessionId) || !isId(id)) {
            return Optional.empty();
        }
        Path chat = directory.resolve(sessionId);
        if (!Files.isDirectory(chat, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        Optional<Opened> ofOwner = read(chat.resolve(id));
        Path agent = chat.resolve(AGENT);
        return ofOwner.isPresent() || !Files.isDirectory(agent, LinkOption.NOFOLLOW_LINKS) ? ofOwner
                : read(agent.resolve(id));
    }

    private static Optional<Opened> read(Path file) throws IOException {
        FileChannel content;
        try {
            content = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
        try {
            ByteBuffer start = ByteBuffer.allocate(PictureHeader.TYPE_BYTES);
            while (start.hasRemaining() && content.read(start) >= 0) {
                // Reads on until the start is whole or the file ends.
            }
            String type = PictureHeader.typeOf(start.array())
                    .orElseThrow(() -> new IOException("The file is not a picture"));
            return Optional.of(new Opened(type, content.size(), content.position(0)));
        } catch (IOException e) {
            content.close();
            throw e;
        }
    }

    /** The whole content of a picture of the chat. */
    public byte[] content(String sessionId, String id) throws IOException {
        Opened picture = read(sessionId, id).orElseThrow(() -> new NoSuchFileException("A picture of the chat"));
        try (InputStream content = Channels.newInputStream(picture.content())) {
            return content.readAllBytes();
        }
    }

    private Path folderOf(String sessionId) {
        if (!isChatId(sessionId)) {
            throw new IllegalArgumentException("Not a chat id");
        }
        return directory.resolve(sessionId);
    }

    private static boolean isChatId(String value) {
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Deletes a folder of pictures, or a link in its place but never what the link leads to. */
    private void deleteFolder(Path folder) throws IOException {
        Path agent = folder.resolve(AGENT);
        if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            for (Path file : list(agent)) {
                agentTotal -= deleteFile(file);
            }
            for (Path file : list(folder)) {
                deleteFile(file);
            }
        }
        if (Files.deleteIfExists(folder)) {
            DataDirectory.sync(directory);
        }
    }

    /** Deletes a file, a link or an empty folder; returns how many bytes of the pictures are free now. */
    private long deleteFile(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        long size = size(file);
        Files.delete(file);
        total -= size;
        return size;
    }

    private static long size(Path file) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Files.size(file) : 0;
    }

    /** What is in the folder; nothing when it is not there or is a link. */
    private static List<Path> list(Path folder) throws IOException {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(folder)) {
            return entries.toList();
        }
    }

    /** The kind of a failure for the log: its message holds the path of the file ({@code LOG-10}). */
    public static String kind(Exception failure) {
        return failure.getClass().getSimpleName();
    }
}
