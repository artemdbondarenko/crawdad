package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.storage.JsonText;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * Timelines as {@code timelines/<session_id>.jsonl} in the data directory: one entry per line, only ever appended,
 * {@code 0600} in a {@code 0700} directory ({@code FILE-4}). The store counts the size of each timeline and of all of
 * them and refuses an entry past their limits ({@code SES-25}). A line that cannot be read is left out of every page
 * with a warning ({@code SES-18}); the log never gets an entry's content ({@code SES-26}).
 *
 * <p>The draft of an answer is {@code timelines/<session_id>.draft}, written as the answer comes: a line is an entry,
 * or a JSON string with the next part of the text.
 */
public final class JsonlTimelineStore implements TimelineStore {

    public static final String DIRECTORY = "timelines";

    /** The limit of one timeline ({@code SES-25}). */
    public static final long TIMELINE_LIMIT = 16L * 1024 * 1024;

    /** The limit of all timelines together ({@code SES-25}). */
    public static final long ALL_LIMIT = 1024L * 1024 * 1024;

    private static final Logger LOG = System.getLogger(JsonlTimelineStore.class.getName());

    private static final String SUFFIX = ".jsonl";
    private static final String DRAFT_SUFFIX = ".draft";
    /** How long the text of a draft may wait to be forced to the disk. */
    private static final long FORCE_NANOS = 1_000_000_000L;
    private static final Pattern CURSOR = Pattern.compile("([0-9]{1,9}):([0-9]{1,9})");
    /** The number of the first part with pictures; those with text have the numbers from 0. */
    private static final int FIRST_PICTURES_PART = 1_000_000;
    /** What a list of pictures adds to an entry, apart from the pictures. */
    private static final int PICTURES_BYTES = ",\"pictures\":[]".length();
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_FILE =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    /** An entry, or a part of a long answer, at its line and part: the unit of a page. */
    private record Piece(int line, int part, TimelineEntry entry, int bytes) {

        String cursor() {
            return line + ":" + part;
        }

        boolean before(int otherLine, int otherPart) {
            return line < otherLine || line == otherLine && position(part) < position(otherPart);
        }

        /** The parts with pictures come before those with text. */
        private static int position(int part) {
            return part >= FIRST_PICTURES_PART ? part - FIRST_PICTURES_PART : FIRST_PICTURES_PART + part;
        }
    }

    private final Path directory;
    private final long timelineLimit;
    private final long allLimit;
    private final Map<String, Long> sizes;
    private long total;
    /** The sizes of the drafts of this run together. */
    private long drafts;

    private JsonlTimelineStore(Path directory, long timelineLimit, long allLimit, Map<String, Long> sizes) {
        this.directory = directory;
        this.timelineLimit = timelineLimit;
        this.allLimit = allLimit;
        this.sizes = sizes;
        this.total = sizes.values().stream().mapToLong(Long::longValue).sum();
    }

    /** The timelines of the data directory, creating their directory {@code 0700} if needed. */
    public static JsonlTimelineStore in(DataDirectory data) throws IOException {
        return open(data.data().resolve(DIRECTORY), TIMELINE_LIMIT, ALL_LIMIT);
    }

