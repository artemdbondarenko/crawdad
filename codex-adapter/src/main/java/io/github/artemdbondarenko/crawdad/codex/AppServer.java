package io.github.artemdbondarenko.crawdad.codex;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One {@code codex app-server} process and the JSON-RPC exchange with it: one JSON object per line on its standard
 * input and output. What it writes to its error output is dropped: it is never part of an answer ({@code CODEX-9}).
 * Requests of the server are answered by {@code serverRequests}, now or later and from any thread: the reply is
 * sent when its stage completes, so the thread that reads the output never waits for it, and the notifications of
 * other threads keep coming meanwhile. Notifications go to {@code notifications}; the end of the process goes to
 * {@code ended}, once.
 */
final class AppServer implements AutoCloseable {

    /** The code of a JSON-RPC error for a method the adapter does not take. */
    static final int METHOD_NOT_FOUND = -32601;

    /** The code of a JSON-RPC error for a request the adapter failed to answer. */
    static final int INTERNAL_ERROR = -32603;

    static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String SHELL = "/bin/sh";

    /** Sets the mask and runs the command given after it, {@code $0} and its arguments, in place of the shell. */
    private static final String OWNER_ONLY_MASK = "umask 077 && exec \"$0\" \"$@\"";

    /** A request of the server, answered with a result or a JSON-RPC error. */
    sealed interface Reply {

        record Result(JsonNode result) implements Reply {}

        record Error(int code, String message) implements Reply {}
    }

