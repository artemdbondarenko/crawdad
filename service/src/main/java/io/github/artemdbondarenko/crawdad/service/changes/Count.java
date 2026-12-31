package io.github.artemdbondarenko.crawdad.service.changes;

import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Change;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Content;
import io.github.artemdbondarenko.crawdad.service.changes.ChangedFile.Executable;
import io.github.artemdbondarenko.crawdad.service.changes.Deadline.TooSlowException;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.Rules;
import io.github.artemdbondarenko.crawdad.service.changes.RecentChanges.What;
import io.github.artemdbondarenko.crawdad.service.changes.RepositoryFinder.NoRepositoryException;
import io.github.artemdbondarenko.crawdad.service.changes.StatusOutput.Committed;
import io.github.artemdbondarenko.crawdad.service.storage.NativeFiles.Status;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Compares the working folder with the last commit of its repository ({@code CHG-1}). Git says which files differ; what
 * is in them the service reads itself. One count at a time: they share a git directory and what they remember.
 */
final class Count {

    static final Duration TIME = Duration.ofSeconds(10);
    /** Reading the lines of one file. */
    static final Duration LINES_TIME = Duration.ofSeconds(5);
    /** How many files and how many nested repositories are listed. */
    static final int MAX_LISTED = 2_000;
    /** The contents read in one count, of both sides. */
    static final int MAX_CONTENTS = 64 * 1024 * 1024;

    /** A file that changed so lately may change again without another time of its status. */
    private static final Duration SETTLED = Duration.ofSeconds(2);

    /** A side of a file is not read, and why. */
    private static final class NotReadException extends Exception {

        private static final long serialVersionUID = 1L;
        private final transient Content why;

        private NotReadException(Content why) {
            super(why.name(), null, false, false);
            this.why = why;
        }
    }

    /** What was found out about the contents of a file. {@code cost} is how many bytes were read for it. */
    private record Compared(Content content, boolean lossy, String oldObject, String newObject, int cost) {}

    /** A comparison that holds as long as the file on the disk and the last commit are the same. */
    private record Known(Status status, Committed before, Compared compared) {}

    /** A changed file with what a rename needs to know: its side in the last commit and its mode on the disk. */
    private record Looked(ChangedFile file, Committed before, String mode) {}

    private final RepositoryFinder finder;
    private final Map<String, String> environment;
    private final GitDirectory directory;
    private final Duration time;
    private final InstantSource clock;
    private final RecentChanges recent = new RecentChanges();
    private Map<String, Known> known = new HashMap<>();
    private volatile Path checkedProgram;
    private FileTime checkedTime;

    /** {@code folder} is where the count keeps its files; {@code environment} is that of the service. */
    Count(RepositoryFinder finder, Map<String, String> environment, Path folder, Duration time,
            InstantSource clock) {
        this.finder = finder;
        this.environment = Map.copyOf(environment);
        this.directory = new GitDirectory(folder, environment);
        this.time = time;
        this.clock = clock;
    }

    CountResult count(Path workingFolder) {
        return count(workingFolder, deadline());
    }

    /** The time one count may take, from now on. */
    Deadline deadline() {
        return Deadline.in(time);
    }

    synchronized CountResult count(Path workingFolder, Deadline deadline) {
        NoRepositoryException missing = null;
        Repository repository = null;
        try {
            repository = finder.find(workingFolder);
        } catch (NoRepositoryException e) {
            missing = e;
        }
        if (missing != null && missing.state() == ChangesState.HOME_FOLDER) {
            return CountResult.failed(missing.state());
        }
        CountResult result = compare(workingFolder, repository, missing, deadline);
        return result.with(recent.list(clock.instant()));
    }

    /** Whether nothing may be counted in {@code workingFolder}, because it is the home folder or holds it. */
    boolean isHome(Path workingFolder) {
        return finder.isHome(workingFolder);
    }

    /** Deletes everything that is kept on the disk. */
    synchronized void clear() throws IOException {
        known = new HashMap<>();
        directory.clear();
    }

