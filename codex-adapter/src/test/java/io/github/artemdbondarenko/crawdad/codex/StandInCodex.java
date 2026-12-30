package io.github.artemdbondarenko.crawdad.codex;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
 * {@code thread-error} (an error for {@code thread/start}), {@code thread-silent} (no answer to {@code thread/start}),
 * {@code auto-review} and {@code no-reviewer} (a thread whose requests somebody else than the owner decides on, or
 * that does not say who), {@code no-profile}, {@code other-profile} and {@code old-profile} (a thread that works under no
 * permission profile, under another one than it was asked for, or under the profile without a random part).
 * {@code no-close} never says that a thread it was let go of is closed; {@code busy-after-close} says so, and then
 * answers its resumption as a thread another program writes to.
 * {@code words-only} starts threads with a model without pictures, which is on the second page of {@code model/list};
 * {@code no-models} answers {@code model/list} with an error and {@code mute-models} never; both start threads with that
 * model too. The thread {@code thread-words} is resumed with it in any mode.
 * {@code config/read} names {@code CLAUDE.md} and {@code ../outside.md} as fallback names of instructions, and
 * {@code .hg} and {@code ../up} as markers of the root of a project. Otherwise a thread works under the profile it was asked for.
 * Two modes are for {@link AppServerTest} alone: {@code ask-first} sends a request of the server at once, then a
 * {@code tick} notification every 20 ms while it reads, and tells every line it reads back as an {@code echo}
 * notification; {@code ask-and-exit} sends a request of the server and ends.
 * The text of a turn picks how it answers:
 * <ul>
 *   <li>{@code switch-model} — the thread goes on with the model without pictures; {@code reject-picture} — an error for
 *       {@code turn/start} that repeats the input;</li>
 *   <li>{@code two} — two agent messages, a commentary and a final answer;</li>
 *   <li>{@code unconfine} — the thread leaves its permission profile, and the turn goes on without an end;</li>
 *   <li>{@code show-initialize}, {@code show-thread}, {@code show-resume}, {@code show-fork}, {@code show-turn},
 *       {@code show-cwd} — what it got, as the answer; {@code show-methods} — the methods of the requests it got;
 *       {@code show-previous} — the last other text of the thread, kept across a resume and by a fork;
 *       {@code write-files} — creates {@code kept/sessions/rollout.jsonl} in its folder, as Codex keeps a thread;</li>
 *   <li>a method of a request of the server, such as {@code item/fileChange/requestApproval} — sends that request
 *       and answers with the reply it got; requests for approval carry the fields Codex 0.172.0 sends, and a change
 *       of files is started with {@code item/started} first. {@code close:<method>} sends the request and then
 *       {@code serverRequest/resolved} for it, as Codex does after a limit of its own, and completes the turn.
 *       After the method, {@code ?network}, {@code ?network-only} (without a command), {@code ?stdin} and
 *       {@code ?root} add the fields Codex sends for access to a host, input for a running command and writing in a
 *       whole folder;</li>
 *   <li>{@code no-text} — a command and no word about it;</li>
 *   <li>{@code late-turn} — accepts the turn only after a second and a half;</li>
 *   <li>{@code tools} — as Codex 0.172.0 does it: a command starts, asks for approval and completes as the reply
 *       says ({@code completed} for {@code accept}, else {@code declined}); an MCP tool call starts and completes; a
 *       change of files starts and is declined with no request; a command that fails;</li>
 *   <li>{@code stoppable} — asks to run a command; on {@code cancel} it waits for {@code turn/interrupt} and
 *       completes the turn {@code interrupted}, on any other reply it completes the turn with the decision as the
 *       answer; {@code stoppable-plain} — the same without a request; {@code stop-unheard} — that, but the turn
 *       never says that it has ended; {@code show-unsubscribed} — the threads it got
 *       {@code thread/unsubscribe} for;</li>
 *   <li>{@code say:<text>} — {@code <text>}: {@code ‖} splits it into parts, {@code ¦} starts the next agent message
 *       without a word about the end of the last one, {@code ¶} ends a message with {@code item/completed} first.
 *       Instead of {@code say}: {@code say-tool} then ends the last message and runs a command, {@code say-fail}
 *       completes the turn {@code failed}, {@code say-die} ends the process, {@code say-hang} goes silent and
 *       {@code say-stop} waits for {@code turn/interrupt};</li>
 *   <li>{@code fail} — the turn completes {@code failed}; {@code reject} — an error for {@code turn/start};</li>
 *   <li>{@code die} — one part of an answer, then the process ends;</li>
 *   <li>{@code goal} — after the answer Codex starts a turn of its own, which does not end;</li>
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
    private JsonNode threadResume;
    private JsonNode threadFork;
    private boolean unarchived;
    /** Every method of a request the adapter sent, once each, in the order of the first. */
    private final java.util.Set<String> methods = new java.util.LinkedHashSet<>();
    /** The last text of each thread, which {@code show-previous} answers with after a resume. */
    private final java.util.Map<String, String> previous = new java.util.HashMap<>();
    private JsonNode interrupt;
    private int turns;
    private String lateTurn;
    private int threads;
    private int serverRequests;
    private final java.util.List<String> unsubscribed = new java.util.ArrayList<>();
    /** Threads another program has taken after they were let go, in the mode {@code busy-after-close}. */
    private final java.util.Set<String> busy = new java.util.HashSet<>();
    /** The turn under way never says that it has ended, however often it is interrupted. */
    private boolean deafToStop;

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
        if (mode.equals("ask-first") || mode.equals("ask-and-exit")) {
            askFirst(mode.equals("ask-and-exit"));
            return;
        }
        new StandInCodex(mode).run();
    }

    /** Asks before anything else, and keeps talking while the reply is pending, as a thread of Codex would. */
    private static void askFirst(boolean exit) throws IOException {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        ObjectNode request = object().put("id", 7).put("method", "item/commandExecution/requestApproval");
        request.putObject("params").put("threadId", "thread-1").put("command", "touch hello.txt");
        out.println(JSON.writeValueAsString(request));
        if (exit) {
            return;
        }
        Thread ticks = Thread.ofPlatform().daemon().start(() -> {
            for (int tick = 1; ; tick++) {
                ObjectNode notification = object().put("method", "tick");
                notification.putObject("params").put("n", tick);
                out.println(JSON.writeValueAsString(notification));
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            ObjectNode echo = object().put("method", "echo");
            echo.set("params", JSON.readTree(line));
            out.println(JSON.writeValueAsString(echo));
        }
        ticks.interrupt();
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
            methods.add(message.get("method").asString());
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
                        result.put("model", mode.endsWith("-only") || mode.endsWith("-models") ? WORDS_ONLY : "sees-all")
                                .put("modelProvider", "stand-in");
                        if (!mode.equals("no-reviewer")) {
                            result.put("approvalsReviewer", mode.equals("auto-review") ? "auto_review" : "user");
                        }
                        if (!mode.equals("no-profile")) {
                            result.putObject("activePermissionProfile").put("id", switch (mode) {
                                case "other-profile" -> ":workspace";
                                case "old-profile" -> "crawdad-default";
                                default -> params.path("config").path("default_permissions").asString("");
                            });
                        }
                        result(id, result);
                    }
                }
                case "config/read" -> {
                    ObjectNode result = object();
                    ObjectNode config = result.putObject("config");
                    config.putArray("project_doc_fallback_filenames").add("CLAUDE.md").add("../outside.md");
                    config.putArray("project_root_markers").add(".hg").add("../up");
                    result(id, result);
                }
                case "model/list" -> models(id, params);
                case "thread/resume" -> resume(id, params);
                case "thread/fork" -> fork(id, params);
                case "thread/unarchive" -> {
                    unarchived = true;
                    result(id, object());
                }
                case "turn/start" -> turn(id, params);
                case "thread/unsubscribe" -> unsubscribe(id, params);
                case "turn/interrupt" -> {
                    interrupt = params;
                    lateTurn = params.path("turnId").asString();
                    result(id, object());
                }
                default -> error(id, "unknown method");
            }
        }
    }

    /** The name of the model that does not support pictures. */
    private static final String WORDS_ONLY = "words-only";

    /** Two pages of models, as Codex 0.180.0 lists them, when the adapter asks for the hidden ones of its provider. */
    private void models(JsonNode id, JsonNode params) {
        if (mode.equals("mute-models")) {
            return;
        }
        if (mode.equals("no-models") || !params.path("includeHidden").asBoolean(false)
                || !params.path("modelProvider").asString("").equals("stand-in")) {
            error(id, "no models");
            return;
        }
        ObjectNode result = object();
        if (params.path("cursor").asString("").isEmpty()) {
            result.putArray("data").addObject().put("model", "sees-all").putArray("inputModalities").add("text")
                    .add("image");
            result.put("nextCursor", "2");
        } else {
            tools.jackson.databind.node.ArrayNode data = result.putArray("data");
            data.addObject().put("model", WORDS_ONLY).putArray("inputModalities").add("text");
            data.addObject().put("model", "says-nothing");
            result.putNull("nextCursor");
        }
        result(id, result);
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
        if (text.equals("reject-picture")) {
            error(id, "invalid input: " + JSON.writeValueAsString(params.path("input")));
            return;
        }
        if (text.equals("late-turn")) {
            pause(1500);
        }
        String turnId = "turn-" + ++turns;
        if (text.isEmpty()) {
            // Only pictures: what the turn got is the answer.
            text = "show-turn";
        }
        if (!text.startsWith("show-")) {
            previous.put(thread, text);
        }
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
            case "hang", "late-turn" -> {
                return;
            }
            case "unconfine" -> {
                // The thread leaves its permission profile during the turn, and the turn goes on.
                ObjectNode settings = object().put("threadId", thread);
                settings.putObject("threadSettings").putNull("activePermissionProfile");
                notification("thread/settings/updated", settings);
                return;
            }
            case "switch-model" -> {
                ObjectNode settings = object().put("threadId", thread);
                settings.putObject("threadSettings").put("model", WORDS_ONLY).put("modelProvider", "stand-in")
                        .putObject("activePermissionProfile").put("id",
                                threadStart.path("config").path("default_permissions").asString(""));
                notification("thread/settings/updated", settings);
            }
            case "no-text" -> {
                item("item/started", thread, turnId, command("cmd-1", "true", "inProgress"));
                item("item/completed", thread, turnId, command("cmd-1", "true", "completed"));
            }
            case "show-interrupt" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(interrupt));
            case "two" -> {
                delta(thread, turnId, "msg-1", "I will look.");
                delta(thread, turnId, "msg-2", "It is ");
                delta(thread, turnId, "msg-2", "done.");
            }
            case "draw" -> draw(thread, turnId);
            case "tools" -> tools(thread, turnId);
            case "stoppable", "stoppable-plain", "stop-unheard" -> {
                deafToStop = text.equals("stop-unheard");
                if (stoppable(thread, turnId, text.equals("stoppable"))) {
                    return;
                }
            }
            case "show-unsubscribed" -> delta(thread, turnId, "msg-1", String.join(",", unsubscribed));
            case "show-initialize" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(initialize));
            case "show-turn" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(params));
            case "show-thread" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(threadStart));
            case "show-resume" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(threadResume));
            case "show-fork" -> delta(thread, turnId, "msg-1", JSON.writeValueAsString(threadFork));
            case "show-methods" -> delta(thread, turnId, "msg-1", String.join(",", methods));
            case "show-previous" -> delta(thread, turnId, "msg-1", previous.getOrDefault(thread, "nothing"));
            case "show-cwd" -> delta(thread, turnId, "msg-1", Path.of("").toAbsolutePath().toString());
            case "write-files" -> {
                // As Codex keeps a thread: folders and a file, with no permissions of its own asked for.
                Path folder = Files.createDirectories(Path.of("kept", "sessions"));
                delta(thread, turnId, "msg-1", Files.writeString(folder.resolve("rollout.jsonl"), "{}").toString());
            }
            case "die" -> {
                delta(thread, turnId, "msg-1", "Half an answer");
                System.exit(1);
            }
            case "fail" -> {
                completed(thread, turnId, "failed");
                return;
            }
            case "interrupted" -> {
                completed(thread, turnId, "interrupted");
                return;
            }
            default -> {
                if (text.startsWith("say") && text.contains(":")) {
                    if (say(text.substring(0, text.indexOf(':')), text.substring(text.indexOf(':') + 1), thread,
                            turnId)) {
                        return;
                    }
                } else if (text.startsWith("close:")) {
                    int asked = send(text.substring("close:".length()), thread, turnId);
                    ObjectNode resolved = object().put("threadId", thread).put("requestId", asked);
                    notification("serverRequest/resolved", resolved);
                } else if (text.contains("/") || text.endsWith("Approval")) {
                    delta(thread, turnId, "msg-1", ask(text, thread, turnId));
                } else {
                    delta(thread, turnId, "msg-1", "You said:");
                    delta(thread, turnId, "msg-1", " " + text);
                }
            }
        }
        completed(thread, turnId, "completed");
        if (text.equals("goal")) {
            // Codex goes on by itself after a moment, as with a goal the owner has set.
            pause(200);
            ObjectNode own = object().put("threadId", thread);
            own.putObject("turn").put("id", "turn-own").put("status", "inProgress");
            notification("turn/started", own);
        }
    }

    /** Answers with {@code text}; true when the turn needs no {@code completed} any more. */
    private boolean say(String how, String text, String thread, String turnId) throws IOException {
        int message = 1;
        for (String part : text.split("(?<=[‖¦¶])")) {
            char last = part.charAt(part.length() - 1);
            boolean marked = last == '‖' || last == '¦' || last == '¶';
            delta(thread, turnId, "msg-" + message, marked ? part.substring(0, part.length() - 1) : part);
            if (last == '¶') {
                messageCompleted(thread, turnId, "msg-" + message);
            }
            if (last == '¦' || last == '¶') {
                message++;
            }
        }
        switch (how) {
            case "say-tool" -> {
                messageCompleted(thread, turnId, "msg-" + message);
                item("item/started", thread, turnId, command("cmd-1", "true", "inProgress"));
                item("item/completed", thread, turnId, command("cmd-1", "true", "completed"));
            }
            case "say-fail" -> {
                completed(thread, turnId, "failed");
                return true;
            }
            case "say-die" -> System.exit(1);
            case "say-hang" -> {
                return true;
            }
            case "say-stop" -> {
                return stoppable(thread, turnId, false);
            }
            default -> { }
        }
        return false;
    }

    private void messageCompleted(String thread, String turnId, String id) {
        item("item/completed", thread, turnId, object().put("type", "agentMessage").put("id", id));
    }

    /**
     * A turn takes a moment to end once it is interrupted, and its end goes only to a client that is still subscribed
     * to the thread then, as Codex 0.172.0 does it.
     */
    private boolean stillSubscribedAfterAMoment() throws IOException {
        pause(200);
        boolean subscribed = true;
        while (in.ready()) {
            JsonNode message = JSON.readTree(in.readLine());
            if (message.path("method").asString("").equals("thread/unsubscribe")) {
                unsubscribe(message.get("id"), message.path("params"));
                subscribed = false;
            }
        }
        return subscribed;
    }

    /** Sends a request of the server and waits for its reply, as Codex waits for an approval. */
    private String ask(String method, String thread, String turnId) throws IOException {
        send(method, thread, turnId);
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            JsonNode reply = JSON.readTree(line);
            if (!reply.has("method") && reply.path("id").asInt(-1) == serverRequests - 1) {
                return JSON.writeValueAsString(reply.has("error") ? object().set("error", reply.get("error"))
                        : object().set("result", reply.get("result")));
            }
        }
        return "no reply";
    }

    /** Waits for the reply or for {@code turn/interrupt}; true when the turn was interrupted and has completed. */
    private boolean stoppable(String thread, String turnId, boolean ask) throws IOException {
        int id = ask ? send("item/commandExecution/requestApproval", thread, turnId) : -1;
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            JsonNode message = JSON.readTree(line);
            String method = message.path("method").asString("");
            if (method.equals("turn/interrupt")) {
                interrupt = message.path("params");
                result(message.get("id"), object());
                if (!deafToStop && stillSubscribedAfterAMoment()) {
                    completed(thread, turnId, "interrupted");
                }
                return true;
            }
            if (method.equals("thread/unsubscribe")) {
                unsubscribe(message.get("id"), message.path("params"));
            } else if (method.isEmpty() && message.path("id").asInt(-2) == id) {
                String decision = message.path("result").path("decision").asString("");
                if (!decision.equals("cancel")) {
                    delta(thread, turnId, "msg-1", decision);
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Resumes the thread named by {@code threadId}, as Codex 0.172.0 answers: {@code thread-busy} has an active
     * writer, {@code thread-gone} has no rollout, {@code thread-broken} fails otherwise, {@code thread-mute} gets no
     * answer and {@code thread-auto} is decided on by somebody else than the owner. {@code thread-told} has two turns
     * that have ended, and the second one of {@code thread-ending} ends right after the answer.
     */
    private void resume(JsonNode id, JsonNode params) {
        threadResume = params;
        String thread = params.path("threadId").asString("");
        if (busy.contains(thread)) {
            error(id, "thread " + thread + " already has an active writer");
            return;
        }
        switch (thread) {
            case "thread-busy" -> error(id, "thread " + thread + " already has an active writer");
            case "thread-gone" -> error(id, "no rollout found for thread id " + thread);
            case "thread-broken" -> error(id, "failed to load rollout");
            case "thread-mute" -> {
                // Never answered.
            }
            default -> {
                ObjectNode result = object();
                ObjectNode opened = result.putObject("thread").put("id", thread);
                if (thread.equals("thread-told")) {
                    opened.putArray("turns").add(object().put("id", "turn-a").put("status", "completed"))
                            .add(object().put("id", "turn-b").put("status", "interrupted"));
                } else if (thread.equals("thread-ending")) {
                    opened.putArray("turns").add(object().put("id", "turn-a").put("status", "completed"))
                            .add(object().put("id", "turn-b").put("status", "inProgress"));
                }
                result.put("model", thread.equals("thread-words") ? WORDS_ONLY : "sees-all")
                        .put("modelProvider", "stand-in");
                result.put("approvalsReviewer", thread.equals("thread-auto") ? "auto_review" : "user");
                if (!thread.equals("thread-unconfined")) {
                    result.putObject("activePermissionProfile")
                            .put("id", params.path("config").path("default_permissions").asString(""));
                }
                result(id, result);
                if (thread.equals("thread-ending")) {
                    completed(thread, "turn-b", "interrupted");
                }
            }
        }
    }

    /**
     * Forks the thread named by {@code threadId}, as Codex 0.180.0 answers: {@code thread-archived} is archived until
     * {@code thread/unarchive}, {@code thread-broken} fails, {@code thread-late} is forked after a second and a half,
     * {@code thread-late-archived} is said to be archived after as long, the forks of {@code thread-auto} and
     * {@code thread-unconfined} are as those threads when they are resumed.
     */
    private void fork(JsonNode id, JsonNode params) {
        threadFork = params;
        String thread = params.path("threadId").asString("");
        if (thread.equals("thread-late-archived")) {
            pause(1500);
        }
        if (thread.endsWith("archived") && !unarchived) {
            error(id, "thread " + thread + " is archived; unarchive it first");
            return;
        }
        if (thread.equals("thread-broken")) {
            error(id, "failed to load rollout");
            return;
        }
        if (thread.equals("thread-late")) {
            pause(1500);
        }
        String forked = "thread-" + ++threads;
        previous.put(forked, previous.getOrDefault(thread, "nothing"));
        ObjectNode result = object();
        result.putObject("thread").put("id", forked).put("forkedFromId", thread);
        result.put("model", "sees-all").put("modelProvider", "stand-in")
                .put("approvalsReviewer", thread.equals("thread-auto") ? "auto_review" : "user");
        if (!thread.equals("thread-unconfined")) {
            result.putObject("activePermissionProfile")
                    .put("id", params.path("config").path("default_permissions").asString(""));
        }
        result(id, result);
    }

    private void unsubscribe(JsonNode id, JsonNode params) {
        String thread = params.path("threadId").asString("");
        unsubscribed.add(thread);
        result(id, object().put("status", "unsubscribed"));
        if (mode.equals("no-close")) {
            return;
        }
        // Codex unloads a thread nobody is subscribed to, and says so.
        notification("thread/closed", object().put("threadId", thread));
        if (mode.equals("busy-after-close")) {
            busy.add(thread);
        }
    }

    /** What Codex sends of pictures it has generated, has failed to generate and has looked at. */
    private void draw(String thread, String turnId) throws IOException {
        delta(thread, turnId, "msg-1", "Here it is.");
        messageCompleted(thread, turnId, "msg-1");
        item("item/started", thread, turnId, generated("inProgress", "").putNull("failure"));
        item("item/completed", thread, turnId,
                generated("completed", "AQID").putNull("failure").put("savedPath", "/codex/cat.png"));
        item("item/completed", thread, turnId, generated("completed", "").put("fileId", "file-1"));
        item("item/completed", thread, turnId, generated("completed", "no base64!").put("savedPath", "cat.png"));
        ObjectNode failed = generated("failed", "");
        failed.putObject("failure").put("message", "refused");
        item("item/completed", thread, turnId, failed);
        ObjectNode looked = object().put("type", "imageView").put("id", "view-1").put("path", "/work/shot.png");
        item("item/started", thread, turnId, looked);
        item("item/completed", thread, turnId, looked);
    }

    private static ObjectNode generated(String status, String result) {
        return object().put("type", "imageGeneration").put("id", "image-1").put("status", status)
                .put("result", result);
    }

    private void tools(String thread, String turnId) throws IOException {
        item("item/started", thread, turnId, command("cmd-1", "touch hello.txt", "inProgress"));
        int id = serverRequests++;
        ObjectNode request = object().put("id", id).put("method", "item/commandExecution/requestApproval");
        request.putObject("params").put("threadId", thread).put("turnId", turnId).put("itemId", "cmd-1")
                .put("command", "touch hello.txt").put("cwd", "/work");
        out.println(JSON.writeValueAsString(request));
        String decision = "";
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            JsonNode reply = JSON.readTree(line);
            if (!reply.has("method") && reply.path("id").asInt(-1) == id) {
                decision = reply.path("result").path("decision").asString("");
                break;
            }
        }
        item("item/completed", thread, turnId,
                command("cmd-1", "touch hello.txt", decision.equals("accept") ? "completed" : "declined"));
        ObjectNode mcp = object().put("type", "mcpToolCall").put("id", "mcp-1").put("status", "inProgress");
        item("item/started", thread, turnId, mcp);
        item("item/completed", thread, turnId, mcp.deepCopy().put("status", "completed"));
        ObjectNode change = object().put("type", "fileChange").put("id", "fc-1").put("status", "inProgress");
        ArrayNodeBuilder.change(change, "a.txt", "add", null, "+a");
        ArrayNodeBuilder.change(change, "b.txt", "delete", null, "-b");
        item("item/started", thread, turnId, change);
        item("item/completed", thread, turnId, change.deepCopy().put("status", "declined"));
        item("item/started", thread, turnId, command("cmd-2", "false", "inProgress"));
        item("item/completed", thread, turnId, command("cmd-2", "false", "failed"));
        delta(thread, turnId, "msg-1", "Done.");
    }

    private static ObjectNode command(String id, String command, String status) {
        return object().put("type", "commandExecution").put("id", id).put("command", command).put("cwd", "/work")
                .put("status", status);
    }

    private void item(String method, String thread, String turnId, ObjectNode item) {
        ObjectNode params = object().put("threadId", thread).put("turnId", turnId);
        params.set("item", item);
        notification(method, params);
    }

    /** Sends a request of the server with the fields Codex sends for it; returns its id. */
    private int send(String asked, String thread, String turnId) {
        int mark = asked.indexOf('?');
        String method = mark < 0 ? asked : asked.substring(0, mark);
        String extra = mark < 0 ? "" : asked.substring(mark + 1);
        int id = serverRequests++;
        ObjectNode request = object().put("id", id).put("method", method);
        ObjectNode params = request.putObject("params").put("threadId", thread).put("turnId", turnId)
                .put("itemId", "item-" + id).put("startedAtMs", 1L);
        switch (method) {
            case "item/commandExecution/requestApproval" -> {
                params.put("command", "touch hello.txt").put("cwd", "/work").put("reason", "May I create hello.txt?");
                params.putArray("proposedExecpolicyAmendment").add("touch").add("hello.txt");
                params.putArray("availableDecisions").add("accept").add("cancel").addObject()
                        .putObject("acceptWithExecpolicyAmendment").putArray("execpolicy_amendment").add("touch");
            }
            case "item/fileChange/requestApproval" -> {
                ObjectNode started = object().put("threadId", thread).put("turnId", turnId);
                ObjectNode item = started.putObject("item").put("type", "fileChange").put("id", "item-" + id)
                        .put("status", "inProgress");
                ArrayNodeBuilder.change(item, "hello.txt", "add", null, "+hello");
                ArrayNodeBuilder.change(item, "old.txt", "update", "new.txt", "-a\n+b");
                notification("item/started", started);
                params.put("reason", "May I write hello.txt?");
            }
            case "item/permissions/requestApproval" -> {
                params.put("cwd", "/work").put("reason", "May I reach the network?");
                ObjectNode permissions = params.putObject("permissions");
                permissions.putObject("network").put("enabled", true);
                ObjectNode fileSystem = permissions.putObject("fileSystem");
                fileSystem.putNull("read");
                fileSystem.putArray("write").add("/work/out");
            }
            default -> params.put("command", "touch hello.txt");
        }
        switch (extra) {
            case "network", "network-only" -> {
                params.putObject("networkApprovalContext").put("host", "example.com").put("protocol", "https");
                if (extra.equals("network-only")) {
                    params.putNull("command").putNull("cwd").putNull("reason");
                }
            }
            case "stdin" -> params.put("kind", "writeStdin");
            case "root" -> params.put("grantRoot", "/work/out");
            default -> { }
        }
        out.println(JSON.writeValueAsString(request));
        return id;
    }

    /** Builds the changes of a {@code fileChange} item. */
    private static final class ArrayNodeBuilder {
        static void change(ObjectNode item, String path, String type, String movePath, String diff) {
            if (!item.has("changes")) {
                item.putArray("changes");
            }
            ObjectNode change = ((tools.jackson.databind.node.ArrayNode) item.get("changes")).addObject()
                    .put("path", path).put("diff", diff);
            ObjectNode kind = change.putObject("kind").put("type", type);
            if (type.equals("update")) {
                kind.put("move_path", movePath);
            }
        }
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

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static ObjectNode object() {
        return JSON.createObjectNode();
    }
}