    /** A JSON-RPC error the server answered a request with. */
    static final class RpcException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        RpcException(String method, JsonNode error) {
            super(method + " failed: " + error.path("message").asString(error.toString()));
        }
    }

    /** The process ended, or never started, before the answer came. */
    static final class EndedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        EndedException(String message) {
            super(message);
        }
    }

    private final Process process;
    private final Writer input;
    private final AtomicLong ids = new AtomicLong();
    private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final Map<Long, String> pendingMethods = new ConcurrentHashMap<>();
    private final Function<JsonNode, ? extends CompletionStage<Reply>> serverRequests;
    private final Consumer<JsonNode> notifications;
    private final Runnable ended;
    private volatile boolean alive = true;

    private AppServer(Process process, Function<JsonNode, ? extends CompletionStage<Reply>> serverRequests,
            Consumer<JsonNode> notifications, Runnable ended) {
        this.process = process;
        this.input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
        this.serverRequests = serverRequests;
        this.notifications = notifications;
        this.ended = ended;
    }

    /**
     * Starts {@code command} in {@code directory} with the file mode creation mask {@code 077}, so that whatever it
     * writes is open to the owner's OS user only ({@code CODEX-19}), and reads its output on a thread of its own. A
     * shell sets the mask and then becomes the command: the mask of the service is not touched.
     *
     * @throws IOException when the process cannot be started
     */
    static AppServer start(List<String> command, Path directory,
            Function<JsonNode, ? extends CompletionStage<Reply>> serverRequests, Consumer<JsonNode> notifications,
            Runnable ended) throws IOException {
        Path program = Path.of(command.getFirst());
        // The shell would start even so; this keeps the reason for the owner (CODEX-3).
        if (!Files.isRegularFile(program) || !Files.isExecutable(program)) {
            throw new IOException("not an executable file");
        }
        List<String> masked = new ArrayList<>(List.of(SHELL, "-c", OWNER_ONLY_MASK));
        masked.addAll(command);
        Process process = new ProcessBuilder(masked).directory(directory.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        AppServer server = new AppServer(process, serverRequests, notifications, ended);
        Thread.ofPlatform().daemon().name("codex-app-server").start(server::read);
        return server;
    }

    boolean alive() {
        return alive;
    }

    /** Sends a request; the future gets its {@code result}, or fails with {@link RpcException} or {@link EndedException}. */
    CompletableFuture<JsonNode> request(String method, ObjectNode params) {
        return request(method, params, (answer, failure) -> {});
    }

    /**
     * As the other; {@code first} gets the answer or the failure before the future it returns is complete and before
     * anything Codex says after the answer is handled.
     */
    CompletableFuture<JsonNode> request(String method, ObjectNode params, BiConsumer<JsonNode, Throwable> first) {
        long id = ids.incrementAndGet();
        CompletableFuture<JsonNode> answer = new CompletableFuture<>();
        CompletableFuture<JsonNode> heard = answer.whenComplete(first);
        pending.put(id, answer);
        pendingMethods.put(id, method);
        ObjectNode message = JSON.createObjectNode().put("id", id).put("method", method);
        message.set("params", params);
        if (!alive || !send(message)) {
            fail(id, new EndedException("Codex CLI has stopped"));
        }
        return heard;
    }

    /** Sends a notification. */
    void notify(String method) {
        send(JSON.createObjectNode().put("method", method));
    }

    private synchronized boolean send(ObjectNode message) {
        try {
            input.write(JSON.writeValueAsString(message));
            input.write('\n');
            input.flush();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void read() {
        try (BufferedReader output = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = output.readLine(); line != null; line = output.readLine()) {
                handle(line);
            }
        } catch (IOException e) {
            // The process went away; told below as its end.
        } finally {
            alive = false;
            pending.keySet().forEach(id -> fail(id, new EndedException("Codex CLI has stopped")));
            ended.run();
        }
    }

    private void handle(String line) {
        JsonNode message;
        try {
            message = JSON.readTree(line);
        } catch (JacksonException e) {
            return;
        }
        if (!message.isObject()) {
            return;
        }
        boolean hasMethod = message.has("method");
        boolean hasId = message.has("id") && !message.get("id").isNull();
        if (hasMethod && hasId) {
            answer(message);
        } else if (hasMethod) {
            notifications.accept(message);
        } else if (hasId && message.get("id").canConvertToLong()) {
            long id = message.get("id").asLong();
            CompletableFuture<JsonNode> answer = pending.remove(id);
            String method = pendingMethods.remove(id);
            if (answer == null) {
                return;
            }
            if (message.has("error")) {
                answer.completeExceptionally(new RpcException(method, message.get("error")));
            } else {
                answer.complete(message.path("result"));
            }
        }
    }

    /**
     * Hands a request of the server to {@code serverRequests} and returns at once: the reply goes out when it is
     * ready, from the thread that completes it. A reply that is ready only after the process has ended is dropped.
     */
    private void answer(JsonNode request) {
        JsonNode id = request.get("id");
        CompletionStage<Reply> reply;
        try {
            reply = serverRequests.apply(request);
        } catch (RuntimeException e) {
            reply = CompletableFuture.failedFuture(e);
        }
        reply.whenComplete((ready, failure) -> reply(id, failure == null
                ? ready
                : new Reply.Error(INTERNAL_ERROR, "Crawdad could not answer " + request.path("method").asString())));
    }

    private void reply(JsonNode id, Reply ready) {
        if (!alive) {
            return;
        }
        ObjectNode reply = JSON.createObjectNode();
        reply.set("id", id);
        switch (ready) {
            case Reply.Result result -> reply.set("result", result.result());
            case Reply.Error error -> reply.putObject("error").put("code", error.code()).put("message", error.message());
        }
        send(reply);
    }

    private void fail(long id, RuntimeException failure) {
        pendingMethods.remove(id);
        CompletableFuture<JsonNode> answer = pending.remove(id);
        if (answer != null) {
            answer.completeExceptionally(failure);
        }
    }

    /** Ends the process: its input closes, which ends {@code codex app-server}, and it is stopped if it lingers. */
    @Override
    public void close() {
        synchronized (this) {
            try {
                input.close();
            } catch (IOException e) {
                // Already gone.
            }
        }
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroy();
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
