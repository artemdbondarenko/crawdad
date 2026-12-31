package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.What;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles.RefusedException;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles.Status;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * The git directory of the service, in which git compares the working folder: the agent may write the one of the
 * repository, and git runs programs that a configuration names ({@code CHG-3}). It has a configuration of its own, a
 * copy of the index and of the rules, and the name of the last commit; the objects are read where they are.
 */
final class GitDirectory {

    /** Nobody else reads what is kept ({@code FILE-4}). */
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_FOLDER =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_FILE =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

    /** The index of the repository with its shared part. */
    static final int MAX_INDEX = 128 * 1024 * 1024;
    /** Everything that is kept: the copy of the index and the contents ({@code CHG-15}). */
    static final long MAX_KEPT = 256L * 1024 * 1024;
    /** What is left of it for the rules, the configuration and what the search for renames writes. */
    private static final long RESERVE = 8L * 1024 * 1024;
    /** A file of rules outside the folders. */
    static final int MAX_RULES = 1024 * 1024;

    private static final String SHARED_INDEX = "sharedindex.";
    private static final byte[] NO_INPUT = {};
    /** What of the service's environment says where the owner's own configuration of git is. */
    private static final List<String> OWNERS_CONFIGURATION = List.of("HOME", "XDG_CONFIG_HOME", "GIT_CONFIG_GLOBAL",
            "GIT_CONFIG_SYSTEM", "GIT_CONFIG_NOSYSTEM");

    /** What the copy of the index was made from. */
    private record Source(Repository repository, String prefix, String head, String format, Status index) {}

    private final Path folder;
    private final Path directory;
    private final Path configuration;
    private final long limit;
    private final Map<String, String> environment;
    private Source source;
    private List<String> submodules = List.of();
    private boolean tracking;
    private List<String> trackedRules = List.of();
    private Map<What, Status> rulesOutside = Map.of();
    private long keptIndex;
    private long keptObjects;

    /** {@code environment} is that of the service; it leads to the global rules of the owner. */
    GitDirectory(Path folder, Map<String, String> environment) {
        this(folder, environment, MAX_KEPT);
    }

    GitDirectory(Path folder, Map<String, String> environment, long limit) {
        this.limit = limit;
        this.folder = folder;
        this.directory = folder.resolve("git");
        this.configuration = folder.resolve("config");
        this.environment = Map.copyOf(environment);
    }

    /**
     * Brings everything up to date with {@code repository}. {@code prefix} is the working folder in it, with a slash at
     * the end unless it is the root. Returns whether the objects stored before are still there.
     */
    boolean prepare(Repository repository, String prefix, GitProcess git) throws IOException {
        Map<String, String> theirs = Map.of("GIT_DIR", repository.directory().toString());
        String format = RawText.of(git.run(folder(), theirs, NO_INPUT, "rev-parse", "--show-object-format")).strip();
        String head = head(git, theirs);
        boolean kept = source != null && source.repository().common().equals(repository.common())
                && source.format().equals(format);
        if (!kept) {
            source = null;
            create(repository, format);
            keptObjects = 0;
        }
        rules(repository, git);
        Status index = indexStatus(repository);
        Source now = new Source(repository, prefix, head, format, index);
        if (!now.equals(source)) {
            source = null;
            write(directory.resolve("HEAD"), RawText.bytes(head.isEmpty() ? "ref: refs/heads/none\n" : head + "\n"));
            index(repository, index);
            adjust(repository, prefix, git);
            source = now;
        }
        return kept;
    }

    /** The submodules in the working folder, whose entries the copy of the index does not have. */
    List<String> submodules() {
        return submodules;
    }

    /** The {@code .gitignore} files in the working folder that the index has. */
    List<String> trackedRules() {
        return trackedRules;
    }

    /** What the system knows about the files of rules outside the folders, as far as they are there. */
    Map<What, Status> rulesOutside() {
        return rulesOutside;
    }

    /** Whether the index has anything in the working folder. */
    boolean isTracking() {
        return tracking;
    }

    /** The folder where git is started when it needs none of the owner's. */
    Path folder() throws IOException {
        return Files.createDirectories(folder, OWNER_FOLDER);
    }

    /** The places git gets for a comparison of {@code repository}. */
    Map<String, String> places(Repository repository) {
        return Map.of("GIT_DIR", directory.toString(), "GIT_WORK_TREE", repository.root().toString(),
                "XDG_CONFIG_HOME", configuration.toString());
    }

    /** The places for a look at objects only. */
    Map<String, String> placesOfObjects() {
        return Map.of("GIT_DIR", directory.toString());
    }