    /** The timelines in {@code directory} with the given limits; the sizes of the timelines there are counted. */
    static JsonlTimelineStore open(Path directory, long timelineLimit, long allLimit) throws IOException {
        DataDirectory.createPrivateDirectory(directory);
        Map<String, Long> sizes = new HashMap<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (name.endsWith(SUFFIX) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    sizes.put(name.substring(0, name.length() - SUFFIX.length()), Files.size(file));
                }
            }
        }
        return new JsonlTimelineStore(directory, timelineLimit, allLimit, sizes);
    }

    @Override
    public synchronized void append(String sessionId, TimelineEntry entry) throws IOException {
        Path file = fileOf(sessionId);
        byte[] line = JSON.writeValueAsBytes(entry);
        try (FileChannel channel = FileChannel.open(file, Set.of(StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS), OWNER_FILE)) {
            long size = channel.size();
            // A line cut short by a crash stays a line of its own, which pages leave out (SES-18).
            boolean cut = size > 0 && !endsWithNewline(channel, size);
            long added = line.length + 1 + (cut ? 1 : 0);
            long others = total - sizes.getOrDefault(sessionId, 0L);
            if (size + added > timelineLimit) {
                throw new TimelineFullException("The timeline of chat " + sessionId + " is full");
            }
            if (others + size + added > allLimit) {
                throw new TimelineFullException("The timelines of all chats are full");
            }
            ByteBuffer buffer = ByteBuffer.allocate((int) added);
            if (cut) {
                buffer.put((byte) '\n');
            }
            buffer.put(line).put((byte) '\n').flip();
            try {
                while (buffer.hasRemaining()) {
                    channel.write(buffer, size + buffer.position());
                }
                channel.force(false);
            } finally {
                long now = channel.size();
                sizes.put(sessionId, now);
                total = others + now;
            }
        }
    }

    private static boolean endsWithNewline(FileChannel channel, long size) throws IOException {
        ByteBuffer last = ByteBuffer.allocate(1);
        channel.read(last, size - 1);
        return last.get(0) == '\n';
    }

    @Override
    public synchronized TimelinePage page(String sessionId, List<TimelineEntry> underWay, String before, int maxBytes)
            throws IOException {
        Path file = fileOf(sessionId);
        if (maxBytes < 3) {
            throw new IllegalArgumentException("A page needs room for an entry: " + maxBytes);
        }
        List<String> lines = readLines(sessionId, file);
        List<Piece> pieces = pieces(sessionId, lines, underWay, maxBytes);
        int end = pieces.size();
        if (before != null) {
            Matcher cursor = CURSOR.matcher(before);
            if (!cursor.matches() || Integer.parseInt(cursor.group(1)) > lines.size() + underWay.size()) {
                throw new IllegalArgumentException("Not a cursor of this timeline");
            }
            int line = Integer.parseInt(cursor.group(1));
            int part = Integer.parseInt(cursor.group(2));
            end = (int) pieces.stream().filter(piece -> piece.before(line, part)).count();
        }
        // Brackets of the array, then each entry and the comma before every one but the first.
        long used = 2;
        int start = end;
        while (start > 0 && used + pieces.get(start - 1).bytes() + (start == end ? 0 : 1) <= maxBytes) {
            used += pieces.get(start - 1).bytes() + (start == end ? 0 : 1);
            start--;
        }
        List<TimelineEntry> entries = pieces.subList(start, end).stream().map(Piece::entry).toList();
        return new TimelinePage(entries, start > 0 ? pieces.get(start).cursor() : null);
    }

    @Override
    public synchronized boolean hasMessage(String sessionId) throws IOException {
        // Not Files.newBufferedReader, which fails at bytes that are no UTF-8, such as those of a line cut by a crash.
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                Files.newInputStream(fileOf(sessionId)), StandardCharsets.UTF_8))) {
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                try {
                    if (JSON.readValue(line, TimelineEntry.class) instanceof TimelineEntry.User) {
                        return true;
                    }
                } catch (JacksonException e) {
                    // A page tells the log of it (SES-18).
                }
            }
            return false;
        } catch (NoSuchFileException e) {
            return false;
        }
    }

    /** The lines of the timeline; none when it does not exist, or cannot be read, which is told in the log. */
    private static List<String> readLines(String sessionId, Path file) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException e) {
            LOG.log(Level.WARNING, "The timeline of chat " + sessionId + " cannot be read: "
                    + LogText.safe(String.valueOf(e)));
            return List.of();
        }
        List<String> lines = new ArrayList<>(List.of(new String(bytes, StandardCharsets.UTF_8).split("\n", -1)));
        // The text after the last newline is empty, or a line cut short by a crash.
        if (lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        return lines;
    }

    /**
     * Every entry that can be read, then those of {@code underWay} at the lines they will get; the answers too long
     * for a page cut into parts.
     */
    private static List<Piece> pieces(String sessionId, List<String> lines, List<TimelineEntry> underWay,
            int maxBytes) {
        List<Piece> pieces = new ArrayList<>();
        int unreadable = 0;
        int tooLong = 0;
        for (int line = 0; line < lines.size() + underWay.size(); line++) {
            TimelineEntry entry;
            try {
                entry = line < lines.size() ? JSON.readValue(lines.get(line), TimelineEntry.class)
                        : underWay.get(line - lines.size());
            } catch (JacksonException e) {
                entry = null;
            }
            if (entry == null) {
                unreadable++;
                continue;
            }
            int bytes = size(entry);
            // An answer is measured as if it had ended already, so that its parts stay the same once it does.
            int around = entry instanceof TimelineEntry.Agent agent ? size(agent.withoutContent()) : 0;
            int kept = entry instanceof TimelineEntry.Agent agent ? bytes - size(agent.withText("")) + around : bytes;
            if (kept + 2 <= maxBytes) {
                pieces.add(new Piece(line, 0, entry, bytes));
            } else if (entry instanceof TimelineEntry.Agent agent && around + 2 < maxBytes) {
                tooLong += addPictures(pieces, line, agent, maxBytes - 2);
                int part = 0;
                for (String text : JsonText.parts(agent.text(), maxBytes - 2 - around)) {
                    TimelineEntry.Agent piece = agent.withText(text);
                    pieces.add(new Piece(line, part++, piece, size(piece)));
                }
            } else {
                tooLong++;
            }
        }
        if (unreadable > 0) {
            LOG.log(Level.WARNING, "The timeline of chat " + sessionId + " has " + unreadable
                    + " entries that cannot be read; they are left out");
        }
        if (tooLong > 0) {
            LOG.log(Level.WARNING, "The timeline of chat " + sessionId + " has " + tooLong
                    + " entries too long for a page; they are left out");
        }
        return pieces;
    }

    /**
     * The pictures of an answer in parts before those of its text. Neither moves the other: a picture that comes while
     * a client reads the pages, or more text, changes no part before a cursor the client has. For that, new
     * pictures have to be added at the end of the list. Returns how many pictures fit no page.
     */
    private static int addPictures(List<Piece> pieces, int line, TimelineEntry.Agent agent, int room) {
        List<TimelineEntry.Agent> parts = new ArrayList<>();
        List<TimelineEntry.AnswerPicture> pictures = new ArrayList<>();
        int around = size(agent.withoutContent()) + PICTURES_BYTES;
        int used = around;
        int tooLong = 0;
        for (TimelineEntry.AnswerPicture picture : agent.pictures()) {
            int bytes = size(picture);
            if (around + bytes > room) {
                tooLong++;
                continue;
            }
            if (!pictures.isEmpty() && used + 1 + bytes > room) {
                parts.add(agent.withPictures(pictures));
                pictures.clear();
                used = around;
            }
            used += bytes + (pictures.isEmpty() ? 0 : 1);
            pictures.add(picture);
        }
        if (!pictures.isEmpty()) {
            parts.add(agent.withPictures(pictures));
        }
        for (int part = 0; part < parts.size(); part++) {
            pieces.add(new Piece(line, FIRST_PICTURES_PART + part, parts.get(part), size(parts.get(part))));
        }
        return tooLong;
    }

    private static int size(Object value) {
        return JSON.writeValueAsBytes(value).length;
    }

    @Override
    public Draft draft(String sessionId) throws IOException {
        fileOf(sessionId);
        Path file = directory.resolve(sessionId + DRAFT_SUFFIX);
        Files.deleteIfExists(file);
        return new FileDraft(sessionId, file, FileChannel.open(file, Set.of(StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS), OWNER_FILE));
    }

    private final class FileDraft implements Draft {

        private final String sessionId;
        private final Path file;
        private final FileChannel channel;
        private long size;
        private long forcedAt = System.nanoTime();

        FileDraft(String sessionId, Path file, FileChannel channel) {
            this.sessionId = sessionId;
            this.file = file;
            this.channel = channel;
        }

        @Override
        public void keep(TimelineEntry entry) throws IOException {
            write(JSON.writeValueAsBytes(entry));
            force();
        }

        @Override
        public void keep(String text) throws IOException {
            write(JSON.writeValueAsBytes(text));
            if (System.nanoTime() - forcedAt >= FORCE_NANOS) {
                force();
            }
        }

        private void write(byte[] line) throws IOException {
            ByteBuffer buffer = ByteBuffer.allocate(line.length + 1).put(line).put((byte) '\n').flip();
            synchronized (JsonlTimelineStore.this) {
                // Once it ends, the answer takes about as much of the timeline as the draft does now.
                if (sizes.getOrDefault(sessionId, 0L) + size + buffer.limit() > timelineLimit
                        || total + drafts + buffer.limit() > allLimit) {
                    throw new TimelineFullException("The answer under way in chat " + sessionId
                            + " does not fit its timeline");
                }
                size += buffer.limit();
                drafts += buffer.limit();
            }
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
        }

        private void force() throws IOException {
            channel.force(false);
            forcedAt = System.nanoTime();
        }

        @Override
        public void delete() throws IOException {
            synchronized (JsonlTimelineStore.this) {
                drafts -= size;
                size = 0;
            }
            try {
                channel.close();
            } finally {
                Files.deleteIfExists(file);
            }
        }
    }

    @Override
    public List<String> leftDrafts() throws IOException {
        List<String> left = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                String id = name.endsWith(DRAFT_SUFFIX) ? name.substring(0, name.length() - DRAFT_SUFFIX.length()) : "";
                if (id.equals(parsedUuid(id)) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    left.add(id);
                }
            }
        }
        return left;
    }

    @Override
    public List<TimelineEntry> readDraft(String sessionId) throws IOException {
        fileOf(sessionId);
        String content = new String(Files.readAllBytes(directory.resolve(sessionId + DRAFT_SUFFIX)),
                StandardCharsets.UTF_8);
        List<TimelineEntry> parts = new ArrayList<>();
        TimelineEntry.Agent answer = null;
        int unreadable = 0;
        for (String line : content.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            TimelineEntry part;
            try {
                if (line.startsWith("\"")) {
                    part = answer == null ? null : answer.withText(JSON.readValue(line, String.class));
                } else {
                    part = JSON.readValue(line, TimelineEntry.class);
                }
            } catch (JacksonException e) {
                // Such as the last line, cut by the crash.
                part = null;
            }
            if (part instanceof TimelineEntry.Agent agent) {
                answer = agent;
            }
            if (part == null) {
                unreadable++;
            } else {
                parts.add(part);
            }
        }
        if (unreadable > 0) {
            LOG.log(Level.WARNING, "The answer that was under way in chat " + sessionId + " has " + unreadable
                    + " parts that cannot be read; they are left out");
        }
        return parts;
    }

    @Override
    public void deleteDraft(String sessionId) throws IOException {
        fileOf(sessionId);
        Files.deleteIfExists(directory.resolve(sessionId + DRAFT_SUFFIX));
    }

    @Override
    public synchronized void delete(String sessionId) throws IOException {
        Path file = fileOf(sessionId);
        deleteDraft(sessionId);
        Files.deleteIfExists(file);
        Long size = sizes.remove(sessionId);
        if (size != null) {
            total -= size;
        }
        DataDirectory.sync(directory);
    }

    /** The file of the chat; a {@code session_id} is a UUID, so it cannot name a path elsewhere. */
    private Path fileOf(String sessionId) {
        if (sessionId == null || !sessionId.equals(parsedUuid(sessionId))) {
            throw new IllegalArgumentException("Not a chat id");
        }
        return directory.resolve(sessionId + SUFFIX);
    }

    private static String parsedUuid(String value) {
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
