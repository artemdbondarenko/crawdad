package io.github.artemdbondarenko.crawdad.codex;

import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.codex.AppServer.Reply;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The adapter {@code codex}: the owner's own Codex CLI, run as {@code codex app-server} for the whole life of the
 * service ({@code specs/codex-adapter.md}). A session is a thread of Codex, a text is a turn. Codex works in a
 * sandbox that only reads, and every request it makes for approval is refused, so nothing changes without the owner
 * ({@code CODEX-4}, {@code CODEX-5}, {@code CODEX-8}).
 */
final class CodexAdapter implements AgentAdapter {

    /**
     * How long the adapter waits: for an answer to {@code initialize} and {@code account/read} at start
     * ({@code CODEX-3}), for an answer to {@code thread/start} and {@code turn/start}, and for any notification
     * about a turn under way ({@code CODEX-11}).
     */
    record Timeouts(Duration start, Duration request, Duration turnSilence) {}

    static final Timeouts TIMEOUTS = new Timeouts(Duration.ofSeconds(30), Duration.ofSeconds(30),
            Duration.ofMinutes(5));

    /** Put before the first part of every agent message of a turn but the first ({@code CODEX-6}). */
    static final String BETWEEN_MESSAGES = "\n\n";

    static final String SIGN_IN = "printenv OPENAI_API_KEY | codex login --with-api-key";

    /**
     * Something that happened in the thread a text is waiting on, in the order the server told it, with the turn it
     * is about: empty when Codex did not say. Events of another turn, such as one whose text has already failed, are
     * dropped ({@code CODEX-11}).
     */
    private sealed interface TurnEvent {

        String turnId();

        record Delta(String turnId, String itemId, String text) implements TurnEvent {}

        record Completed(String turnId, String status) implements TurnEvent {}

        /** Any other notification about the turn: Codex is still at work. */
        record Activity(String turnId) implements TurnEvent {}

        record Ended() implements TurnEvent {

            @Override
            public String turnId() {
                return "";
            }
        }
    }

    /** Sessions by id: the thread of Codex, or empty when {@code thread/start} failed. */
    private final Map<String, Optional<String>> sessions = new ConcurrentHashMap<>();
    /** The turn under way in each thread, by thread id. */
    private final Map<String, BlockingQueue<TurnEvent>> turns = new ConcurrentHashMap<>();
    private final Path workingDirectory;
    private final Timeouts timeouts;
    private AppServer server;
    private Thread stopOnExit;

    private CodexAdapter(Path workingDirectory, Timeouts timeouts) {
        this.workingDirectory = workingDirectory;
        this.timeouts = timeouts;
    }