    private CountResult compare(Path workingFolder, Repository repository, NoRepositoryException missing,
            Deadline deadline) {
        try {
            if (repository != null) {
                try (FolderFiles files = FolderFiles.open(repository.root())) {
                    Status git = files.status(RawText.bytes(".git"));
                    if (git != null) {
                        recent.sawRepository(Map.entry(repository.root().toString(), git.inode()), clock.instant());
                    }
                }
            } else if (missing.state() == ChangesState.NO_REPOSITORY) {
                recent.sawRepository(null, clock.instant());
            }
            Path folder = workingFolder.toRealPath();
            Optional<Path> program = GitProgram.find(environment.getOrDefault("PATH", ""), folder);
            if (program.isEmpty() || !isNewEnough(program.get(), deadline)) {
                return CountResult.failed(ChangesState.NO_GIT);
            }
            if (missing != null) {
                return CountResult.failed(missing.state());
            }
            return new Run(repository, folder, new GitProcess(program.get(), deadline), deadline).result();
        } catch (TooSlowException e) {
            return CountResult.failed(ChangesState.TOO_SLOW);
        } catch (IOException | InvalidPathException e) {
            return CountResult.failed(ChangesState.UNREADABLE);
        }
    }

    /** Deletes the contents that are not among {@code needed}. */
    synchronized void keep(Set<String> needed) throws IOException {
        directory.keep(needed);
    }

    /** The lines of a file that a count listed; they need not wait for the count under way. */
    List<FileLine> lines(ChangedFile file, Deadline deadline) throws IOException {
        boolean hasLines = switch (file.content()) {
            case TEXT, LINK, LINE_ENDS -> true;
            case BINARY, TOO_LARGE, NOT_READ -> false;
        };
        Path program = checkedProgram;
        if (!hasLines || program == null) {
            throw new IOException("There are no lines to show");
        }
        return FileLines.of(file, directory.folder(), directory.placesOfObjects(), new GitProcess(program, deadline),
                deadline);
    }

    private boolean isNewEnough(Path program, Deadline deadline) throws IOException {
        FileTime modified = Files.getLastModifiedTime(program);
        if (program.equals(checkedProgram) && modified.equals(checkedTime)) {
            return true;
        }
        GitProcess.Output version = new GitProcess(program, deadline).end(directory.folder(), Map.of(), new byte[0],
                "version");
        if (version.code() != 0 || !GitProgram.isNewEnough(RawText.of(version.out()))) {
            return false;
        }
        checkedProgram = program;
        checkedTime = modified;
        return true;
    }

    /** One count of a repository. */
    private final class Run {

        private final Repository repository;
        private final Path folder;
        private final String prefix;
        private final GitProcess git;
        private final Deadline deadline;
        private final Map<String, Known> knownNow = new HashMap<>();
        private int contentsLeft = MAX_CONTENTS;

        private Run(Repository repository, Path folder, GitProcess git, Deadline deadline) {
            this.repository = repository;
            this.folder = folder;
            this.prefix = folder.equals(repository.root()) ? ""
                    : RawText.of(repository.root().relativize(folder)) + "/";
            this.git = git;
            this.deadline = deadline;
        }

