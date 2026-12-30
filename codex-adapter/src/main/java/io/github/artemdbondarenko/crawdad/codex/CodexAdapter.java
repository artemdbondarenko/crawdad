package io.github.artemdbondarenko.crawdad.codex;

import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.PicturesOutcome;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.adapter.SessionBusyException;
import io.github.artemdbondarenko.crawdad.adapter.SessionForkException;
import io.github.artemdbondarenko.crawdad.adapter.SessionGoneException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.codex.AppServer.Reply;
import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The adapter {@code codex}: the owner's own Codex CLI, run as {@code codex app-server} for the whole life of the
 * service ({@code specs/codex-adapter.md}). A session is a thread of Codex, a text is a turn. Codex works in a
 * sandbox that only reads, and every request it makes for approval goes to the owner, so nothing changes without
 * the owner ({@code CODEX-4}, {@code CODEX-5}, {@code CODEX-8}, {@code CODEX-12}). It reports no modes, so the
 * mode the service gives is always the one that means "as before" ({@code ADAPTER-38}).
 */
final class CodexAdapter implements AgentAdapter {

    private static final System.Logger LOG = System.getLogger(CodexAdapter.class.getName());

    /**
     * How long the adapter waits: for an answer to {@code initialize} and {@code account/read} at start
     * ({@code CODEX-3}), for an answer to {@code thread/start}, {@code thread/resume}, {@code thread/fork} and
     * {@code turn/start}, and for any notification about a turn under way ({@code CODEX-11}).
     */
    record Timeouts(Duration start, Duration request, Duration turnSilence, Duration close) {

        /** With the wait for {@code thread/closed} of a change of mode ({@code CODEX-23}). */
        Timeouts(Duration start, Duration request, Duration turnSilence) {
            this(start, request, turnSilence, CLOSE);
        }
    }

    /** How long a change of mode waits for Codex to close the thread: it holds an unloaded thread for 60 s. */
    static final Duration CLOSE = Duration.ofSeconds(90);

    static final Timeouts TIMEOUTS = new Timeouts(Duration.ofSeconds(30), Duration.ofSeconds(30),
            Duration.ofMinutes(5));

    /** The ids of the modes ({@code CODEX-22}). */
    static final String ASK = "ask";
    static final String FOLDER = "folder";

    /** What both modes say about the limits Codex keeps to in every mode ({@code CODEX-22}). */
    private static final String EVERY_MODE = " Reading outside the working folder is open, but the places of device keys,"
            + " ~/.ssh, ~/.aws, ~/.gnupg and ~/.codex/auth.json are closed: push over SSH and sign with GPG yourself."
            + " Rules and MCP servers you set up in Codex CLI can run a command outside these limits. Codex applies"
            + " the MCP servers, hooks and rules of the repository only when you trusted the project in Codex CLI.";

    /** The modes, the safe one first ({@code CODEX-22}, {@code ADAPTER-30}). */
    static final List<Mode> MODES = List.of(
            new Mode(ASK, "Ask before changes", "Codex reads files and runs commands that only read without asking."
                    + " It asks you before it changes a file, runs any other command or uses the network."
                    + EVERY_MODE, EnumSet.of(Mode.Unasked.READ_COMMAND), Mode.Decider.OWNER, Mode.Bound.OS_SANDBOX, true,
                    true),
            new Mode(FOLDER, "Work in the folder", "Codex changes files and runs commands in the working folder"
                    + " without asking, and writes the caches of build tools ~/.m2, ~/.cache, ~/.npm and ~/.gradle. It"
                    + " asks you before a commit, before it uses the network or writes anywhere else, and before it"
                    + " changes .git, .codex, .agents, .aws, AGENTS.md or another file of instructions of the folder."
                    + " Your own tools may later run what Codex wrote into the folder or the caches, such as a git"
                    + " hook outside .git." + EVERY_MODE,
                    EnumSet.of(Mode.Unasked.EDIT, Mode.Unasked.READ_COMMAND, Mode.Unasked.CHANGE_COMMAND,
                            Mode.Unasked.OUTSIDE),
                    Mode.Decider.OWNER, Mode.Bound.OS_SANDBOX, false, true));

    /** Where the threads of the adapter come from, for Codex and the owner's other programs ({@code CODEX-4}). */
    static final String THREAD_SOURCE = "crawdad";

    /** What Codex 0.172.0 answers {@code thread/resume} with when another process writes the thread. */
    private static final String ACTIVE_WRITER = "already has an active writer";

    /** What Codex 0.172.0 answers {@code thread/resume} with when it has no record of the thread. */
    private static final String NO_ROLLOUT = "no rollout found";

    /** What Codex 0.180.0 answers {@code thread/fork} with when the thread is in its archive. */
    private static final String ARCHIVED = "is archived";

    /** Put before the first part of every agent message of a turn but the first ({@code CODEX-6}). */
    static final String BETWEEN_MESSAGES = "\n\n";

    /**
     * Who decides on the requests for approval: the owner, whatever the configuration of Codex or of the repository
     * says ({@code CODEX-5}). With {@code auto_review} Codex would approve by itself and not ask.
     */
    private static final String REVIEWER = "user";
    /**
     * The beginnings of the names of the two permission profiles every thread is given ({@code CODEX-20}); the rest
     * of each name is the random part of this run.
     */
    static final String DEFAULT_PROFILE = "crawdad-default-";
    static final String FOLDER_PROFILE = "crawdad-folder-";
    private static final String UNCONFINED = "Codex does not work under the permission profile that hides the device"
            + " keys; check the configuration and the requirements of Codex CLI";
    /** The owner's secrets in the home folder, which no profile lets a command read ({@code CODEX-20}). */
    static final List<String> SECRETS = List.of(".ssh", ".aws", ".gnupg", ".codex/auth.json");
    /** The caches of build tools in the home folder, which the folder profile lets a command write ({@code CODEX-20}). */
    static final List<String> CACHES = List.of(".m2", ".cache", ".npm", ".gradle");
    /** The files of instructions Codex reads in a folder besides the fallback names of the owner ({@code CODEX-20}). */
    private static final List<String> INSTRUCTIONS = List.of("AGENTS.md", "AGENTS.override.md");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern USER_AGENT = Pattern.compile("[^/\\s]+/([0-9A-Za-z.+-]+)");

    static final String SIGN_IN = "printenv OPENAI_API_KEY | codex login --with-api-key";

    /**
     * Something that happened in the thread a text is waiting on, in the order the server told it, with the turn it
     * is about: empty when Codex did not say. Events of another turn, such as one whose text has already failed, are
     * dropped ({@code CODEX-11}).
     */
    private sealed interface TurnEvent {

        String turnId();

        record Delta(String turnId, String itemId, String text) implements TurnEvent {}

        /** An agent message has ended: nothing of it is held back any longer ({@code CODEX-16}). */
        record MessageEnded(String turnId, String itemId) implements TurnEvent {}

        record Completed(String turnId, String status) implements TurnEvent {}

        /** Any other notification about the turn: Codex is still at work. */
        record Activity(String turnId) implements TurnEvent {}

        /** A command or a change of files of the turn starts or ends ({@code CODEX-14}). */
        record Tool(String turnId, String toolId, AgentEvent.ToolKind kind, String title, AgentEvent.ToolStatus status)
                implements TurnEvent {}

        /** Codex has generated a picture ({@code CODEX-27}); {@code content} and {@code path} may be null. */
        record Generated(String turnId, byte[] content, String path) implements TurnEvent {}

        /** Codex asks the owner ({@code CODEX-8}). */
        record Asked(String turnId, Request request) implements TurnEvent {}

        /** The owner answered a request of the turn ({@code MSG-17}). */
        record Answered(String turnId, String requestId) implements TurnEvent {}

        /** Codex closed a request without the owner's answer ({@code serverRequest/resolved}). */
        record Closed(String turnId, String requestId) implements TurnEvent {}

