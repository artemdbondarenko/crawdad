package io.github.artemdbondarenko.crawdad.codex;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A stand-in for {@code codex app-server}, so the tests need neither Codex CLI nor a key. It speaks the same
 * JSON-RPC over standard input and output, as {@code specs/codex-adapter.md} describes it.
 *
 * <p>The last argument picks how it starts: {@code ok}, {@code not-signed-in} ({@code account: null}),
 * {@code init-error} (an error for {@code initialize}), {@code silent} (never answers), {@code exit} (ends at once),
 * {@code thread-error} (an error for {@code thread/start}), {@code thread-silent} (no answer to {@code thread/start}).
 * The text of a turn picks how it answers:
 * <ul>
 *   <li>{@code two} — two agent messages, a commentary and a final answer;</li>
 *   <li>{@code show-initialize}, {@code show-thread}, {@code show-cwd} — what it got, as the answer;</li>
 *   <li>a method of a request of the server, such as {@code item/fileChange/requestApproval} — sends that request
 *       and answers with the reply it got;</li>
 *   <li>{@code fail} — the turn completes {@code failed}; {@code reject} — an error for {@code turn/start};</li>
 *   <li>{@code die} — one part of an answer, then the process ends;</li>
 *   <li>{@code hang} — accepts the turn and then sends nothing; {@code no-turn} — never answers {@code turn/start};
 *       {@code show-interrupt} — the {@code turn/interrupt} it got last. A turn that is interrupted sends a late
 *       part and its {@code interrupted} end right after the next turn is accepted, as a slow Codex would;</li>
 *   <li>anything else — {@code You said: <text>} in two parts.</li>
 * </ul>
 * Every answer comes with notifications the adapter does not use and with lines on the error output.
 */
public final class StandInCodex {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    private final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    private final String mode;
    private JsonNode initialize;
    private JsonNode threadStart;
    private JsonNode interrupt;
    private int turns;
    private String lateTurn;
    private int threads;
    private int serverRequests;

    private StandInCodex(String mode) {
        this.mode = mode;
    }

    public static void main(String[] args) throws IOException {
        String mode = args.length == 0 ? "ok" : args[args.length - 1];
        if (mode.equals("app-server")) {
            mode = "ok";
        }
        if (mode.equals("exit")) {
            return;
        }
        new StandInCodex(mode).run();
    }

    private void run() throws IOException {
        System.err.println("ERROR codex_core: a line on the error output, never an answer");
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            JsonNode message = JSON.readTree(line);
            if (!message.has("method") || !message.has("id")) {
                continue;
            }
            if (mode.equals("silent")) {
                continue;
            }
            JsonNode id = message.get("id");
            JsonNode params = message.path("params");
            switch (message.get("method").asString()) {
                case "initialize" -> {
                    initialize = params;
                    if (mode.equals("init-error")) {
                        error(id, "unsupported client");
                    } else {
                        result(id, object().put("userAgent", "stand-in/0.0.0").put("codexHome", "/nowhere"));
                    }
                }
                case "account/read" -> {
                    ObjectNode result = object().put("requiresOpenaiAuth", true);
                    if (mode.equals("not-signed-in")) {
                        result.putNull("account");
                    } else {
                        result.putObject("account").put("type", "apiKey");
                    }
                    result(id, result);
                }
                case "thread/start" -> {
                    threadStart = params;
                    if (mode.equals("thread-silent")) {
                        continue;
                    }
                    if (mode.equals("thread-error")) {
                        error(id, "no thread");
                    } else {
                        ObjectNode result = object();
                        result.putObject("thread").put("id", "thread-" + ++threads);
                        result(id, result);
                    }
                }
                case "turn/start" -> turn(id, params);
                case "turn/interrupt" -> {
                    interrupt = params;
                    lateTurn = params.path("turnId").asString();
                    result(id, object());
                }
                default -> error(id, "unknown method");
            }
        }
    }

    private void turn(JsonNode id, JsonNode params) throws IOException {
        String thread = params.path("threadId").asString();
        String text = params.path("input").path(0).path("text").asString();
        if (text.equals("no-turn")) {
            return;
        }
        if (text.equals("reject")) {
            error(id, "turn rejected");
            return;
        }
        String turnId = "turn-" + ++turns;
        ObjectNode turn = object();
        turn.putObject("turn").put("id", turnId).put("status", "inProgress");
        result(id, turn);
        if (lateTurn != null) {
            delta(thread, lateTurn, "msg-late", "Too late. ");
            completed(thread, lateTurn, "interrupted");
            lateTurn = null;
        }
        notification("remoteControl/status/changed", object().put("status", "disabled"));
        notification("thread/tokenUsage/updated", object().put("threadId", thread));
        System.err.println("ERROR codex_core::tools::router: rejected by user");
        switch (text) {
            case "hang" -> {
                return;
            }
            case "show-interrupt" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(interrupt));
            case "two" -> {
                delta(thread, turnId, "msg-1", "I will look.");
                delta(thread, turnId, "msg-2", "It is ");
                delta(thread, turnId, "msg-2", "done.");
            }
            case "show-initialize" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(initialize));
            case "show-thread" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(threadStart));
            case "show-cwd" -> delta(thread, turnId, "msg-1", Path.of("").toAbsolutePath().toString());
            case "die" -> {
                delta(thread, turnId, "msg-1", "Half an answer");
                System.exit(1);
            }
            case "fail" -> {
                completed(thread, turnId, "failed");
                return;
            }
            default -> {
                if (text.contains("/") || text.endsWith("Approval")) {
                    delta(thread, turnId, "msg-1", ask(text, thread));
                } else {
                    delta(thread, turnId, "msg-1", "You said:");
                    delta(thread, turnId, "msg-1", " " + text);
                }
            }
        }
        completed(thread, turnId, "completed");
    }

    /** Sends a request of the server and waits for its reply, as Codex waits for an approval. */
    private String ask(String method, String thread) throws IOException {
        ObjectNode request = object().put("id", serverRequests++).put("method", method);
        request.putObject("params").put("threadId", thread).put("command", "touch hello.txt");
        out.println(JSON.writeValueAsString(request));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            JsonNode reply = JSON.readTree(line);
            if (!reply.has("method") && reply.path("id").asInt(-1) == serverRequests - 1) {
                return JSON.writeValueAsString(reply.has("error") ? object().set("error", reply.get("error"))
                        : object().set("result", reply.get("result")));
            }
        }
        return "no reply";
    }

    private void delta(String thread, String turnId, String item, String text) {
        notification("item/agentMessage/delta", object().put("threadId", thread).put("turnId", turnId)
                .put("itemId", item).put("delta", text));
    }

    private void completed(String thread, String turnId, String status) {
        ObjectNode params = object().put("threadId", thread);
        params.putObject("turn").put("id", turnId).put("status", status);
        notification("turn/completed", params);
    }

    private void notification(String method, ObjectNode params) {
        ObjectNode message = object().put("method", method);
        message.set("params", params);
        out.println(JSON.writeValueAsString(message));
    }

    private void result(JsonNode id, ObjectNode result) {
        ObjectNode message = object();
        message.set("id", id);
        message.set("result", result);
        out.println(JSON.writeValueAsString(message));
    }

    private void error(JsonNode id, String text) {
        ObjectNode message = object();
        message.set("id", id);
        message.putObject("error").put("code", -32600).put("message", text);
        out.println(JSON.writeValueAsString(message));
    }

    private static ObjectNode object() {
        return JSON.createObjectNode();
    }
}