        private CountResult result() throws IOException {
            if (!directory.prepare(repository, prefix, git)) {
                known.clear();
            }
            GitProcess.Output output = git.end(folder, directory.places(repository), new byte[0],
                    StatusOutput.COMMAND);
            if (output.code() != 0) {
                throw new IOException("git status ended with " + output.code());
            }
            StatusOutput status = StatusOutput.parse(output.out(), output.err());
            recent.sawRules(rules(status), clock.instant());
            if (isHiddenWhole(status)) {
                return CountResult.failed(ChangesState.NO_REPOSITORY);
            }

            Map<String, Committed> inGit = new LinkedHashMap<>();
            status.tracked().forEach((path, before) -> {
                if (!repository.isClosed(path)) {
                    inGit.put(path, before);
                }
            });
            List<String> untracked = new ArrayList<>();
            for (String path : status.untracked()) {
                Committed before = inGit.get(path);
                // Taken out of the index only: it is still compared with the last commit.
                if ((before == null || before.isSubmodule()) && !repository.isClosed(path)) {
                    inGit.remove(path);
                    untracked.add(path);
                }
            }
            List<Looked> looked = new ArrayList<>();
            int more = 0;
            int moreUntracked = 0;
            try (FolderFiles files = FolderFiles.open(repository.root());
                    GitObjects objects = new GitObjects(git.talk(directory.folder(), directory.places(repository),
                            GitObjects.COMMAND), deadline)) {
                for (Map.Entry<String, Committed> entry : inGit.entrySet()) {
                    if (looked.size() == MAX_LISTED) {
                        more++;
                        continue;
                    }
                    // Out of the index and hidden since: the rules hold for it, so it is not read either.
                    if (status.hides(entry.getKey())
                            && files.read(RawText.bytes(entry.getKey()), 0) != FolderFiles.Nothing.MISSING) {
                        continue;
                    }
                    Committed before = entry.getValue().isSubmodule() ? Committed.NONE : entry.getValue();
                    Looked file = look(entry.getKey(), before, false, files, objects);
                    if (file != null) {
                        looked.add(file);
                    }
                }
                for (String path : untracked) {
                    if (looked.size() == MAX_LISTED) {
                        moreUntracked++;
                        continue;
                    }
                    Looked file = look(path, Committed.NONE, true, files, objects);
                    if (file != null) {
                        looked.add(file);
                    }
                }
                looked = renamed(looked, objects);
            }
            known = knownNow;
            return result(status, looked.stream().map(Looked::file).toList(), more, moreUntracked);
        }

        private CountResult result(StatusOutput status, List<ChangedFile> files, int more, int moreUntracked) {
            TreeSet<String> nested = new TreeSet<>(directory.submodules());
            status.nested().stream().filter(path -> !repository.isClosed(path)).forEach(nested::add);
            List<String> hidden = status.hidden().stream()
                    .filter(path -> !repository.isClosed(path.endsWith("/") ? path.substring(0, path.length() - 1)
                            : path)).toList();
            int hiddenFolders = (int) hidden.stream().filter(path -> path.endsWith("/")).count();
            int untracked = (int) files.stream().filter(ChangedFile::untracked).count();
            return new CountResult(ChangesState.READY,
                    files.stream().sorted(Comparator.comparing(ChangedFile::path)).toList(),
                    files.size() + more + moreUntracked, untracked + moreUntracked, hidden.size() - hiddenFolders,
                    hiddenFolders, status.closedFolders(),
                    nested.stream().limit(MAX_LISTED).map(this::inFolder).toList(), nested.size(),
                    List.of());
        }

        /** Every file of rules git read, with what the system knows about it now. */
        private Map<Rules, Status> rules(StatusOutput status) throws IOException {
            Map<Rules, Status> found = new HashMap<>();
            directory.rulesOutside().forEach((what, known) -> found.put(new Rules(what, what == What.EXCLUDE
                    ? RawText.of(folder.relativize(repository.common().resolve("info/exclude"))) : null), known));
            Set<String> paths = new HashSet<>(directory.trackedRules());
            Stream.concat(status.untracked().stream(), status.hidden().stream()).filter(GitDirectory::isRules)
                    .filter(path -> !repository.isClosed(path)).forEach(paths::add);
            for (int end = prefix.length(); end > 0; end = prefix.lastIndexOf('/', end - 2) + 1) {
                paths.add(prefix.substring(0, prefix.lastIndexOf('/', end - 2) + 1) + ".gitignore");
            }
            try (FolderFiles files = FolderFiles.open(repository.root())) {
                for (String path : paths) {
                    deadline.check();
                    Rules rules = new Rules(What.GITIGNORE, fromFolder(path));
                    try {
                        Status known = files.status(RawText.bytes(path));
                        // Git follows no link to rules.
                        if (known != null && known.isRegular()) {
                            found.put(rules, known);
                        }
                    } catch (IOException e) {
                        found.put(rules, null);
                    }
                }
            }
            return found;
        }