    /** The places for a search in an index with nothing but {@code name}. */
    Map<String, String> placesOfIndex(String name) {
        return Map.of("GIT_DIR", directory.toString(), "GIT_INDEX_FILE", folder.resolve(name).toString());
    }

    /** Whether {@code object} is among the contents kept here. */
    boolean has(String object) {
        return Files.exists(object(object));
    }

    private Path object(String name) {
        return directory.resolve("objects").resolve(name.substring(0, 2)).resolve(name.substring(2));
    }

    /** Deletes every object but those of {@code needed}. */
    void keep(Set<String> needed) throws IOException {
        Path all = directory.resolve("objects");
        if (!Files.exists(all)) {
            return;
        }
        long left = 0;
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(all, "[0-9a-f][0-9a-f]")) {
            for (Path first : folders) {
                try (DirectoryStream<Path> objects = Files.newDirectoryStream(first)) {
                    for (Path object : objects) {
                        if (needed.contains(first.getFileName().toString() + object.getFileName())) {
                            left += Files.size(object);
                        } else {
                            Files.delete(object);
                        }
                    }
                }
            }
        }
        keptObjects = left;
    }

    /**
     * Keeps {@code content} as an object, as git would, and returns its name; {@code null} when there is no room.
     */
    String store(byte[] content) throws IOException {
        byte[] head = ("blob " + content.length + "\0").getBytes(StandardCharsets.US_ASCII);
        MessageDigest digest = digest(source.format());
        digest.update(head);
        String name = HexFormat.of().formatHex(digest.digest(content));
        Path object = object(name);
        if (!Files.exists(object)) {
            Files.createDirectories(object.getParent(), OWNER_FOLDER);
            // A count that is cut short leaves no half of an object under its name.
            Path part = folder.resolve("object");
            Deflater fast = new Deflater(Deflater.BEST_SPEED);
            try (OutputStream out = new DeflaterOutputStream(create(part), fast)) {
                out.write(head);
                out.write(content);
            } finally {
                fast.end();
            }
            long size = Files.size(part);
            if (keptIndex + keptObjects + size > limit - RESERVE) {
                Files.delete(part);
                return null;
            }
            Files.move(part, object, StandardCopyOption.ATOMIC_MOVE);
            keptObjects += size;
        }
        return name;
    }

    /** As many zeros as a name of an object has. */
    String noObject() {
        return "0".repeat(digest(source.format()).getDigestLength() * 2);
    }

    private static MessageDigest digest(String format) {
        try {
            return MessageDigest.getInstance(format.equals("sha256") ? "SHA-256" : "SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The name of the last commit; empty when there is none yet. */
    private String head(GitProcess git, Map<String, String> theirs) throws IOException {
        GitProcess.Output commit = git.end(folder(), theirs, NO_INPUT, "rev-parse", "--verify", "-q", "HEAD^{commit}");
        if (commit.code() == 0) {
            return RawText.of(commit.out()).strip();
        }
        if (git.end(folder(), theirs, NO_INPUT, "rev-parse", "--verify", "-q", "HEAD").code() == 0) {
            throw new IOException("The last commit is not there");
        }
        return "";
    }

    private void create(Repository repository, String format) throws IOException {
        if (!format.equals("sha1") && !format.equals("sha256")) {
            throw new IOException("Unknown names of objects");
        }
        delete(directory);
        Files.createDirectories(directory.resolve("objects/info"), OWNER_FOLDER);
        Files.createDirectories(directory.resolve("refs"), OWNER_FOLDER);
        Files.createDirectories(directory.resolve("info"), OWNER_FOLDER);
        Files.createDirectories(configuration.resolve("git"), OWNER_FOLDER);
        boolean sha256 = format.equals("sha256");
        write(directory.resolve("config"), RawText.bytes("""
                [core]
                repositoryformatversion = %d
                bare = false
                fsmonitor = false
                untrackedCache = false
                bigFileThreshold = 1m
                hooksPath = /dev/null
                %s""".formatted(sha256 ? 1 : 0, sha256 ? "[extensions]\nobjectformat = sha256\n" : "")));
        // What is compared is what is on the disk, and a filter would be a program of the repository.
        write(directory.resolve("info/attributes"),
                RawText.bytes("* -text -eol -ident -filter -working-tree-encoding\n"));
        write(directory.resolve("objects/info/alternates"),
                RawText.bytes(quoted(RawText.of(repository.common().resolve("objects"))) + "\n"));
    }

    /** A path as git reads it from a file of lines. */
    private static String quoted(String path) {
        StringBuilder quoted = new StringBuilder("\"");
        for (char letter : path.toCharArray()) {
            if (letter < ' ' || letter == '"' || letter == '\\' || letter > '~') {
                quoted.append(String.format("\\%03o", (int) letter));
            } else {
                quoted.append(letter);
            }
        }
        return quoted.append('"').toString();
    }

    /** Creates a file, or empties the one that is there. */
    private static OutputStream create(Path file) throws IOException {
        return Channels.newOutputStream(Files.newByteChannel(file,
                Set.of(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING),
                OWNER_FILE));
    }

    private static void write(Path file, byte[] content) throws IOException {
        try (OutputStream out = create(file)) {
            out.write(content);
        }
    }

    /** Deletes everything that is kept here ({@code CHG-15}). */
    void clear() throws IOException {
        source = null;
        keptObjects = 0;
        keptIndex = 0;
        delete(folder);
    }

    static void delete(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> all = Files.walk(folder)) {
            for (Path path : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** Copies the rules that lie outside the folders: those of the repository and the owner's global ones. */
    private void rules(Repository repository, GitProcess git) throws IOException {
        StringBuilder exclude = new StringBuilder(RawText.of(readBelow(repository.common(), "info/exclude", MAX_RULES)));
        // Git does not enter the places of keys, unless a rule in a folder asks for it; then they are left out later.
        for (Path place : repository.closed()) {
            exclude.append("\n/").append(RawText.of(repository.root().relativize(place))
                    .replaceAll("[\\\\*?\\[ ]", "\\\\$0")).append("\n");
        }
        write(directory.resolve("info/exclude"), RawText.bytes(exclude.toString()));
        Map<What, Status> found = new EnumMap<>(What.class);
        try (FolderFiles files = FolderFiles.open(repository.common())) {
            Status status = files.status(RawText.bytes("info/exclude"));
            if (status != null) {
                found.put(What.EXCLUDE, status);
            }
        }
        Path global = globalRules(git);
        write(configuration.resolve("git/ignore"), global == null ? NO_INPUT : readAnywhere(global, found));
        rulesOutside = found;
    }

    /** Where the owner's own git has its global rules, asked with nothing of the repository. */
    private Path globalRules(GitProcess git) throws IOException {
        Map<String, String> owners = new HashMap<>();
        owners.put("GIT_DIR", directory.toString());
        owners.put("GIT_CONFIG_NOSYSTEM", "0");
        OWNERS_CONFIGURATION.forEach(name -> {
            if (environment.containsKey(name)) {
                owners.put(name, environment.get(name));
            }
        });
        if (!environment.containsKey("GIT_CONFIG_GLOBAL")) {
            // Set to nothing it would name no file; without it git looks at the usual places.
            owners.put("GIT_CONFIG_GLOBAL", null);
        }
        GitProcess.Output named = git.end(folder(), owners, NO_INPUT, "config", "--includes", "-z", "--type=path",
                "--get", "core.excludesFile");
        if (named.code() == 0) {
            Path rules = Path.of(new String(named.out(), 0, named.out().length - 1, StandardCharsets.UTF_8));
            return rules.isAbsolute() ? rules : null;
        }
        if (named.code() != 1) {
            throw new IOException("git config ended with " + named.code());
        }
        String home = environment.getOrDefault("XDG_CONFIG_HOME", "");
        if (home.isEmpty() && !environment.containsKey("HOME")) {
            return null;
        }
        Path rules = home.isEmpty() ? Path.of(environment.get("HOME"), ".config", "git", "ignore")
                : Path.of(home, "git", "ignore");
        return rules.isAbsolute() ? rules : null;
    }

    /** The owner's own global rules, which a link may lead to; empty when they are not there. */
    private static byte[] readAnywhere(Path file, Map<What, Status> found) throws IOException {
        int descriptor;
        try {
            descriptor = NativeFiles.open(NativeFiles.WORKING_DIRECTORY,
                    file.toString().getBytes(StandardCharsets.UTF_8), NativeFiles.FIND, NativeFiles.NO_MAGIC_LINKS);
        } catch (RefusedException e) {
            if (e.missing()) {
                return NO_INPUT;
            }
            throw e;
        }
        try {
            Status status = NativeFiles.status(descriptor);
            if (!status.isRegular()) {
                throw new IOException("The global rules are not a file");
            }
            found.put(What.GLOBAL, status);
            byte[] rules = NativeFiles.content(descriptor, MAX_RULES + 1);
            if (rules.length > MAX_RULES) {
                throw new IOException("The global rules are too long");
            }
            return rules;
        } finally {
            NativeFiles.close(descriptor);
        }
    }

    /** A regular file of the repository's git directory; empty when it is not there. */
    private static byte[] readBelow(Path folder, String name, int limit) throws IOException {
        try (FolderFiles files = FolderFiles.open(folder)) {
            return switch (files.read(RawText.bytes(name), limit)) {
                case FolderFiles.Content found -> found.bytes();
                case FolderFiles.Nothing nothing when nothing == FolderFiles.Nothing.MISSING -> NO_INPUT;
                default -> throw new IOException("Not a file of git, or too long");
            };
        }
    }

    /** What the system knows about the index; {@code null} when there is none. */
    private static Status indexStatus(Repository repository) throws IOException {
        try (FolderFiles files = FolderFiles.open(repository.directory())) {
            return files.status(RawText.bytes("index"));
        }
    }

    private void index(Repository repository, Status status) throws IOException {
        Path copy = directory.resolve("index");
        Files.deleteIfExists(copy);
        // Left by a git that was ended with its count.
        Files.deleteIfExists(directory.resolve("index.lock"));
        try (DirectoryStream<Path> old = Files.newDirectoryStream(directory, SHARED_INDEX + "*")) {
            for (Path shared : old) {
                Files.delete(shared);
            }
        }
        keptIndex = 0;
        if (status == null) {
            return;
        }
        byte[] index = readBelow(repository.directory(), "index", MAX_INDEX);
        makeRoom(index.length);
        write(copy, index);
        // Git reads the content of a file that changed in the moment the index was written; it tells by this time.
        Files.setLastModifiedTime(copy, FileTime.from(status.modified()));
        String text = RawText.of(index);
        if (!text.contains("link")) {
            return;
        }
        int left = MAX_INDEX - index.length;
        try (DirectoryStream<Path> parts = Files.newDirectoryStream(repository.directory(),
                SHARED_INDEX + "{" + "[0-9a-f]".repeat(40) + "," + "[0-9a-f]".repeat(64) + "}")) {
            for (Path part : parts) {
                String name = part.getFileName().toString();
                byte[] id = HexFormat.of().parseHex(name.substring(SHARED_INDEX.length()));
                // Git leaves the shared parts of older indexes there for two weeks.
                if (text.contains(RawText.of(id))) {
                    byte[] shared = readBelow(repository.directory(), name, left);
                    left -= shared.length;
                    makeRoom(shared.length);
                    write(directory.resolve(name), shared);
                }
            }
        }
    }

    /** The index comes before the contents: without it there is no count, and they can be read again. */
    private void makeRoom(int index) throws IOException {
        keptIndex += index;
        if (keptIndex + keptObjects > limit - RESERVE) {
            keep(Set.of());
        }
    }

    /**
     * Takes out of the copy what would make git enter a submodule or a place of keys, and the marks that make it pass
     * over a file that is there.
     */
    private void adjust(Repository repository, String prefix, GitProcess git) throws IOException {
        List<String> removed = new ArrayList<>();
        List<String> modules = new ArrayList<>();
        List<String> assumed = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> rules = new ArrayList<>();
        boolean any = false;
        Map<String, String> places = places(repository);
        Path root = repository.root();
        try (FolderFiles files = FolderFiles.open(root)) {
            for (String entry : RawText.split(git.run(root, places, NO_INPUT, "ls-files", "-v", "-s", "-z"))) {
                char tag = entry.charAt(0);
                String path = StatusOutput.checked(entry.substring(entry.indexOf('\t') + 1));
                any |= path.startsWith(prefix);
                if (entry.startsWith("160000 ", 2)) {
                    removed.add(path);
                    if (path.startsWith(prefix)) {
                        modules.add(path);
                    }
                    continue;
                }
                if (repository.isClosed(path)) {
                    removed.add(path);
                    continue;
                }
                if (path.startsWith(prefix) && isRules(path)) {
                    rules.add(path);
                }
                if (Character.isLowerCase(tag)) {
                    assumed.add(path);
                }
                // A file that a sparse checkout left out is not a deleted one.
                if (Character.toUpperCase(tag) == 'S' && files.read(RawText.bytes(path), 0) != FolderFiles.Nothing.MISSING) {
                    skipped.add(path);
                }
            }
        }
        update(git, root, places, removed, "--force-remove");
        update(git, root, places, assumed, "--no-assume-unchanged");
        update(git, root, places, skipped, "--no-skip-worktree");
        submodules = List.copyOf(modules);
        trackedRules = List.copyOf(rules);
        tracking = any;
    }

    /** Whether git reads rules from a file with this path. */
    static boolean isRules(String path) {
        return path.equals(".gitignore") || path.endsWith("/.gitignore");
    }

    private static void update(GitProcess git, Path root, Map<String, String> places, List<String> paths,
            String how) throws IOException {
        if (!paths.isEmpty()) {
            git.run(root, places, RawText.join(paths), "update-index", "-z", how, "--stdin");
        }
    }
}