        /** Codex no longer works under the profile of {@code CODEX-20} ({@code CODEX-21}). */
        record Unconfined() implements TurnEvent {

            @Override
            public String turnId() {
                return "";
            }
        }

        record Ended() implements TurnEvent {

            @Override
            public String turnId() {
                return "";
            }
        }
    }

    /** What a request of Codex is about, and so which options it has ({@code CODEX-12}). */
    private enum RequestKind { COMMAND, FILE_CHANGE, PERMISSIONS }

    private static final List<AgentEvent.Option> CHANGE_OPTIONS = List.of(
            new AgentEvent.Option("accept", "Allow", AgentEvent.OptionKind.ALLOW_ONCE),
            new AgentEvent.Option("acceptForSession", "Allow for this session", AgentEvent.OptionKind.ALLOW_ALWAYS),
            new AgentEvent.Option("decline", "Decline", AgentEvent.OptionKind.REJECT_ONCE),
            new AgentEvent.Option("cancel", "Decline and stop", AgentEvent.OptionKind.REJECT_ONCE));

    private static final List<AgentEvent.Option> PERMISSION_OPTIONS = List.of(
            new AgentEvent.Option("turn", "Allow for this turn", AgentEvent.OptionKind.ALLOW_ONCE),
            new AgentEvent.Option("session", "Allow for this session", AgentEvent.OptionKind.ALLOW_ALWAYS),
            new AgentEvent.Option("decline", "Decline", AgentEvent.OptionKind.REJECT_ONCE));

    /**
     * A request of Codex waiting for the owner: {@code reply} goes back to Codex once completed. {@code rpcId} is the
     * id Codex gave it, which {@code serverRequest/resolved} names.
     */
    private record Request(String requestId, String threadId, JsonNode rpcId, RequestKind kind, JsonNode params,
            AgentEvent.ApprovalRequest event, CompletableFuture<Reply> reply) {}

    /** Requests waiting for the owner, by the request id the owner sees. */
    private final Map<String, Request> requests = new ConcurrentHashMap<>();
    /** A {@code fileChange} item Codex has started, and its thread. */
    private record FileChange(String threadId, JsonNode item) {}

    /** The {@code fileChange} items Codex has started, by item id, for the diff of a request ({@code CODEX-13}). */
    private final Map<String, FileChange> fileChanges = new ConcurrentHashMap<>();

    /** Sessions by id: the thread of Codex, or empty when it has none, for the reason in {@link #noThread}. */
    private final Map<String, Optional<String>> sessions = new ConcurrentHashMap<>();
    /** Why a session has no thread, by session id. */
    private final Map<String, String> noThread = new ConcurrentHashMap<>();
    /** The id Codex gave the turn under way in each thread, once {@code turn/start} has answered. */
    private final Map<String, String> turnIds = new ConcurrentHashMap<>();
    /** Threads whose turn under way the owner has stopped ({@code CODEX-15}). */
    private final Set<String> stopped = ConcurrentHashMap.newKeySet();
    /** Threads to let go once the turn under way has ended: Codex tells the end of it only to those subscribed. */
    private final Set<String> leaving = ConcurrentHashMap.newKeySet();

    /** The turn under way in each thread, by thread id. */
    private final Map<String, BlockingQueue<TurnEvent>> turns = new ConcurrentHashMap<>();
    /** What is known of the turns of each thread, by thread id, until Codex closes it ({@code CODEX-28}). */
    private final Map<String, ThreadTurns> threadTurns = new ConcurrentHashMap<>();
    /** Held while a turn begins and while a fork is asked for, so that Codex gets one of them wholly first. */
    private final Object turnOrFork = new Object();
    /** The profile each open thread was started or resumed under, by thread id ({@code CODEX-21}). */
    private final Map<String, String> threadProfiles = new ConcurrentHashMap<>();
    /** Sessions whose thread was let go to drop their grants: it is resumed before their next turn ({@code CODEX-23}). */
    private final Set<String> released = ConcurrentHashMap.newKeySet();
    /** What waits for {@code thread/closed}, by thread id ({@code CODEX-23}). */
    private final Map<String, CompletableFuture<Void>> closing = new ConcurrentHashMap<>();
    /** Threads whose settings no longer name the profile of {@code CODEX-20}: no turn starts in them. */
    private final Set<String> unconfined = ConcurrentHashMap.newKeySet();
    /** The model of a thread and its provider, as Codex names them ({@code CODEX-26}). */
    private record ThreadModel(String model, String provider) {}

    /** The pictures the next text of a session takes along, by session id ({@code CODEX-25}). */
    private final Map<String, List<Picture>> pictures = new ConcurrentHashMap<>();
    /** The model each open thread works with, by thread id. */
    private final Map<String, ThreadModel> threadModels = new ConcurrentHashMap<>();
    /** Only the models Codex says do not support pictures; any other is taken to support them ({@code CODEX-26}). */
    private final Set<ThreadModel> modelsWithoutPictures = ConcurrentHashMap.newKeySet();
    private final Path workingDirectory;
    /** The places no profile lets a command read: those of device keys, then the owner's secrets. */
    private final List<Path> denied;
    private final Path home;
    private final Timeouts timeouts;
    /** The names of the two profiles of this run, with a random part no file can know in advance ({@code CODEX-20}). */
    private final String defaultProfile;
    private final String folderProfile;
    /** The fallback names of files of instructions the owner's Codex reads, from {@code config/read} at start. */
    private List<String> fallbackNames = List.of();
    /** The markers of the root of a project the owner's Codex looks for, from {@code config/read} at start. */
    private List<String> rootMarkers = List.of();
    /** The version of the running Codex, from {@code initialize} ({@code CODEX-24}). */
    private String codexVersion = "unknown";
    private AppServer server;
    private Thread stopOnExit;

    private CodexAdapter(Path workingDirectory, List<Path> protectedPaths, Path home, Timeouts timeouts) {
        this.workingDirectory = workingDirectory;
        this.home = home;
        this.denied = Stream.concat(protectedPaths.stream(), SECRETS.stream().map(home::resolve)).toList();
        this.timeouts = timeouts;
        String random = HexFormat.of().formatHex(bytes(8));
        this.defaultProfile = DEFAULT_PROFILE + random;
        this.folderProfile = FOLDER_PROFILE + random;
    }