        /** The path relative to the working folder, also of a file above it. */
        private String fromFolder(String path) {
            if (path.startsWith(prefix)) {
                return inFolder(path);
            }
            String above = path.substring(0, path.lastIndexOf('/') + 1);
            long steps = prefix.substring(above.length()).chars().filter(one -> one == '/').count();
            return "../".repeat((int) steps) + path.substring(above.length());
        }

        /** The rules of a larger repository hide the working folder, and nothing in it is in git. */
        private boolean isHiddenWhole(StatusOutput status) {
            return !directory.isTracking() && status.tracked().isEmpty()
                    && status.hidden().stream().anyMatch(path -> path.endsWith("/") && prefix.startsWith(path));
        }

        private String inFolder(String path) {
            return path.substring(prefix.length());
        }

        /** Compares one file; {@code null} when it does not differ, or is not a file that can be listed. */
        private Looked look(String path, Committed before, boolean untracked, FolderFiles files, GitObjects objects)
                throws IOException {
            deadline.check();
            byte[] name = RawText.bytes(path);
            Known last = known.get(path);
            if (last != null && last.before().equals(before) && isKept(last)
                    && last.status().equals(statusOf(files, name))) {
                knownNow.put(path, last);
                return changed(path, before, untracked, last.status(), spend(last));
            }
            return switch (files.read(name, Contents.MAX_BYTES)) {
                case FolderFiles.Content found -> read(path, before, untracked, found.status(), found.bytes(), objects);
                case FolderFiles.Link found -> read(path, before, untracked, found.status(), found.target(), objects);
                case FolderFiles.TooLarge found -> changed(path, before, untracked, found.status(),
                        unread(Content.TOO_LARGE));
                case FolderFiles.Nothing nothing when nothing == FolderFiles.Nothing.NOT_READ -> {
                    Change change = before.exists() ? Change.CHANGED : Change.NEW;
                    Status status = statusOf(files, name);
                    yield new Looked(new ChangedFile(inFolder(path), null, change, untracked, Content.NOT_READ,
                            status == null ? 0 : status.size(), Executable.SAME, false, null, null), before, null);
                }
                case FolderFiles.Nothing nothing -> before.exists() ? deleted(path, before, objects) : null;
            };
        }

        /** Whether the content is still to be had; one that is in the last commit need not be kept. */
        private boolean isKept(Known last) {
            String object = last.compared().newObject();
            return object.equals(last.before().object()) || directory.has(object);
        }

        /** What the system knows about a file; {@code null} also when it does not say. */
        private static Status statusOf(FolderFiles files, byte[] name) {
            try {
                return files.status(name);
            } catch (IOException e) {
                return null;
            }
        }

        private Compared spend(Known last) {
            if (last.compared().cost() > contentsLeft) {
                return unread(Content.NOT_READ);
            }
            contentsLeft -= last.compared().cost();
            return last.compared();
        }

        private static Compared unread(Content why) {
            return new Compared(why, false, null, null, 0);
        }

        private Looked read(String path, Committed before, boolean untracked, Status status, byte[] now,
                GitObjects objects) throws IOException {
            int left = contentsLeft;
            Compared compared;
            try {
                spend(now.length);
                String object = directory.store(now);
                if (object == null) {
                    throw new NotReadException(Content.NOT_READ);
                }
                boolean same = object.equals(before.object());
                byte[] old = same ? now : before.exists() ? old(before, objects) : null;
                Content content = Contents.compare(old, now);
                compared = new Compared(status.isLink() && content != Content.TOO_LARGE ? Content.LINK : content,
                        !Contents.isText(old) || !Contents.isText(now), before.object(), object, left - contentsLeft);
            } catch (NotReadException e) {
                return changed(path, before, untracked, status, unread(e.why));
            }
            if (status.changed().isBefore(Instant.now().minus(SETTLED))) {
                knownNow.put(path, new Known(status, before, compared));
            }
            return changed(path, before, untracked, status, compared);
        }