    /**
     * Starts {@code command}, which runs {@code codex app-server}, in {@code workingDirectory}, and checks that Codex
     * answers and is signed in, each answer within {@code timeouts.start()} ({@code CODEX-2}, {@code CODEX-3}). The
     * process stops when the service does.
     *
     * @throws AdapterStartException with a line that says what is wrong and what fixes it
     */
    static CodexAdapter start(List<String> command, Path workingDirectory, Timeouts timeouts)
            throws AdapterStartException {
        Duration timeout = timeouts.start();
        CodexAdapter adapter = new CodexAdapter(workingDirectory, timeouts);
        AppServer server;
        try {
            server = AppServer.start(command, workingDirectory, CodexAdapter::refuse, adapter::notified,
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
            await(server.request("initialize", initialize), timeout, "initialize");
            server.notify("initialized");
            JsonNode account = await(server.request("account/read", AppServer.JSON.createObjectNode()), timeout,
                    "account/read");
            if (!account.path("account").isObject()) {
                throw new AdapterStartException("Codex CLI is not signed in; sign in with an API key: " + SIGN_IN);
            }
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

    private static String version() {
        return Objects.requireNonNullElse(CodexAdapter.class.getPackage().getImplementationVersion(), "dev");
    }

    /**
     * Refuses every request of Codex for approval, and answers every other request with an error: the adapter
     * approves nothing ({@code CODEX-8}).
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
        BlockingQueue<TurnEvent> turn = turns.get(params.path("threadId").asString(""));
        if (turn == null) {
            return;
        }
        switch (notification.path("method").asString("")) {
            case "item/agentMessage/delta" -> turn.add(new TurnEvent.Delta(params.path("turnId").asString(""),
                    params.path("itemId").asString(""), params.path("delta").asString("")));
            case "turn/completed" -> turn.add(new TurnEvent.Completed(params.path("turn").path("id").asString(""),
                    params.path("turn").path("status").asString("")));
            // Nothing of it reaches the answer (CODEX-9), but Codex is at work on the turn (CODEX-11).
            default -> turn.add(new TurnEvent.Activity(params.path("turnId").asString("")));
        }
    }

    /** The process has ended: every turn under way fails, and so does every later text ({@code CODEX-7}). */
    private void ended() {
        turns.values().forEach(turn -> turn.add(new TurnEvent.Ended()));
    }

    /**
     * Starts a thread of Codex in the working folder, read-only, asking before anything else, not kept by Codex
     * ({@code CODEX-4}). When it cannot be started, the session still gets an id, and its texts fail.
     */
    @Override
    public String startSession() {
        String sessionId = UUID.randomUUID().toString();
        ObjectNode params = AppServer.JSON.createObjectNode().put("cwd", workingDirectory.toString())
                .put("sandbox", "read-only").put("approvalPolicy", "on-request").put("ephemeral", true);
        Optional<String> thread;
        try {
            thread = Optional.of(server.request("thread/start", params)
                    .get(timeouts.request().toMillis(), TimeUnit.MILLISECONDS).path("thread").path("id").asString())
                    .filter(id -> !id.isEmpty());
        } catch (ExecutionException | TimeoutException e) {
            thread = Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            thread = Optional.empty();
        }
        sessions.put(sessionId, thread);
        return sessionId;
    }

    /**
     * Sends {@code text} as a turn and gives the answer to {@code listener} as Codex writes it, until the turn
     * completes ({@code CODEX-6}).
     *
     * @throws IllegalArgumentException if the session is unknown or the text is empty
     * @throws IllegalStateException    when Codex fails to answer ({@code CODEX-7}): the turn fails, the process has
     *                                  ended, or the session has no thread
     */
    @Override
    public void sendMessage(String sessionId, String text, Consumer<AgentEvent> listener) {
        Optional<String> thread = sessions.get(sessionId);
        if (thread == null) {
            throw new IllegalArgumentException("Unknown session: " + sessionId);
        }
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException("The message is empty");
        }
        if (!server.alive()) {
            throw new IllegalStateException("Codex CLI has stopped; restart the service");
        }
        if (thread.isEmpty()) {
            throw new IllegalStateException("Codex could not start a thread for this session");
        }
        String threadId = thread.get();
        BlockingQueue<TurnEvent> turn = new LinkedBlockingQueue<>();
        if (turns.putIfAbsent(threadId, turn) != null) {
            throw new IllegalStateException("A turn is already under way in this session");
        }
        try {
            if (!server.alive()) {
                // It stopped after the check above; the turn is not started.
                throw new IllegalStateException("Codex CLI has stopped; restart the service");
            }
            ObjectNode params = AppServer.JSON.createObjectNode().put("threadId", threadId);
            params.putArray("input").addObject().put("type", "text").put("text", text);
            String turnId;
            try {
                turnId = server.request("turn/start", params)
                        .get(timeouts.request().toMillis(), TimeUnit.MILLISECONDS).path("turn").path("id").asString("");
            } catch (ExecutionException e) {
                throw new IllegalStateException("Codex did not start the turn: " + e.getCause().getMessage(),
                        e.getCause());
            } catch (TimeoutException e) {
                throw new IllegalStateException("Codex did not answer turn/start within "
                        + timeouts.request().toSeconds() + " seconds");
            }
            String messageId = UUID.randomUUID().toString();
            listener.accept(new AgentEvent.Start(messageId));
            String item = null;
            long silentUntil = System.nanoTime() + timeouts.turnSilence().toNanos();
            while (true) {
                TurnEvent event = turn.poll(silentUntil - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (event != null && !turnId.isEmpty() && !event.turnId().isEmpty() && !event.turnId().equals(turnId)) {
                    // A late word about a turn that has already failed: not part of this answer.
                    continue;
                }
                if (event == null) {
                    interrupt(threadId, turnId);
                    throw new IllegalStateException("Codex sent nothing about the turn for "
                            + timeouts.turnSilence().toSeconds() + " seconds; the turn is stopped");
                }
                silentUntil = System.nanoTime() + timeouts.turnSilence().toNanos();
                switch (event) {
                    case TurnEvent.Delta delta -> {
                        if (item != null && !item.equals(delta.itemId())) {
                            listener.accept(new AgentEvent.Delta(messageId, BETWEEN_MESSAGES));
                        }
                        item = delta.itemId();
                        listener.accept(new AgentEvent.Delta(messageId, delta.text()));
                    }
                    case TurnEvent.Completed completed -> {
                        if (!completed.status().equals("completed")) {
                            throw new IllegalStateException("The turn of Codex ended " + completed.status());
                        }
                        listener.accept(new AgentEvent.End(messageId));
                        return;
                    }
                    case TurnEvent.Activity activity -> {
                        // Codex is still at work; wait on.
                    }
                    case TurnEvent.Ended ended -> throw new IllegalStateException("Codex CLI stopped during the turn");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while Codex answered", e);
        } finally {
            turns.remove(threadId, turn);
        }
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