    private static byte[] bytes(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /**
     * Starts {@code command}, which runs {@code codex app-server}, in {@code processDirectory}, a folder of its own
     * outside the working folder, for threads in {@code workingDirectory}, and checks that Codex answers and is signed
     * in, each answer within {@code timeouts.start()} ({@code CODEX-2}, {@code CODEX-3}). The process stops when the
     * service does.
     *
     * @throws AdapterStartException with a line that says what is wrong and what fixes it
     */
    static CodexAdapter start(List<String> command, Path processDirectory, Path workingDirectory, Timeouts timeouts)
            throws AdapterStartException {
        return start(command, processDirectory, workingDirectory, List.of(), timeouts);
    }

    /**
     * As {@link #start(List, Path, Path, Timeouts)}; every thread forbids reading {@code protectedPaths} and the
     * owner's secrets in the home folder of the service ({@code CODEX-20}).
     */
    static CodexAdapter start(List<String> command, Path processDirectory, Path workingDirectory,
            List<Path> protectedPaths, Timeouts timeouts) throws AdapterStartException {
        return start(command, processDirectory, workingDirectory, protectedPaths,
                Path.of(System.getProperty("user.home")), timeouts);
    }

    /** As {@link #start(List, Path, Path, List, Timeouts)}, with {@code home} for the home folder of the owner. */
    static CodexAdapter start(List<String> command, Path processDirectory, Path workingDirectory,
            List<Path> protectedPaths, Path home, Timeouts timeouts) throws AdapterStartException {
        Duration timeout = timeouts.start();
        CodexAdapter adapter = new CodexAdapter(workingDirectory, protectedPaths, home, timeouts);
        AppServer server;
        try {
            server = AppServer.start(command, processDirectory, adapter::requested, adapter::notified,
                    adapter::ended);
        } catch (IOException e) {
            throw new AdapterStartException("Codex CLI could not be started as " + String.join(" ", command) + ": "
                    + e.getMessage() + "; check that codex app-server runs", e);
        }
        adapter.server = server;
        try {
            ObjectNode clientInfo = AppServer.JSON.createObjectNode().put("name", "crawdad").put("title", "Crawdad")
                    .put("version", version());
            ObjectNode initialize = AppServer.JSON.createObjectNode();
            initialize.set("clientInfo", clientInfo);
            JsonNode initialized = await(server.request("initialize", initialize), timeout, "initialize");
            adapter.codexVersion = codexVersion(initialized.path("userAgent").asString(""));
            server.notify("initialized");
            JsonNode account = await(server.request("account/read", AppServer.JSON.createObjectNode()), timeout,
                    "account/read");
            if (!account.path("account").isObject()) {
                throw new AdapterStartException("Codex CLI is not signed in; sign in with an API key: " + SIGN_IN);
            }
            JsonNode config = await(server.request("config/read", AppServer.JSON.createObjectNode()), timeout,
                    "config/read");
            List<String> names = new ArrayList<>();
            config.path("config").path("project_doc_fallback_filenames").forEach(name -> {
                // A name, not a path: a file of the working folder itself.
                String value = name.asString("");
                if (!value.isEmpty() && !value.contains("/") && !value.equals(".") && !value.equals("..")) {
                    names.add(value);
                }
            });
            adapter.fallbackNames = List.copyOf(names);
            List<String> markers = new ArrayList<>();
            config.path("config").path("project_root_markers").forEach(marker -> {
                String value = marker.asString("");
                if (!value.isEmpty() && !value.contains("/") && !value.equals(".") && !value.equals("..")) {
                    markers.add(value);
                }
            });
            adapter.rootMarkers = List.copyOf(markers);
        } catch (AdapterStartException e) {
            server.close();
            throw e;
        }
        adapter.stopOnExit = Thread.ofPlatform().unstarted(server::close);
        Runtime.getRuntime().addShutdownHook(adapter.stopOnExit);
        return adapter;
    }

    private static JsonNode await(CompletableFuture<JsonNode> answer, Duration timeout, String method)
            throws AdapterStartException {
        try {
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new AdapterStartException("Codex CLI did not answer " + method + " within " + timeout.toSeconds()
                    + " seconds; check that codex app-server runs");
        } catch (ExecutionException e) {
            String why = e.getCause() instanceof AppServer.EndedException ? "stopped before it answered " + method
                    : e.getCause().getMessage();
            throw new AdapterStartException("Codex CLI " + why + "; check that codex app-server runs and update"
                    + " Codex CLI if it is old", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AdapterStartException("Interrupted while Codex CLI started", e);
        }
    }

    /**
     * The version in the {@code userAgent} Codex answers {@code initialize} with, such as {@code 0.180.0} in
     * {@code crawdad/0.180.0 (Ubuntu 26.10.0; x86_64) …}; {@code unknown} when it says none.
     */
    static String codexVersion(String userAgent) {
        Matcher version = USER_AGENT.matcher(userAgent);
        return version.lookingAt() ? version.group(1) : "unknown";
    }

    private static String version() {
        return Objects.requireNonNullElse(CodexAdapter.class.getPackage().getImplementationVersion(), "dev");
    }

    /**
     * A request of Codex: one for approval goes to the owner through the turn it belongs to, and is answered when the
     * owner answers; the older ones are denied and the rest get an error at once ({@code CODEX-8}). A request for
     * approval that no text waits on is declined: there is nobody to ask.
     */
    private CompletableFuture<Reply> requested(JsonNode request) {
        RequestKind kind = switch (request.path("method").asString("")) {
            case "item/commandExecution/requestApproval" -> RequestKind.COMMAND;
            case "item/fileChange/requestApproval" -> RequestKind.FILE_CHANGE;
            case "item/permissions/requestApproval" -> RequestKind.PERMISSIONS;
            default -> null;
        };
        JsonNode params = request.path("params");
        String threadId = params.path("threadId").asString("");
        BlockingQueue<TurnEvent> turn = turns.get(threadId);
        if (kind == null || turn == null) {
            return CompletableFuture.completedFuture(refuse(request));
        }
        String requestId = UUID.randomUUID().toString();
        Request asked = new Request(requestId, threadId, request.get("id"), kind, params,
                approvalRequest(requestId, kind, params), new CompletableFuture<>());
        requests.put(requestId, asked);
        turn.add(new TurnEvent.Asked(params.path("turnId").asString(""), asked));
        return asked.reply();
    }

    /** The request as the owner sees it ({@code CODEX-12}, {@code CODEX-13}); the message id is filled in later. */
    private AgentEvent.ApprovalRequest approvalRequest(String requestId, RequestKind kind, JsonNode params) {
        String itemId = params.path("itemId").asString("");
        String toolId = itemId.isEmpty() ? null : itemId;
        StringBuilder details = new StringBuilder();
        String title;
        AgentEvent.ToolKind toolKind;
        switch (kind) {
            case COMMAND -> {
                toolKind = AgentEvent.ToolKind.EXECUTE;
                String command = params.path("command").asString("");
                JsonNode network = params.path("networkApprovalContext");
                if (network.isObject()) {
                    // Not the command itself but the host it reaches is what Codex asks about.
                    String host = network.path("host").asString("") + " (" + network.path("protocol").asString("")
                            + ")";
                    title = "Allow network access to " + host;
                    line(details, "Network", host);
                } else if (params.path("kind").asString("").equals("writeStdin")) {
                    title = "Send input to a running command" + (command.isEmpty() ? "" : ": " + command);
                } else {
                    title = command.isEmpty() ? "Run a command" : "Run " + command;
                }
                line(details, "Command", command);
                line(details, "Folder", params.path("cwd").asString(""));
                line(details, "Reason", params.path("reason").asString(""));
            }
            case FILE_CHANGE -> {
                toolKind = AgentEvent.ToolKind.EDIT;
                JsonNode changes = fileChanges.containsKey(itemId)
                        ? fileChanges.get(itemId).item().path("changes") : AppServer.JSON.createArrayNode();
                List<String> paths = new ArrayList<>();
                changes.forEach(change -> paths.add(change.path("path").asString("")));
                title = paths.isEmpty() ? "Change files" : "Change " + String.join(", ", paths);
                line(details, "Reason", params.path("reason").asString(""));
                line(details, "Also allows writing for the rest of the session in",
                        params.path("grantRoot").asString(""));
                if (paths.isEmpty()) {
                    line(details, "Changes", "Codex did not show them");
                }
                for (JsonNode change : changes) {
                    String type = change.path("kind").path("type").asString("");
                    String moveTo = change.path("kind").path("move_path").asString("");
                    details.append(details.isEmpty() ? "" : "\n").append(change.path("path").asString(""))
                            .append(type.isEmpty() ? "" : " (" + type + (moveTo.isEmpty() ? "" : " to " + moveTo) + ")")
                            .append('\n').append(change.path("diff").asString(""));
                }
            }
            case PERMISSIONS -> {
                toolKind = AgentEvent.ToolKind.OTHER;
                title = "Allow more permissions";
                JsonNode permissions = params.path("permissions");
                JsonNode fileSystem = permissions.path("fileSystem");
                line(details, "Folder", params.path("cwd").asString(""));
                line(details, "Reason", params.path("reason").asString(""));
                line(details, "Read", joined(fileSystem.path("read")));
                line(details, "Write", joined(fileSystem.path("write")));
                if (fileSystem.path("entries").isArray() && !fileSystem.path("entries").isEmpty()) {
                    line(details, "File system", fileSystem.path("entries").toString());
                }
                if (permissions.path("network").path("enabled").asBoolean(false)) {
                    line(details, "Network", "access to the network");
                }
            }
            default -> throw new IllegalStateException();
        }
        return new AgentEvent.ApprovalRequest("pending", requestId, toolId, toolKind, title, details.toString(),
                kind == RequestKind.PERMISSIONS ? PERMISSION_OPTIONS : CHANGE_OPTIONS);
    }

    private static void line(StringBuilder details, String name, String value) {
        if (!value.isEmpty()) {
            details.append(details.isEmpty() ? "" : "\n").append(name).append(": ").append(value);
        }
    }

    private static String joined(JsonNode values) {
        List<String> all = new ArrayList<>();
        values.forEach(value -> all.add(value.asString("")));
        return String.join(", ", all);
    }

    /** What Codex gets for the owner's choice ({@code CODEX-12}); null for an option the request does not have. */
    private static Reply replyFor(Request request, String optionId) {
        ObjectNode result = AppServer.JSON.createObjectNode();
        if (request.kind() != RequestKind.PERMISSIONS) {
            if (CHANGE_OPTIONS.stream().noneMatch(option -> option.id().equals(optionId))) {
                return null;
            }
            return new Reply.Result(result.put("decision", optionId));
        }
        switch (optionId) {
            case "turn", "session" -> {
                // The permissions asked for, without the parts Codex left empty.
                ObjectNode granted = result.putObject("permissions");
                request.params().path("permissions").properties().forEach(entry -> {
                    if (!entry.getValue().isNull()) {
                        granted.set(entry.getKey(), entry.getValue());
                    }
                });
                result.put("scope", optionId);
            }
            case "decline" -> result.putObject("permissions");
            default -> {
                return null;
            }
        }
        return new Reply.Result(result);
    }

    /**
     * Declines every older request of Codex for approval, and answers every other request with an error: the adapter
     * approves nothing by itself ({@code CODEX-8}).
     */
    static Reply refuse(JsonNode request) {
        String method = request.path("method").asString("");
        return switch (method) {
            case "item/commandExecution/requestApproval", "item/fileChange/requestApproval" ->
                    new Reply.Result(AppServer.JSON.createObjectNode().put("decision", "decline"));
            case "item/permissions/requestApproval" -> {
                ObjectNode none = AppServer.JSON.createObjectNode();
                none.putObject("permissions");
                yield new Reply.Result(none);
            }
            case "execCommandApproval", "applyPatchApproval" ->
                    new Reply.Result(AppServer.JSON.createObjectNode().put("decision", "denied"));
            default -> new Reply.Error(AppServer.METHOD_NOT_FOUND, "Crawdad does not support " + method);
        };
    }

    /** Hands the parts of an answer and the end of a turn to the text that waits for them; ignores the rest. */
    private void notified(JsonNode notification) {
        JsonNode params = notification.path("params");
        String method = notification.path("method").asString("");
        if (method.equals("item/started") && params.path("item").path("type").asString("").equals("fileChange")) {
            // Kept before the request about it comes (CODEX-13); dropped with the turn.
            fileChanges.put(params.path("item").path("id").asString(""),
                    new FileChange(params.path("threadId").asString(""), params.path("item")));
        }
        if (method.equals("thread/settings/updated")) {
            JsonNode settings = params.path("threadSettings");
            String model = settings.path("model").asString("");
            if (!model.isEmpty()) {
                threadModels.computeIfPresent(params.path("threadId").asString(""), (id, before) ->
                        new ThreadModel(model, settings.path("modelProvider").asString(before.provider())));
            }
        }
        if (method.equals("thread/settings/updated") && !params.path("threadSettings")
                .path("activePermissionProfile").path("id").asString("")
                .equals(threadProfiles.getOrDefault(params.path("threadId").asString(""), defaultProfile))) {
            // The thread has left the profile that hides the device keys (CODEX-21).
            unconfined.add(params.path("threadId").asString(""));
            BlockingQueue<TurnEvent> under = turns.get(params.path("threadId").asString(""));
            if (under != null) {
                under.add(new TurnEvent.Unconfined());
            }
            return;
        }
        if (method.equals("thread/closed")) {
            // With the thread unloaded, no turn is under way.
            threadTurns.remove(params.path("threadId").asString(""));
            CompletableFuture<Void> closed = closing.get(params.path("threadId").asString(""));
            if (closed != null) {
                closed.complete(null);
            }
        }
        if (method.equals("turn/started")) {
            // Also a turn nobody here asked for: Codex goes on with a goal by itself.
            turnsOf(params.path("threadId").asString("")).started(params.path("turn").path("id").asString(""));
        }
        if (method.equals("turn/completed")) {
            turnsOf(params.path("threadId").asString("")).ended(params.path("turn").path("id").asString(""));
        }
        BlockingQueue<TurnEvent> turn = turns.get(params.path("threadId").asString(""));
        if (turn == null) {
            return;
        }
        String turnId = params.path("turnId").asString("");
        switch (method) {
            case "item/started", "item/completed" -> {
                JsonNode item = params.path("item");
                if (method.equals("item/completed") && item.path("type").asString("").equals("agentMessage")) {
                    turn.add(new TurnEvent.MessageEnded(turnId, item.path("id").asString("")));
                    return;
                }
                if (method.equals("item/completed") && item.path("type").asString("").equals("imageGeneration")
                        && !item.hasNonNull("failure")) {
                    String path = item.path("savedPath").asString("");
                    turn.add(new TurnEvent.Generated(turnId, decoded(item.path("result").asString("")),
                            path.startsWith("/") ? path : null));
                    return;
                }
                TurnEvent.Tool tool = tool(turnId, item, method.equals("item/started"));
                // Any other item is not a tool call (CODEX-14), but Codex is at work on the turn (CODEX-11).
                turn.add(tool != null ? tool : new TurnEvent.Activity(turnId));
            }
            case "serverRequest/resolved" -> {
                JsonNode rpcId = params.path("requestId");
                String threadId = params.path("threadId").asString("");
                requests.values().stream()
                        .filter(request -> request.threadId().equals(threadId) && request.rpcId().equals(rpcId))
                        .findFirst()
                        .ifPresent(request -> {
                            // Still waiting here: Codex closed it without the owner (MSG-19).
                            if (requests.remove(request.requestId(), request)) {
                                turn.add(new TurnEvent.Closed("", request.requestId()));
                            }
                        });
            }
            case "item/agentMessage/delta" -> turn.add(new TurnEvent.Delta(params.path("turnId").asString(""),
                    params.path("itemId").asString(""), params.path("delta").asString("")));
            case "turn/completed" -> turn.add(new TurnEvent.Completed(params.path("turn").path("id").asString(""),
                    params.path("turn").path("status").asString("")));
            // Nothing of it reaches the answer (CODEX-9), but Codex is at work on the turn (CODEX-11).
            default -> turn.add(new TurnEvent.Activity(params.path("turnId").asString("")));
        }
    }

    /** The content of a picture; null when there is none, or it is not base64. */
    private static byte[] decoded(String base64) {
        try {
            return base64.isEmpty() ? null : Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The tool call an item of Codex is, or null: a command is {@code execute} titled by the command, a change of
     * files is {@code edit} titled by its paths; a completed item tells how it ended ({@code CODEX-14}).
     */
    private static TurnEvent.Tool tool(String turnId, JsonNode item, boolean started) {
        String id = item.path("id").asString("");
        if (id.isEmpty()) {
            return null;
        }
        AgentEvent.ToolKind kind;
        String title;
        switch (item.path("type").asString("")) {
            case "commandExecution" -> {
                kind = AgentEvent.ToolKind.EXECUTE;
                title = item.path("command").asString("");
            }
            case "fileChange" -> {
                kind = AgentEvent.ToolKind.EDIT;
                List<String> paths = new ArrayList<>();
                item.path("changes").forEach(change -> paths.add(change.path("path").asString("")));
                title = String.join(", ", paths);
            }
            default -> {
                return null;
            }
        }
        AgentEvent.ToolStatus status;
        if (started) {
            status = AgentEvent.ToolStatus.RUNNING;
        } else {
            status = switch (item.path("status").asString("")) {
                case "completed" -> AgentEvent.ToolStatus.DONE;
                case "failed" -> AgentEvent.ToolStatus.FAILED;
                case "declined" -> AgentEvent.ToolStatus.DECLINED;
                default -> null;
            };
            if (status == null) {
                return null;
            }
        }
        return new TurnEvent.Tool(turnId, id, kind, title, status);
    }

    /** The process has ended: every turn under way fails, and so does every later text ({@code CODEX-7}). */
    private void ended() {
        turns.values().forEach(turn -> turn.add(new TurnEvent.Ended()));
    }

    /**
     * Starts a thread of Codex in the working folder, read-only, asking the owner before anything else, kept by Codex
     * so that it can be resumed by its id, the external id of the session ({@code CODEX-4}). When it cannot be
     * started, or Codex says that somebody else than the owner decides on its requests ({@code CODEX-5}), the session
     * still gets an id but no external id, and its texts fail.
     */
    @Override
    public SessionStart startSession(String modeId) {
        String sessionId = UUID.randomUUID().toString();
        Optional<String> thread;
        try {
            String profile = profile(modeId);
            thread = open(sessionId, "thread/start", server.request("thread/start", newThread(profile)), profile);
        } catch (SessionBusyException | SessionGoneException e) {
            throw new IllegalStateException("A new thread is never busy or gone", e);
        }
        return thread.map(id -> SessionStart.resumable(sessionId, id))
                .orElseGet(() -> SessionStart.withoutExternalId(sessionId));
    }

    /** Codex can fork a thread ({@code CODEX-28}). */
    @Override
    public boolean canForkSessions() {
        return true;
    }

    /**
     * Starts a thread that is a fork of the thread {@code externalId}, with the settings of a new one
     * ({@code CODEX-28}). A fork that comes too late is let go of.
     */
    @Override
    public SessionStart forkSession(String externalId, String modeId) throws SessionForkException {
        if (externalId == null || externalId.isEmpty()) {
            throw new IllegalArgumentException("No thread to fork");
        }
        String sessionId = UUID.randomUUID().toString();
        String profile = profile(modeId);
        AtomicBoolean waiting = new AtomicBoolean(true);
        ObjectNode archived = AppServer.JSON.createObjectNode().put("threadId", externalId);
        CompletableFuture<JsonNode> forked = fork(externalId, profile).exceptionallyCompose(failure ->
                waiting.get() && String.valueOf(failure.getMessage()).contains(ARCHIVED)
                        ? server.request("thread/unarchive", archived).thenCompose(out -> waiting.get()
                                ? fork(externalId, profile) : CompletableFuture.failedFuture(failure))
                        : CompletableFuture.failedFuture(failure));
        Optional<String> thread;
        try {
            thread = open(sessionId, "thread/fork", forked, profile);
        } catch (SessionBusyException | SessionGoneException e) {
            throw new IllegalStateException("Only a resumed thread is busy or gone", e);
        } finally {
            waiting.set(false);
        }
        if (thread.isEmpty()) {
            sessions.remove(sessionId);
            throw new SessionForkException(noThread.remove(sessionId));
        }
        return SessionStart.resumable(sessionId, thread.get());
    }

    /** Asks for a fork up to the last turn that has ended; fails without asking when there is none. */
    private CompletableFuture<JsonNode> fork(String threadId, String profile) {
        ObjectNode params = newThread(profile).put("threadId", threadId);
        synchronized (turnOrFork) {
            ThreadTurns known = turnsOf(threadId);
            String ended = known.lastEnded();
            if (ended != null) {
                // Also when no turn is known to be under way: Codex may just have started one by itself.
                params.put("lastTurnId", ended);
            } else if (known.underWay()) {
                return CompletableFuture.failedFuture(new IllegalStateException("No turn has ended"));
            }
            return server.request("thread/fork", params);
        }
    }

    /**
     * Resumes the thread {@code externalId} with the folder, the sandbox and the policy of this run, never those kept
     * with the thread ({@code CODEX-17}). A thread another program writes to is busy, one Codex has no record of is
     * gone ({@code CODEX-18}); in neither case is a session started. On any other failure, or no answer in time, the
     * session gets an id and its texts fail. No other method looks for a thread ({@code ADAPTER-25}).
     */
    @Override
    public String resumeSession(String externalId, String modeId) throws SessionBusyException, SessionGoneException {
        if (externalId == null || externalId.isEmpty()) {
            throw new IllegalArgumentException("No thread to resume");
        }
        String sessionId = UUID.randomUUID().toString();
        String profile = profile(modeId);
        open(sessionId, "thread/resume", resume(externalId, profile), profile);
        return sessionId;
    }

    /** The modes of Codex ({@code CODEX-22}). */
    @Override
    public List<Mode> modes() {
        return MODES;
    }

    /** The profile of the mode {@code modeId}; any id but that of the folder is the safe one. */
    private String profile(String modeId) {
        return FOLDER.equals(modeId) ? folderProfile : defaultProfile;
    }

    /**
     * Lets go of the thread of the session and waits until Codex has closed it, so that it forgets what the owner
     * allowed for the session; the next text resumes it under the profile of its mode ({@code CODEX-23},
     * {@code ADAPTER-36}).
     *
     * @throws IllegalStateException when Codex does not close the thread in time; the next text tries again
     */
    @Override
    public void dropSessionGrants(String sessionId) {
        Optional<String> thread = sessions.get(sessionId);
        if (thread == null) {
            throw new IllegalArgumentException("Unknown session: " + sessionId);
        }
        if (thread.isEmpty() || released.contains(sessionId)) {
            return;
        }
        String threadId = thread.get();
        CompletableFuture<Void> closed = new CompletableFuture<>();
        closing.put(threadId, closed);
        try {
            server.request("thread/unsubscribe", AppServer.JSON.createObjectNode().put("threadId", threadId))
                    .get(timeouts.request().toMillis(), TimeUnit.MILLISECONDS);
            closed.get(timeouts.close().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("Codex did not close the thread of this session within "
                    + timeouts.close().toSeconds() + " seconds; the next text tries again");
        } catch (ExecutionException e) {
            throw new IllegalStateException("Codex could not let go of the thread of this session: "
                    + e.getCause().getMessage(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while Codex closed the thread of this session", e);
        } finally {
            closing.remove(threadId, closed);
        }
        threadProfiles.remove(threadId);
        released.add(sessionId);
    }

    /**
     * Resumes the thread of the session under {@code profile} before a turn, when it was let go or works under the
     * profile of another mode ({@code CODEX-21}, {@code CODEX-23}).
     *
     * @throws IllegalStateException when it cannot: it is busy, gone, or does not work under {@code profile}
     */
    private String reopen(String sessionId, String threadId, String profile) {
        Optional<String> thread;
        try {
            thread = open(sessionId, "thread/resume", resume(threadId, profile), profile);
        } catch (SessionBusyException | SessionGoneException e) {
            // The session keeps its mode; the next text tries again (CODEX-18).
            throw new IllegalStateException(e.getMessage(), e);
        }
        if (thread.isEmpty()) {
            throw new IllegalStateException(noThread.getOrDefault(sessionId, "The session has ended"));
        }
        released.remove(sessionId);
        return thread.get();
    }

    /**
     * What every thread is started, resumed or forked with, from this run: the permission profiles, not a sandbox, for
     * Codex takes only one of them, with {@code profile}, that of the mode of its chat, as the profile of the thread
     * ({@code CODEX-4}, {@code CODEX-17}, {@code CODEX-20}).
     */
    private ObjectNode settings(String profile) {
        ObjectNode settings = AppServer.JSON.createObjectNode().put("cwd", workingDirectory.toString())
                .put("approvalPolicy", "on-request").put("approvalsReviewer", REVIEWER);
        ObjectNode config = settings.putObject("config").put("default_permissions", profile);
        ObjectNode profiles = config.putObject("permissions");
        ObjectNode safe = profiles.putObject(defaultProfile).put("extends", ":read-only").putObject("filesystem");
        denied.forEach(place -> safe.put(place.toString(), "deny"));
        ObjectNode folder = profiles.putObject(folderProfile).put("extends", ":workspace").putObject("filesystem");
        denied.forEach(place -> folder.put(place.toString(), "deny"));
        folder.put(":slash_tmp", "read").put(":tmpdir", "read");
        Stream.concat(INSTRUCTIONS.stream(), fallbackNames.stream()).distinct()
                .forEach(name -> folder.put(workingDirectory.resolve(name).toString(), "read"));
        CACHES.forEach(cache -> folder.put(home.resolve(cache).toString(), "write"));
        return settings;
    }

    private ObjectNode newThread(String profile) {
        return settings(profile).put("threadSource", THREAD_SOURCE);
    }

    private CompletableFuture<JsonNode> resume(String threadId, String profile) {
        // At once, so that a turn that ends right after the answer is seen to end after it.
        return server.request("thread/resume", settings(profile).put("threadId", threadId), (opened, failure) -> {
            if (failure == null) {
                turnsOf(threadId).listed(opened.path("thread").path("turns"));
            }
        });
    }

    /**
     * Waits for {@code answer}, that of Codex to {@code method}, and records the thread it opened for the session; when
     * there is none, records why, so that the texts of the session fail with it.
     */
    private Optional<String> open(String sessionId, String method, CompletableFuture<JsonNode> answer, String expected)
            throws SessionBusyException, SessionGoneException {
        boolean resume = method.equals("thread/resume");
        Optional<String> thread = Optional.empty();
        ThreadModel model = new ThreadModel("", "");
        String why = switch (method) {
            case "thread/resume" -> "Codex could not resume the thread of this session";
            case "thread/fork" -> "Codex could not fork the thread of this session";
            default -> "Codex could not start a thread for this session";
        };
        try {
            JsonNode opened = answer.get(timeouts.request().toMillis(), TimeUnit.MILLISECONDS);
            thread = Optional.of(opened.path("thread").path("id").asString("")).filter(id -> !id.isEmpty());
            model = new ThreadModel(opened.path("model").asString(""), opened.path("modelProvider").asString(""));
            String reviewer = opened.path("approvalsReviewer").asString("");
            String profile = opened.path("activePermissionProfile").path("id").asString("");
            if (thread.isPresent() && !profile.equals(expected)) {
                // Codex works under another sandbox, which may read the device keys (CODEX-21).
                server.request("thread/unsubscribe", AppServer.JSON.createObjectNode().put("threadId", thread.get()));
                thread = Optional.empty();
                why = UNCONFINED;
            } else if (thread.isPresent() && !reviewer.equals(REVIEWER)) {
                // Requirements of an administrator can overrule what the adapter asked for.
                server.request("thread/unsubscribe", AppServer.JSON.createObjectNode().put("threadId", thread.get()));
                thread = Optional.empty();
                why = "Codex would not leave its requests for approval to the owner: approvalsReviewer is "
                        + (reviewer.isEmpty() ? "missing" : reviewer) + "; check the requirements of Codex CLI";
            }
        } catch (ExecutionException e) {
            String error = String.valueOf(e.getCause().getMessage());
            // The messages leave the thread id out: it is the adapter's own (ADAPTER-29).
            if (resume && error.contains(ACTIVE_WRITER)) {
                throw new SessionBusyException("Codex CLI has the thread of this session open elsewhere");
            }
            if (resume && error.contains(NO_ROLLOUT)) {
                throw new SessionGoneException("Codex CLI has no record of the thread of this session");
            }
        } catch (TimeoutException e) {
            // The session has no thread; its texts fail.
            letGoOfLate(method, answer);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            letGoOfLate(method, answer);
        }
        if (thread.isEmpty()) {
            noThread.put(sessionId, why);
        } else {
            threadProfiles.put(thread.get(), expected);
            threadModels.put(thread.get(), model);
            findModelsWithoutPictures(model.provider(), null);
        }
        sessions.put(sessionId, thread);
        return thread;
    }

    /** A fork nobody waits for any more is no thread of a session: Codex is told so once it comes. */
    private void letGoOfLate(String method, CompletableFuture<JsonNode> answer) {
        if (method.equals("thread/fork")) {
            answer.thenAccept(late -> unsubscribe(late.path("thread").path("id").asString("")));
        }
    }

    private ThreadTurns turnsOf(String threadId) {
        return threadTurns.computeIfAbsent(threadId, id -> new ThreadTurns());
    }

    /**
     * What Codex has said of the turns of one thread. A turn whose text has failed or was stopped here is under way
     * until Codex says that it has ended. Guarded by itself.
     */
    private static final class ThreadTurns {
        private String lastEnded;
        private final Set<String> underWay = new HashSet<>();
        /** How many turns Codex was asked for and has not answered about. */
        private int asked;

        synchronized void ask() {
            asked++;
        }

        /** Codex has answered: with the turn, or null when it refused it. */
        synchronized void answered(String turnId) {
            asked--;
            if (turnId != null) {
                started(turnId);
            }
        }

        synchronized void started(String turnId) {
            if (!turnId.equals(lastEnded)) {
                underWay.add(turnId);
            }
        }

        synchronized void ended(String turnId) {
            lastEnded = turnId;
            underWay.remove(turnId);
        }

        /** The turns as Codex lists them when it opens the thread; it may leave them out. */
        synchronized void listed(JsonNode turns) {
            if (!turns.isEmpty()) {
                underWay.clear();
            }
            for (JsonNode turn : turns) {
                if (turn.path("status").asString("").equals("inProgress")) {
                    underWay.add(turn.path("id").asString(""));
                } else {
                    lastEnded = turn.path("id").asString("");
                }
            }
        }

        synchronized boolean underWay() {
            return asked > 0 || !underWay.isEmpty();
        }

        /** The last turn that has ended, in whatever way, or null. */
        synchronized String lastEnded() {
            return lastEnded;
        }
    }

    /**
     * Asks Codex for its models and remembers those that do not support pictures ({@code CODEX-26}). Nothing waits for the
     * answer; without one, every model is taken to support them until the next thread is opened.
     */
    private void findModelsWithoutPictures(String provider, String cursor) {
        ObjectNode params = AppServer.JSON.createObjectNode().put("includeHidden", true);
        if (!provider.isEmpty()) {
            params.put("modelProvider", provider);
        }
        if (cursor != null) {
            params.put("cursor", cursor);
        }
        server.request("model/list", params).orTimeout(timeouts.request().toMillis(), TimeUnit.MILLISECONDS)
                .whenComplete((page, failure) -> {
                    if (failure != null) {
                        if (!(failure instanceof AppServer.EndedException)) {
                            LOG.log(System.Logger.Level.WARNING, "Codex did not list its models, so pictures are sent to"
                                    + " any of them: {0}", failure instanceof TimeoutException ? "no answer in time"
                                    : failure.getMessage());
                        }
                        return;
                    }
                    page.path("data").forEach(listed -> {
                        ThreadModel model = new ThreadModel(listed.path("model").asString(""), provider);
                        if (withoutPictures(listed.path("inputModalities"))) {
                            modelsWithoutPictures.add(model);
                        } else {
                            modelsWithoutPictures.remove(model);
                        }
                    });
                    String next = page.path("nextCursor").asString("");
                    if (!next.isEmpty() && !next.equals(cursor)) {
                        findModelsWithoutPictures(provider, next);
                    }
                });
    }

    /** Whether a model says what it accepts and pictures are not among it. */
    private static boolean withoutPictures(JsonNode modalities) {
        if (!modalities.isArray()) {
            return false;
        }
        for (JsonNode modality : modalities) {
            if (modality.asString("").equals("image")) {
                return false;
            }
        }
        return true;
    }

    /**
     * Keeps the pictures for the next text of the session, unless Codex has said that the model of its thread does not
     * support them ({@code CODEX-25}, {@code CODEX-26}). It waits for nothing.
     */
    @Override
    public PicturesOutcome givePictures(String sessionId, List<Picture> pictures) {
        Optional<String> thread = sessions.get(sessionId);
        if (thread == null) {
            throw new IllegalArgumentException("Unknown session: " + sessionId);
        }
        this.pictures.remove(sessionId);
        if (thread.map(threadModels::get).filter(modelsWithoutPictures::contains).isPresent()) {
            return PicturesOutcome.NOT_SUPPORTED;
        }
        if (!pictures.isEmpty()) {
            this.pictures.put(sessionId, List.copyOf(pictures));
        }
        return PicturesOutcome.TAKEN;
    }

    /** The input of a turn: the text, unless it is empty, then the pictures in their order ({@code CODEX-25}). */
    private static void input(ArrayNode input, String text, List<Picture> pictures) {
        if (!text.isEmpty()) {
            input.addObject().put("type", "text").put("text", text);
        }
        for (Picture picture : pictures) {
            input.addObject().put("type", "image").put("url", "data:" + picture.type() + ";base64,"
                    + Base64.getEncoder().encodeToString(picture.content()));
        }
    }

    /**
     * Sends {@code text} as a turn, with the pictures given for it, and gives the answer to {@code listener} as Codex
     * writes it, until the turn completes ({@code CODEX-6}, {@code CODEX-25}).
     *
     * @throws IllegalArgumentException if the session is unknown or the text is empty and there are no pictures for it
     * @throws IllegalStateException    when Codex fails to answer ({@code CODEX-7}): the turn fails, the process has
     *                                  ended, or the session has no thread
     */
    @Override
    public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
        Optional<String> thread = sessions.get(sessionId);
        if (thread == null) {
            throw new IllegalArgumentException("Unknown session: " + sessionId);
        }
        List<Picture> taken = Objects.requireNonNullElse(pictures.remove(sessionId), List.of());
        if (text == null || text.isEmpty() && taken.isEmpty()) {
            throw new IllegalArgumentException("The message is empty");
        }
        if (!server.alive()) {
            throw new IllegalStateException("Codex CLI has stopped; restart the service");
        }
        if (thread.isEmpty()) {
            throw new IllegalStateException(noThread.getOrDefault(sessionId, "The session has ended"));
        }
        if (unconfined.contains(thread.get())) {
            throw new IllegalStateException(UNCONFINED);
        }
        String profile = profile(modeId);
        String threadId = released.contains(sessionId) || !profile.equals(threadProfiles.get(thread.get()))
                ? reopen(sessionId, thread.get(), profile) : thread.get();
        BlockingQueue<TurnEvent> turn = new LinkedBlockingQueue<>();
        if (turns.putIfAbsent(threadId, turn) != null) {
            throw new IllegalStateException("A turn is already under way in this session");
        }
        try {
            if (!server.alive()) {
                // It stopped after the check above; the turn is not started.
                throw new IllegalStateException("Codex CLI has stopped; restart the service");
            }
            // The folder, the sandbox and who decides come from this run, never from the thread (CODEX-17).
            ObjectNode params = AppServer.JSON.createObjectNode().put("threadId", threadId)
                    .put("cwd", workingDirectory.toString()).put("approvalPolicy", "on-request")
                    .put("approvalsReviewer", REVIEWER);
            // No sandboxPolicy: Codex would drop the profile of the thread for it (CODEX-17).
            input(params.putArray("input"), text, taken);
            String turnId;
            CompletableFuture<JsonNode> accepted;
            synchronized (turnOrFork) {
                ThreadTurns known = turnsOf(threadId);
                known.ask();
                accepted = server.request("turn/start", params, (started, failure) -> known.answered(
                        failure == null ? started.path("turn").path("id").asString("") : null));
            }
            try {
                turnId = accepted.get(timeouts.request().toMillis(), TimeUnit.MILLISECONDS).path("turn").path("id").asString("");
            } catch (ExecutionException e) {
                if (String.valueOf(e.getCause().getMessage()).contains(";base64,")) {
                    // Without the cause: the service writes it to its log, and it repeats a picture (ADAPTER-54).
                    throw new IllegalStateException("Codex did not start the turn: it refused a picture");
                }
                throw new IllegalStateException("Codex did not start the turn: " + e.getCause().getMessage(),
                        e.getCause());
            } catch (TimeoutException e) {
                // If Codex accepts the turn after all, nobody waits for it any more: it is stopped then (CODEX-11).
                accepted.thenAccept(late -> interrupt(threadId, late.path("turn").path("id").asString("")));
                throw new IllegalStateException("Codex did not answer turn/start within "
                        + timeouts.request().toSeconds() + " seconds");
            }
            turnIds.put(threadId, turnId);
            if (stopped.contains(threadId)) {
                // Stopped while Codex started the turn: it is stopped now.
                interrupt(threadId, turnId);
            }
            String messageId = UUID.randomUUID().toString();
            listener.accept(new AgentEvent.Start(messageId));
            AnswerText answer = new AnswerText(messageId, listener);
            Set<String> open = new HashSet<>();
            long silentUntil = System.nanoTime() + timeouts.turnSilence().toNanos();
            boolean stopSeen = false;
            while (true) {
                if (!stopSeen && stopped.contains(threadId)) {
                    // Codex ends a turn it was asked to stop soon, or not at all (CODEX-11).
                    stopSeen = true;
                    silentUntil = System.nanoTime() + timeouts.request().toNanos();
                }
                // While a request waits for the owner, Codex is silent by design: no limit then (CODEX-11).
                TurnEvent event = open.isEmpty() ? turn.poll(silentUntil - System.nanoTime(), TimeUnit.NANOSECONDS)
                        : turn.take();
                if (event != null && !turnId.isEmpty() && !event.turnId().isEmpty() && !event.turnId().equals(turnId)) {
                    // A late word about a turn that has already failed: not part of this answer.
                    continue;
                }
                if (event == null && stopSeen) {
                    answer.endMessage();
                    listener.accept(new AgentEvent.Stopped(messageId));
                    return;
                }
                if (event == null) {
                    interrupt(threadId, turnId);
                    answer.endMessage();
                    throw new IllegalStateException("Codex sent nothing about the turn for "
                            + timeouts.turnSilence().toSeconds() + " seconds; the turn is stopped");
                }
                if (!stopSeen) {
                    silentUntil = System.nanoTime() + timeouts.turnSilence().toNanos();
                }
                switch (event) {
                    case TurnEvent.Delta delta -> answer.add(delta.itemId(), delta.text());
                    case TurnEvent.MessageEnded ended -> answer.endMessage(ended.itemId());
                    case TurnEvent.Completed completed -> {
                        answer.endMessage();
                        if (completed.status().equals("interrupted") && stopped.contains(threadId)) {
                            // Stopped by the owner: not a failure (CODEX-7, CODEX-15).
                            listener.accept(new AgentEvent.Stopped(messageId));
                            return;
                        }
                        if (!completed.status().equals("completed")) {
                            throw new IllegalStateException("The turn of Codex ended " + completed.status());
                        }
                        listener.accept(new AgentEvent.End(messageId));
                        return;
                    }
                    case TurnEvent.Activity activity -> {
                        // Codex is still at work; wait on.
                    }
                    case TurnEvent.Tool tool -> listener.accept(new AgentEvent.ToolCall(messageId, tool.toolId(),
                            tool.kind(), tool.title(), tool.status()));
                    case TurnEvent.Generated generated -> listener.accept(new AgentEvent.PictureMade(messageId,
                            generated.content(), generated.path()));
                    case TurnEvent.Asked asked -> {
                        AgentEvent.ApprovalRequest request = asked.request().event();
                        open.add(request.requestId());
                        listener.accept(new AgentEvent.ApprovalRequest(messageId, request.requestId(),
                                request.toolId(), request.kind(), request.title(), request.details(),
                                request.options()));
                    }
                    case TurnEvent.Answered answered -> open.remove(answered.requestId());
                    case TurnEvent.Closed closed -> {
                        if (open.remove(closed.requestId())) {
                            listener.accept(new AgentEvent.ApprovalClosed(messageId, closed.requestId()));
                        }
                    }
                    case TurnEvent.Unconfined unconfinedTurn -> {
                        interrupt(threadId, turnId);
                        answer.endMessage();
                        throw new IllegalStateException(UNCONFINED + "; the turn is stopped");
                    }
                    case TurnEvent.Ended ended -> {
                        answer.endMessage();
                        throw new IllegalStateException("Codex CLI stopped during the turn");
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while Codex answered", e);
        } finally {
            turns.remove(threadId, turn);
            turnIds.remove(threadId);
            stopped.remove(threadId);
            forget(threadId);
            if (leaving.remove(threadId)) {
                unsubscribe(threadId);
            }
        }
    }

    /**
     * The text of one answer: the agent messages of a turn, with an empty line between them ({@code CODEX-6}) and
     * their links to local files converted ({@code CODEX-16}). What a message holds back goes out when it ends.
     */
    private static final class AnswerText {

        private final String messageId;
        private final Consumer<AgentEvent> listener;
        /** The agent message the last part was of. */
        private String item;
        private LinkConverter links = new LinkConverter();

        AnswerText(String messageId, Consumer<AgentEvent> listener) {
            this.messageId = messageId;
            this.listener = listener;
        }

        void add(String itemId, String part) {
            if (item != null && !item.equals(itemId)) {
                endMessage();
                send(BETWEEN_MESSAGES);
            }
            item = itemId;
            send(links.add(part));
        }

        void endMessage(String itemId) {
            if (itemId.equals(item)) {
                endMessage();
            }
        }

        /** Sends what the message under way still holds back, if anything ({@code ADAPTER-22}). */
        void endMessage() {
            send(links.end());
            links = new LinkConverter();
        }

        private void send(String text) {
            if (!text.isEmpty()) {
                listener.accept(new AgentEvent.Delta(messageId, text));
            }
        }
    }

    /**
     * Drops what the thread's turn kept. A request still waiting when its text has ended, as when the text failed, is
     * declined, so that Codex does not wait for an answer that will not come.
     */
    private void forget(String threadId) {
        requests.values().removeIf(request -> {
            if (!request.threadId().equals(threadId)) {
                return false;
            }
            request.reply().complete(request.kind() == RequestKind.PERMISSIONS
                    ? new Reply.Result(permissionsDeclined())
                    : new Reply.Result(AppServer.JSON.createObjectNode().put("decision", "decline")));
            return true;
        });
        fileChanges.values().removeIf(change -> change.threadId().equals(threadId));
    }

    private static ObjectNode permissionsDeclined() {
        ObjectNode none = AppServer.JSON.createObjectNode();
        none.putObject("permissions");
        return none;
    }

    /** Asks Codex to stop a turn that has gone silent; whatever it sends about the turn later is dropped. */
    private void interrupt(String threadId, String turnId) {
        ObjectNode params = AppServer.JSON.createObjectNode().put("threadId", threadId).put("turnId", turnId);
        server.request("turn/interrupt", params);
    }

    /** Codex reads the instructions, skills and hooks of the repository it works in ({@code CODEX-10}). */
    @Override
    public boolean executesRepositoryConfiguration() {
        return true;
    }

    /**
     * What Codex reads by itself from the repository of the working folder, and the version of Codex, read anew at
     * every call ({@code CODEX-24}).
     */
    @Override
    public List<ConfigurationItem> repositoryConfiguration() throws RepositoryConfigurationException {
        return RepositoryConfiguration.list(workingDirectory, rootMarkers, fallbackNames, codexVersion,
                RepositoryConfiguration.TIME);
    }

    /**
     * The owner's choice goes to Codex at once, from the caller's thread ({@code CODEX-12}). A request of another
     * session, one already closed, or an option the request does not have changes nothing.
     */
    @Override
    public void answer(String sessionId, String requestId, String optionId) {
        Optional<String> thread = sessions.getOrDefault(sessionId, Optional.empty());
        Request request = requests.get(requestId);
        if (request == null || thread.isEmpty() || !thread.get().equals(request.threadId())) {
            return;
        }
        Reply reply = replyFor(request, optionId);
        if (reply == null || !requests.remove(requestId, request)) {
            return;
        }
        BlockingQueue<TurnEvent> turn = turns.get(request.threadId());
        if (turn != null) {
            turn.add(new TurnEvent.Answered("", requestId));
        }
        request.reply().complete(reply);
    }

    /** Codex can stop a turn ({@code CODEX-15}). */
    @Override
    public boolean canStop() {
        return true;
    }

    /**
     * Stops the turn under way in the session: its open requests are answered with {@code cancel} (for permissions,
     * none) and closed for the owner, and Codex is asked to interrupt the turn; the turn then completes
     * {@code interrupted} and the answer ends as stopped ({@code CODEX-15}). Does not wait for it.
     */
    @Override
    public void stop(String sessionId) {
        sessions.getOrDefault(sessionId, Optional.empty()).ifPresent(this::stopTurn);
    }

    private void stopTurn(String threadId) {
        BlockingQueue<TurnEvent> turn = turns.get(threadId);
        if (turn == null) {
            return;
        }
        stopped.add(threadId);
        for (Request request : List.copyOf(requests.values())) {
            if (request.threadId().equals(threadId) && requests.remove(request.requestId(), request)) {
                turn.add(new TurnEvent.Closed("", request.requestId()));
                request.reply().complete(new Reply.Result(request.kind() == RequestKind.PERMISSIONS
                        ? permissionsDeclined()
                        : AppServer.JSON.createObjectNode().put("decision", "cancel")));
            }
        }
        String turnId = turnIds.get(threadId);
        if (turnId != null) {
            interrupt(threadId, turnId);
        }
        // Wakes the wait for the turn, which is a shorter one from now on.
        turn.add(new TurnEvent.Activity(""));
    }

    /**
     * Ends the session because its connection has closed ({@code ADAPTER-14}): its turn is stopped as by
     * {@link #stop}, the session is forgotten, and Codex is told to let the thread go with
     * {@code thread/unsubscribe}, after the end of the turn if there is one. Does not wait for Codex.
     */
    @Override
    public void endSession(String sessionId) {
        Optional<String> thread = sessions.remove(sessionId);
        noThread.remove(sessionId);
        pictures.remove(sessionId);
        if (thread == null || thread.isEmpty()) {
            return;
        }
        threadModels.remove(thread.get());
        leaving.add(thread.get());
        stopTurn(thread.get());
        // With a turn under way, whoever waits for it does this; the one that removes the thread does it once.
        if (!turns.containsKey(thread.get()) && leaving.remove(thread.get())) {
            unsubscribe(thread.get());
        }
    }

    private void unsubscribe(String threadId) {
        if (server.alive()) {
            server.request("thread/unsubscribe", AppServer.JSON.createObjectNode().put("threadId", threadId));
        }
    }

    /** Stops Codex; for tests, which outlive the adapter. The service stops it when it exits. */
    void close() {
        try {
            Runtime.getRuntime().removeShutdownHook(stopOnExit);
        } catch (IllegalStateException e) {
            // The JVM is already exiting: the hook stops Codex.
        }
        server.close();
    }
}