        private Looked deleted(String path, Committed before, GitObjects objects) throws IOException {
            Compared compared;
            try {
                byte[] old = old(before, objects);
                Content content = Contents.compare(old, null);
                compared = new Compared(before.isLink() && content != Content.TOO_LARGE ? Content.LINK : content,
                        !Contents.isText(old), before.object(), null, 0);
            } catch (NotReadException e) {
                compared = unread(e.why);
            }
            return new Looked(new ChangedFile(inFolder(path), null, Change.DELETED, false, compared.content(), 0,
                    Executable.SAME, compared.lossy(), compared.oldObject(), null), before, null);
        }

        private Looked changed(String path, Committed before, boolean untracked, Status status, Compared compared) {
            String mode = status.isLink() ? "120000" : status.isExecutable() ? "100755" : "100644";
            if (compared.newObject() != null && new Committed(mode, compared.newObject()).equals(before)) {
                return null;
            }
            return new Looked(new ChangedFile(inFolder(path), null, before.exists() ? Change.CHANGED : Change.NEW,
                    untracked, compared.content(), status.size(), executable(before, mode), compared.lossy(),
                    compared.oldObject(), compared.newObject()), before, mode);
        }

        private byte[] old(Committed before, GitObjects objects) throws IOException, NotReadException {
            long size = objects.size(before.object());
            if (size < 0) {
                throw new NotReadException(Content.NOT_READ);
            }
            if (size > Contents.MAX_BYTES) {
                throw new NotReadException(Content.TOO_LARGE);
            }
            spend((int) size);
            return objects.content(before.object(), (int) size);
        }

        private void spend(int bytes) throws NotReadException {
            if (bytes > contentsLeft) {
                throw new NotReadException(Content.NOT_READ);
            }
            contentsLeft -= bytes;
        }

        private static Executable executable(Committed before, String mode) {
            if (!before.exists() || before.isLink() || mode.equals("120000")) {
                return Executable.SAME;
            }
            boolean now = mode.equals("100755");
            return now == before.isExecutable() ? Executable.SAME : now ? Executable.ADDED : Executable.REMOVED;
        }

        /** Puts a renamed file in the place of a deleted and a new one. */
        private List<Looked> renamed(List<Looked> looked, GitObjects objects) throws IOException {
            Map<String, Looked> gone = new HashMap<>();
            List<Renames.Side> before = new ArrayList<>();
            List<Renames.Side> after = new ArrayList<>();
            for (Looked one : looked) {
                ChangedFile file = one.file();
                if (file.change() == Change.DELETED && file.oldObject() != null) {
                    gone.put(prefix + file.path(), one);
                    before.add(new Renames.Side(prefix + file.path(), one.before()));
                } else if (file.change() == Change.NEW && file.newObject() != null) {
                    after.add(new Renames.Side(prefix + file.path(), new Committed(one.mode(), file.newObject())));
                }
            }
            Map<String, String> renames = Renames.find(before, after, directory, git);
            if (renames.isEmpty()) {
                return looked;
            }
            Set<String> moved = Set.copyOf(renames.values());
            List<Looked> result = new ArrayList<>();
            for (Looked one : looked) {
                String path = prefix + one.file().path();
                if (renames.containsKey(path) && one.file().change() == Change.NEW) {
                    result.add(renamed(one, gone.get(renames.get(path)), objects));
                } else if (!(one.file().change() == Change.DELETED && moved.contains(path))) {
                    result.add(one);
                }
            }
            return result;
        }

        private Looked renamed(Looked now, Looked old, GitObjects objects) throws IOException {
            ChangedFile file = now.file();
            Content content = file.content();
            if (content == Content.TEXT && !file.newObject().equals(old.file().oldObject())) {
                try {
                    content = Contents.compare(old(old.before(), objects),
                            old(new Committed(now.mode(), file.newObject()), objects));
                } catch (NotReadException e) {
                    content = e.why;
                }
            }
            return new Looked(new ChangedFile(file.path(), old.file().path(), Change.RENAMED, false, content,
                    file.size(), executable(old.before(), now.mode()), file.lossy() || old.file().lossy(),
                    old.file().oldObject(), file.newObject()), old.before(), now.mode());
        }
    }
}
