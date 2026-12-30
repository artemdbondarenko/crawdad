package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.PicturesOutcome;
import io.github.artemdbondarenko.crawdad.adapter.SessionBusyException;
import io.github.artemdbondarenko.crawdad.adapter.SessionForkException;
import io.github.artemdbondarenko.crawdad.adapter.SessionGoneException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The adapter against {@link StandInCodex}, which speaks the protocol of {@code codex app-server}. */
class CodexAdapterTest {

    private static final CodexAdapter.Timeouts TIMEOUT = new CodexAdapter.Timeouts(Duration.ofSeconds(20),
            Duration.ofSeconds(20), Duration.ofSeconds(20));

    /** Short limits for the tests of a Codex that stops talking. */
    private static final CodexAdapter.Timeouts SHORT = new CodexAdapter.Timeouts(Duration.ofSeconds(20),
            Duration.ofSeconds(1), Duration.ofSeconds(1));

    @TempDir
    Path workingDirectory;

    /** The folder Codex runs in, apart from the working folder ({@code CODEX-2}). */
    @TempDir
    Path processes;

    private final List<CodexAdapter> started = new ArrayList<>();

    @AfterEach
    void stopCodex() {
        started.forEach(CodexAdapter::close);
    }

    /** {@link StandInCodex} run by the Java of the tests, with their class path, in the mode {@code mode}. */
    static List<String> standIn(String mode) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("java.class.path"), StandInCodex.class.getName(), mode);
    }

    private CodexAdapter start(String mode) throws AdapterStartException {
        return start(mode, TIMEOUT);
    }

    private CodexAdapter start(String mode, CodexAdapter.Timeouts timeouts) throws AdapterStartException {
        CodexAdapter adapter = CodexAdapter.start(standIn(mode), processes, workingDirectory, PLACES, HOME, timeouts);
        started.add(adapter);
        return adapter;
    }

    /** The places of device keys the service gives, one of them with a space in its name. */
    private static final List<Path> PLACES = List.of(Path.of("/home/owner/.mozilla/firefox"),
            Path.of("/home/owner/Desktop/Old Firefox Data"));

    /** The home folder of the owner the adapter is given. */
    private static final Path HOME = Path.of("/home/owner");

    /**
     * The configuration of a thread that works under the profiles of CODEX-20 with {@link #PLACES}, whose names end
     * in {@code random}, in the safe one.
     */
    private String profileConfig(String random) {
        String denied = "\"/home/owner/.mozilla/firefox\":\"deny\",\"/home/owner/Desktop/Old Firefox Data\":\"deny\","
                + "\"/home/owner/.ssh\":\"deny\",\"/home/owner/.aws\":\"deny\",\"/home/owner/.gnupg\":\"deny\","
                + "\"/home/owner/.codex/auth.json\":\"deny\"";
        return "{\"default_permissions\":\"crawdad-default-" + random + "\",\"permissions\":{"
                + "\"crawdad-default-" + random + "\":{\"extends\":\":read-only\",\"filesystem\":{" + denied + "}},"
                + "\"crawdad-folder-" + random + "\":{\"extends\":\":workspace\",\"filesystem\":{" + denied + ","
                + "\":slash_tmp\":\"read\",\":tmpdir\":\"read\","
                + "\"" + workingDirectory.resolve("AGENTS.md") + "\":\"read\","
                + "\"" + workingDirectory.resolve("AGENTS.override.md") + "\":\"read\","
                + "\"" + workingDirectory.resolve("CLAUDE.md") + "\":\"read\","
                + "\"/home/owner/.m2\":\"write\",\"/home/owner/.cache\":\"write\",\"/home/owner/.npm\":\"write\","
                + "\"/home/owner/.gradle\":\"write\"}}}}";
    }

    /** The random part of the names of the profiles a thread was given. */
    private static String random(JsonNode thread) {
        return thread.path("config").path("default_permissions").asString().substring("crawdad-default-".length());
    }

    private static List<AgentEvent> ask(CodexAdapter adapter, String session, String text) {
        return ask(adapter, session, text, "default");
    }

    private static List<AgentEvent> ask(CodexAdapter adapter, String session, String text, String mode) {
        List<AgentEvent> events = new ArrayList<>();
        adapter.sendMessage(session, text, mode, events::add);
        return events;
    }

    private static String answer(List<AgentEvent> events) {
        return events.stream().filter(AgentEvent.Delta.class::isInstance).map(AgentEvent.Delta.class::cast)
                .map(AgentEvent.Delta::text).collect(Collectors.joining());
    }

    private static List<String> parts(List<AgentEvent> events) {
        return events.stream().filter(AgentEvent.Delta.class::isInstance).map(AgentEvent.Delta.class::cast)
                .map(AgentEvent.Delta::text).toList();
    }

    /** Sends {@code text} and answers every request of the answer with {@code option}, as the owner would. */
    private static List<AgentEvent> askAnswering(CodexAdapter adapter, String session, String text, String option) {
        List<AgentEvent> events = new ArrayList<>();
        adapter.sendMessage(session, text, "default", event -> {
            events.add(event);
            if (event instanceof AgentEvent.ApprovalRequest request) {
                adapter.answer(session, request.requestId(), option);
            }
        });
        return events;
    }

    private static AgentEvent.ApprovalRequest requestOf(List<AgentEvent> events) {
        return events.stream().filter(AgentEvent.ApprovalRequest.class::isInstance)
                .map(AgentEvent.ApprovalRequest.class::cast).findFirst().orElseThrow();
    }

    private static String answer(CodexAdapter adapter, String text) {
        return answer(ask(adapter, adapter.startSession("default").id(), text));
    }

    @Test
    @Tag("CODEX-2")
    @Tag("CODEX-6")
    void aTextIsAnsweredInPartsBetweenAStartAndAnEnd() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "hello");

        String messageId = events.getFirst().messageId();
        assertThat(events).containsExactly(new AgentEvent.Start(messageId), new AgentEvent.Delta(messageId, "You said:"),
                new AgentEvent.Delta(messageId, " hello"), new AgentEvent.End(messageId));
    }

    @Test
    @Tag("CODEX-6")
    void twoMessagesOfATurnAreSeparatedByAnEmptyLine() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "two");

        assertThat(events).filteredOn(AgentEvent.Delta.class::isInstance).extracting(e -> ((AgentEvent.Delta) e).text())
                .containsExactly("I will look.", "\n\n", "It is ", "done.");
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-16")
    @Tag("ADAPTER-19")
    @Tag("ADAPTER-22")
    void aLinkToALocalFileSplitBetweenPartsIsConverted() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "say:See [calc](/p/src/ca‖lc.py:2) now.");

        assertThat(parts(events)).containsExactly("See ", "calc (`/p/src/calc.py:2`) now.");
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    /** A message that ends inside a link gives out what it held back, and the next one starts anew. */
    @ParameterizedTest
    @Tag("CODEX-6")
    @Tag("CODEX-16")
    @Tag("ADAPTER-22")
    @ValueSource(strings = {"¦", "¶"})
    void aLinkDoesNotGoOnInTheNextMessage(String end) throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(),
                "say:[a](/p/a" + end + ".txt) [b](/p/b.txt)");

        assertThat(parts(events)).containsExactly("[a](/p/a", "\n\n", ".txt) b (`/p/b.txt`)");
    }

    @Test
    @Tag("CODEX-16")
    @Tag("ADAPTER-22")
    void whatAMessageHeldBackComesBeforeTheToolCallAfterIt() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "say-tool:I will look at [a");

        assertThat(parts(events)).containsExactly("I will look at ", "[a");
        assertThat(events.get(2)).isInstanceOf(AgentEvent.Delta.class);
        assertThat(events.get(3)).isInstanceOf(AgentEvent.ToolCall.class);
    }

    @Test
    @Tag("CODEX-16")
    @Tag("ADAPTER-22")
    void whatIsHeldBackIsSentBeforeTheEnd() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "say:See [a](/p/a");

        assertThat(parts(events)).containsExactly("See ", "[a](/p/a");
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-15")
    @Tag("CODEX-16")
    @Tag("ADAPTER-22")
    void whatIsHeldBackIsSentBeforeTheAnswerIsStopped() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new ArrayList<>();

        adapter.sendMessage(session, "say-stop:See [a](/p/a", "default", event -> {
            events.add(event);
            if (event instanceof AgentEvent.Delta delta && delta.text().equals("See ")) {
                adapter.stop(session);
            }
        });

        assertThat(parts(events)).containsExactly("See ", "[a](/p/a");
        assertThat(events.getLast()).isInstanceOf(AgentEvent.Stopped.class);
    }

    @ParameterizedTest
    @Tag("CODEX-7")
    @Tag("CODEX-11")
    @Tag("CODEX-16")
    @ValueSource(strings = {"say-fail", "say-die", "say-hang"})
    void whatIsHeldBackIsSentBeforeTheAnswerFails(String how) throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new ArrayList<>();

        assertThatThrownBy(() -> adapter.sendMessage(session, how + ":See [a](/p/a", "default", events::add))
                .isInstanceOf(IllegalStateException.class);

        assertThat(parts(events)).containsExactly("See ", "[a](/p/a");
    }

    @Test
    @Tag("CODEX-6")
    @Tag("MSG-4")
    void aTurnWithoutTextIsAnAnswerWithoutParts() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "no-text");

        assertThat(parts(events)).isEmpty();
        assertThat(events).hasAtLeastOneElementOfType(AgentEvent.ToolCall.class);
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-6")
    void eachTextOfASessionGetsItsOwnAnswer() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        List<AgentEvent> first = ask(adapter, session, "one");
        List<AgentEvent> second = ask(adapter, session, "two");

        assertThat(answer(first)).isEqualTo("You said: one");
        assertThat(answer(second)).isEqualTo("I will look.\n\nIt is done.");
        assertThat(first.getFirst().messageId()).isNotEqualTo(second.getFirst().messageId());
    }

    @Test
    @Tag("CODEX-4")
    @Tag("CODEX-5")
    @Tag("CODEX-20")
    void aSessionIsAReadOnlyThreadThatAsksInTheWorkingFolder() throws Exception {
        CodexAdapter adapter = start("ok");

        JsonNode thread = AppServer.JSON.readTree(answer(adapter, "show-thread"));

        assertThat(thread.path("cwd").asString()).isEqualTo(workingDirectory.toString());
        assertThat(thread.has("sandbox")).isFalse();
        assertThat(random(thread)).matches("[0-9a-f]{16}");
        assertThat(thread.path("config")).isEqualTo(AppServer.JSON.readTree(profileConfig(random(thread))));
        assertThat(thread.path("approvalPolicy").asString()).isEqualTo("on-request");
        assertThat(thread.path("approvalsReviewer").asString()).isEqualTo("user");
        assertThat(thread.path("threadSource").asString()).isEqualTo("crawdad");
        assertThat(thread.has("ephemeral")).isFalse();
    }

    @Test
    @Tag("CODEX-5")
    @Tag("CODEX-17")
    void everyTurnLeavesTheRequestsForApprovalToTheOwner() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        for (int turn = 0; turn < 2; turn++) {
            JsonNode params = AppServer.JSON.readTree(answer(ask(adapter, session, "show-turn")));
            assertThat(params.path("approvalsReviewer").asString()).isEqualTo("user");
        }
    }

    @Test
    @Tag("CODEX-17")
    @Tag("ADAPTER-26")
    void everyTurnCarriesTheFolderTheSandboxAndThePolicyOfThisRun() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        for (int turn = 0; turn < 2; turn++) {
            JsonNode params = AppServer.JSON.readTree(answer(ask(adapter, session, "show-turn")));

            assertThat(params.path("cwd").asString()).isEqualTo(workingDirectory.toString());
            assertThat(params.has("sandboxPolicy")).isFalse();
            assertThat(params.path("approvalPolicy").asString()).isEqualTo("on-request");
            assertThat(params.path("approvalsReviewer").asString()).isEqualTo("user");
        }
    }

    @Test
    @Tag("CODEX-19")
    @Tag("ADAPTER-28")
    void whatCodexWritesIsOpenToTheOwnerOnly() throws Exception {
        CodexAdapter adapter = start("ok");

        // The stand-in writes into the folder it runs in, as Codex keeps a thread.
        Path file = processes.resolve(answer(adapter, "write-files"));

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())))
                .isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(processes.resolve("kept"))))
                .isEqualTo("rwx------");
    }

    @ParameterizedTest
    @Tag("CODEX-5")
    @CsvSource({"auto-review, approvalsReviewer is auto_review", "no-reviewer, approvalsReviewer is missing"})
    void aThreadThatWouldNotAskTheOwnerIsNotUsed(String mode, String why) throws Exception {
        CodexAdapter adapter = start(mode);
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new ArrayList<>();

        assertThatThrownBy(() -> adapter.sendMessage(session, "hello", "default", events::add))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(why);

        assertThat(events).isEmpty();
    }

    @Test
    @Tag("ADAPTER-23")
    @Tag("CODEX-4")
    void theThreadOfASessionIsItsExternalId() throws Exception {
        CodexAdapter adapter = start("ok");

        assertThat(adapter.startSession("default").externalId()).contains("thread-1");
        assertThat(adapter.startSession("default").externalId()).contains("thread-2");
    }

    @Test
    @Tag("ADAPTER-23")
    void aSessionWithoutAThreadHasNoExternalId() throws Exception {
        CodexAdapter adapter = start("thread-error");

        assertThat(adapter.startSession("default").externalId()).isEmpty();
    }

    @Test
    @Tag("CODEX-17")
    @Tag("ADAPTER-26")
    void aResumedSessionGoesOnInItsThreadWithTheSettingsOfThisRun() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart first = adapter.startSession("default");
        assertThat(answer(ask(adapter, first.id(), "hello"))).isEqualTo("You said: hello");
        adapter.endSession(first.id());

        String resumed = adapter.resumeSession(first.externalId().orElseThrow(), "default");

        assertThat(resumed).isNotEqualTo(first.id());
        // The stand-in kept the thread's last text: the turn went to the same thread.
        assertThat(answer(ask(adapter, resumed, "show-previous"))).isEqualTo("hello");
        JsonNode resume = AppServer.JSON.readTree(answer(ask(adapter, resumed, "show-resume")));
        assertThat(resume.path("threadId").asString()).isEqualTo("thread-1");
        assertThat(resume.path("cwd").asString()).isEqualTo(workingDirectory.toString());
        assertThat(resume.has("sandbox")).isFalse();
        assertThat(resume.path("config")).isEqualTo(AppServer.JSON.readTree(profileConfig(random(resume))));
        assertThat(resume.path("approvalPolicy").asString()).isEqualTo("on-request");
        assertThat(resume.path("approvalsReviewer").asString()).isEqualTo("user");
        JsonNode turn = AppServer.JSON.readTree(answer(ask(adapter, resumed, "show-turn")));
        assertThat(turn.path("threadId").asString()).isEqualTo("thread-1");
        assertThat(turn.path("cwd").asString()).isEqualTo(workingDirectory.toString());
        assertThat(turn.has("sandboxPolicy")).isFalse();
        assertThat(turn.path("approvalPolicy").asString()).isEqualTo("on-request");
    }

    @Test
    @Tag("CODEX-28")
    @Tag("ADAPTER-58")
    void aForkIsANewThreadWithTheSettingsOfANewOne() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart main = adapter.startSession("ask");
        ask(adapter, main.id(), "hello");

        assertThat(adapter.canForkSessions()).isTrue();
        SessionStart fork = adapter.forkSession("thread-1", "folder");

        assertThat(fork.externalId()).contains("thread-2");
        assertThat(fork.id()).isNotEqualTo(main.id());
        assertThat(answer(ask(adapter, fork.id(), "show-previous", "folder"))).isEqualTo("hello");
        ObjectNode asked = (ObjectNode) AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork", "folder")));
        assertThat(asked.path("config").path("default_permissions").asString()).startsWith("crawdad-folder-");
        // Nothing else than a new thread gets: that of the main chat, but for the mode.
        assertThat(asked.remove("threadId").asString()).isEqualTo("thread-1");
        // Named although no turn is under way: Codex may just have started one by itself.
        assertThat(asked.remove("lastTurnId").asString()).isEqualTo("turn-1");
        JsonNode started = AppServer.JSON.readTree(answer(ask(adapter, main.id(), "show-thread", "ask")));
        ((ObjectNode) started.path("config")).set("default_permissions",
                asked.path("config").path("default_permissions"));
        assertThat(asked).isEqualTo(started);
        assertThat(answer(ask(adapter, main.id(), "show-unsubscribed", "ask"))).isEmpty();
    }

    @Test
    @Tag("CODEX-28")
    @Tag("ADAPTER-58")
    void aForkDuringATurnEndsWithTheLastTurnThatHasEnded() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart main = adapter.startSession("default");
        ask(adapter, main.id(), "one");
        assertThatThrownBy(() -> ask(adapter, main.id(), "fail")).isInstanceOf(IllegalStateException.class);
        inBackground(adapter, main.id(), "hang", new java.util.concurrent.CopyOnWriteArrayList<>(),
                AgentEvent.Start.class);

        SessionStart fork = adapter.forkSession("thread-1", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-2");
    }

    @Test
    @Tag("CODEX-28")
    void theLastTurnOfAResumedThreadIsKnownFromItsResumption() throws Exception {
        CodexAdapter adapter = start("ok");
        String main = adapter.resumeSession("thread-told", "default");
        inBackground(adapter, main, "hang", new java.util.concurrent.CopyOnWriteArrayList<>(), AgentEvent.Start.class);

        SessionStart fork = adapter.forkSession("thread-told", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-b");
    }

    @Test
    @Tag("CODEX-28")
    @Tag("ADAPTER-59")
    void duringTheFirstTurnThereIsNoFork() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart main = adapter.startSession("default");
        inBackground(adapter, main.id(), "hang", new java.util.concurrent.CopyOnWriteArrayList<>(),
                AgentEvent.Start.class);

        assertThatThrownBy(() -> adapter.forkSession("thread-1", "default")).isInstanceOf(SessionForkException.class);

        assertThat(answer(adapter, "show-methods")).doesNotContain("thread/fork");
    }

    /** Codex may still be at work on a turn whose text has failed: only its last word ends the turn. */
    @Test
    @Tag("CODEX-28")
    @Tag("CODEX-11")
    void aTurnGivenUpIsUnderWayUntilCodexSaysItsEnd() throws Exception {
        CodexAdapter adapter = start("ok", SHORT);
        SessionStart main = adapter.startSession("default");
        assertThatThrownBy(() -> ask(adapter, main.id(), "hang")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adapter.forkSession("thread-1", "default")).isInstanceOf(SessionForkException.class);

        // The end of the first turn comes with the next one, which ends too.
        ask(adapter, main.id(), "hello");
        SessionStart fork = adapter.forkSession("thread-1", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-2");
    }

    @Test
    @Tag("CODEX-28")
    @Tag("ADAPTER-58")
    void aTurnCodexStartsByItselfIsNotInTheFork() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart main = adapter.startSession("default");
        ask(adapter, main.id(), "goal");
        // Whatever Codex has said before this answer is handled.
        answer(adapter, "show-methods");

        SessionStart fork = adapter.forkSession("thread-1", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-1");
    }

    /** The turn Codex starts by itself may be the first thing it says after the chat was closed. */
    @Test
    @Tag("CODEX-28")
    void theLastTurnIsKnownAfterTheEndOfTheSession() throws Exception {
        CodexAdapter adapter = start("no-close");
        SessionStart main = adapter.startSession("default");
        // The end of the session comes during the answer, before Codex goes on.
        adapter.sendMessage(main.id(), "goal", "default", event -> {
            if (event instanceof AgentEvent.End) {
                adapter.endSession(main.id());
            }
        });
        answer(adapter, "show-methods");

        SessionStart fork = adapter.forkSession("thread-1", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-1");
    }

    /** Neither a turn Codex refuses nor the end of the live session says that the turn before has ended. */
    @Test
    @Tag("CODEX-28")
    void aTurnGivenUpStaysUnderWayAfterARefusedOneAndTheEndOfTheSession() throws Exception {
        CodexAdapter adapter = start("no-close", SHORT);
        SessionStart main = adapter.startSession("default");
        ask(adapter, main.id(), "hello");
        assertThatThrownBy(() -> ask(adapter, main.id(), "hang")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ask(adapter, main.id(), "reject")).isInstanceOf(IllegalStateException.class);

        SessionStart fork = adapter.forkSession("thread-1", "default");
        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-1");

        assertThatThrownBy(() -> ask(adapter, main.id(), "hang")).isInstanceOf(IllegalStateException.class);
        adapter.endSession(main.id());
        SessionStart later = adapter.forkSession("thread-1", "default");
        assertThat(AppServer.JSON.readTree(answer(ask(adapter, later.id(), "show-fork"))).has("lastTurnId")).isTrue();
    }

    /** Once Codex has unloaded the thread, no turn is under way in it. */
    @Test
    @Tag("CODEX-28")
    void aThreadCodexHasClosedIsForkedWhole() throws Exception {
        CodexAdapter adapter = start("ok", SHORT);
        SessionStart main = adapter.startSession("default");
        assertThatThrownBy(() -> ask(adapter, main.id(), "hang")).isInstanceOf(IllegalStateException.class);
        adapter.endSession(main.id());
        answer(adapter, "show-methods");

        SessionStart fork = adapter.forkSession("thread-1", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).has("lastTurnId")).isFalse();
    }

    @Test
    @Tag("CODEX-28")
    void aTurnThatEndsRightAfterTheResumptionIsNotUnderWay() throws Exception {
        CodexAdapter adapter = start("ok");
        // Whichever of two threads is faster must not matter.
        for (int i = 0; i < 20; i++) {
            String main = adapter.resumeSession("thread-ending", "default");
            answer(adapter, "show-methods");

            SessionStart fork = adapter.forkSession("thread-ending", "default");

            assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId")
                    .asString()).isEqualTo("turn-b");
            adapter.endSession(main);
        }
    }

    @Test
    @Tag("CODEX-28")
    void aForkGivenUpTakesNothingOutOfTheArchiveLater() throws Exception {
        CodexAdapter adapter = start("ok", SHORT);

        assertThatThrownBy(() -> adapter.forkSession("thread-late-archived", "default"))
                .isInstanceOf(SessionForkException.class);

        Thread.sleep(1000);
        assertThat(answer(adapter, "show-methods")).doesNotContain("thread/unarchive");
    }

    @Test
    @Tag("CODEX-28")
    void aTurnCodexRefusedIsNotUnderWay() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart main = adapter.startSession("default");
        ask(adapter, main.id(), "hello");
        assertThatThrownBy(() -> ask(adapter, main.id(), "reject")).isInstanceOf(IllegalStateException.class);

        SessionStart fork = adapter.forkSession("thread-1", "default");

        assertThat(AppServer.JSON.readTree(answer(ask(adapter, fork.id(), "show-fork"))).path("lastTurnId").asString())
                .isEqualTo("turn-1");
    }

    @Test
    @Tag("CODEX-28")
    @Tag("ADAPTER-58")
    void anArchivedThreadIsTakenOutAndThenForked() throws Exception {
        CodexAdapter adapter = start("ok");

        SessionStart fork = adapter.forkSession("thread-archived", "default");

        assertThat(answer(ask(adapter, fork.id(), "show-methods"))).endsWith(
                "thread/fork,thread/unarchive,model/list,turn/start");
    }

    @ParameterizedTest
    @CsvSource({"thread-broken,''", "thread-auto,thread-1", "thread-unconfined,thread-1"})
    @Tag("CODEX-28")
    @Tag("CODEX-21")
    @Tag("ADAPTER-59")
    void aForkThatFailsOrIsNotConfinedIsNoneAndIsLetGo(String thread, String letGo) throws Exception {
        CodexAdapter adapter = start("ok");

        assertThatThrownBy(() -> adapter.forkSession(thread, "default")).isInstanceOf(SessionForkException.class)
                .hasMessageNotContaining(thread);

        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo(letGo);
    }

    @Test
    @Tag("CODEX-28")
    @Tag("CODEX-11")
    @Tag("ADAPTER-59")
    void aForkThatComesTooLateIsLetGo() throws Exception {
        CodexAdapter adapter = start("ok", SHORT);

        assertThatThrownBy(() -> adapter.forkSession("thread-late", "default"))
                .isInstanceOf(SessionForkException.class);

        Thread.sleep(1000);
        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo("thread-1");
    }

    @Test
    @Tag("CODEX-18")
    @Tag("ADAPTER-27")
    @Tag("ADAPTER-29")
    void aThreadWithAnotherWriterIsBusyAndOneCodexDoesNotKnowIsGone() throws Exception {
        CodexAdapter adapter = start("ok");

        assertThatThrownBy(() -> adapter.resumeSession("thread-busy", "default"))
                .isInstanceOf(SessionBusyException.class)
                .hasMessage("Codex CLI has the thread of this session open elsewhere");
        assertThatThrownBy(() -> adapter.resumeSession("thread-gone", "default"))
                .isInstanceOf(SessionGoneException.class)
                .hasMessage("Codex CLI has no record of the thread of this session");
    }

    @Test
    @Tag("CODEX-18")
    @Tag("MSG-9")
    void anotherFailureToResumeFailsTheTextsOfTheSession() throws Exception {
        CodexAdapter adapter = start("ok");

        String session = adapter.resumeSession("thread-broken", "default");

        assertThatThrownBy(() -> ask(adapter, session, "hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Codex could not resume the thread of this session");
    }

    @Test
    @Tag("CODEX-11")
    void aResumeWithoutAnAnswerInTimeFailsTheTextsOfTheSession() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);

        String session = adapter.resumeSession("thread-mute", "default");

        assertThatThrownBy(() -> ask(adapter, session, "hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Codex could not resume the thread of this session");
    }

    @ParameterizedTest
    @Tag("CODEX-21")
    @Tag("MSG-9")
    @ValueSource(strings = {"no-profile", "other-profile"})
    void aThreadThatDoesNotWorkUnderTheProfileIsNotUsed(String mode) throws Exception {
        CodexAdapter adapter = start(mode);
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new ArrayList<>();

        assertThatThrownBy(() -> adapter.sendMessage(session, "hello", "default", events::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Codex does not work under the permission profile that hides the device keys; check the"
                        + " configuration and the requirements of Codex CLI");
        assertThat(events).isEmpty();
    }

    @Test
    @Tag("CODEX-21")
    void aResumedThreadWithoutTheProfileIsLetGo() throws Exception {
        CodexAdapter adapter = start("ok");

        String session = adapter.resumeSession("thread-unconfined", "default");

        assertThatThrownBy(() -> ask(adapter, session, "hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Codex does not work under the permission profile");
        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo("thread-unconfined");
    }

    @Test
    @Tag("CODEX-21")
    @Tag("ADAPTER-47")
    void aThreadThatLeavesTheProfileDuringATurnStopsTheAnswerAndTakesNoMoreTexts() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "unconfine"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageEndingWith("; the turn is stopped");
        assertThatThrownBy(() -> ask(adapter, session, "hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Codex does not work under the permission profile");
        assertThat(answer(adapter, "show-methods")).contains("turn/interrupt");
    }

    @Test
    @Tag("CODEX-20")
    void theProfilesHaveNamesOfTheirOwnInEveryRun() throws Exception {
        CodexAdapter first = start("ok");
        CodexAdapter second = start("ok");

        String one = random(AppServer.JSON.readTree(answer(first, "show-thread")));
        String other = random(AppServer.JSON.readTree(answer(first, "show-thread")));
        String next = random(AppServer.JSON.readTree(answer(second, "show-thread")));

        assertThat(one).isEqualTo(other);
        assertThat(next).isNotEqualTo(one);
    }

    @Test
    @Tag("CODEX-21")
    void aThreadUnderTheProfileOfAnotherRunIsNotUsed() throws Exception {
        CodexAdapter adapter = start("old-profile");
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Codex does not work under the permission profile");
    }

    @Test
    @Tag("CODEX-22")
    @Tag("ADAPTER-30")
    @Tag("ADAPTER-31")
    @Tag("ADAPTER-46")
    void theModesAreAskingFirstThenWorkingInTheFolder() throws Exception {
        List<Mode> modes = start("ok").modes();

        assertThat(Mode.checked(modes)).isEqualTo(modes);
        assertThat(modes).extracting(Mode::id, Mode::label, Mode::unasked, Mode::decides, Mode::boundedBy, Mode::safe,
                Mode::hidesPaths).containsExactly(
                        tuple("ask", "Ask before changes", Set.of(Mode.Unasked.READ_COMMAND), Mode.Decider.OWNER,
                                Mode.Bound.OS_SANDBOX, true, true),
                        tuple("folder", "Work in the folder", Set.of(Mode.Unasked.EDIT, Mode.Unasked.READ_COMMAND,
                                Mode.Unasked.CHANGE_COMMAND, Mode.Unasked.OUTSIDE), Mode.Decider.OWNER,
                                Mode.Bound.OS_SANDBOX, false, true));
        assertThat(modes).allSatisfy(mode -> assertThat(mode.description()).contains("Rules and MCP servers you set"
                + " up in Codex CLI", "only when you trusted the project in Codex CLI", "~/.ssh", "~/.codex/auth.json",
                "push over SSH and sign with GPG yourself"));
        assertThat(modes.get(1).description()).contains("~/.m2", "before a commit", "the network", ".git, .codex,"
                + " .agents, .aws, AGENTS.md", "a git hook outside .git");
    }

    @Test
    @Tag("CODEX-20")
    @Tag("CODEX-21")
    void aSessionWorksUnderTheProfileOfTheModeOfItsChat() throws Exception {
        CodexAdapter adapter = start("ok");
        String folder = adapter.startSession("folder").id();
        List<AgentEvent> events = new ArrayList<>();
        adapter.sendMessage(folder, "show-thread", "folder", events::add);
        String safe = adapter.startSession("ask").id();

        assertThat(AppServer.JSON.readTree(answer(events)).path("config").path("default_permissions").asString())
                .startsWith("crawdad-folder-");
        assertThat(profileOf(adapter, safe, "ask", "show-thread")).startsWith("crawdad-default-");
    }

    @Test
    @Tag("CODEX-23")
    @Tag("ADAPTER-36")
    void aChangeOfModeLetsTheThreadGoAndResumesItUnderTheNewProfile() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("folder").id();
        ask(adapter, session, "hello", "folder");

        adapter.dropSessionGrants(session);

        assertThat(profileOf(adapter, session, "ask", "show-resume")).startsWith("crawdad-default-");
        // The stand-in names each method once, in the order it first got it.
        assertThat(answer(ask(adapter, session, "show-methods", "ask")).split(",")).endsWith("thread/start",
                "model/list", "turn/start", "thread/unsubscribe", "thread/resume");
    }

    @Test
    @Tag("CODEX-23")
    void aThreadCodexDoesNotCloseInTimeFailsTheDropAndTheNextDropTriesAgain() throws Exception {
        CodexAdapter adapter = start("no-close", new CodexAdapter.Timeouts(Duration.ofSeconds(10),
                Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofMillis(300)));
        String session = adapter.startSession("folder").id();

        assertThatThrownBy(() -> adapter.dropSessionGrants(session)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Codex did not close the thread of this session within 0 seconds; the next text tries"
                        + " again");
        assertThatThrownBy(() -> adapter.dropSessionGrants(session)).isInstanceOf(IllegalStateException.class);
        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo("thread-1,thread-1");
    }

    @Test
    @Tag("CODEX-23")
    @Tag("CODEX-18")
    void aThreadAnotherProgramTookAfterADropMakesTheSessionBusyAndKeepsTrying() throws Exception {
        CodexAdapter adapter = start("busy-after-close");
        String session = adapter.startSession("folder").id();

        adapter.dropSessionGrants(session);

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> ask(adapter, session, "hello", "ask")).isInstanceOf(IllegalStateException.class)
                    .hasMessage("Codex CLI has the thread of this session open elsewhere");
        }
    }

    @Test
    @Tag("CODEX-23")
    void aSessionWithoutAThreadHasNoGrantsToDrop() throws Exception {
        CodexAdapter adapter = start("thread-error");
        String session = adapter.startSession("folder").id();

        adapter.dropSessionGrants(session);

        assertThatThrownBy(() -> adapter.dropSessionGrants("unknown")).isInstanceOf(IllegalArgumentException.class);
    }

    /** The profile the stand-in was asked for, as {@code show} tells it, when {@code session} sends it in {@code mode}. */
    private static String profileOf(CodexAdapter adapter, String session, String mode, String show) {
        return AppServer.JSON.readTree(answer(ask(adapter, session, show, mode))).path("config")
                .path("default_permissions").asString();
    }

    @Test
    @Tag("CODEX-5")
    void aResumedThreadThatWouldNotAskTheOwnerIsLetGo() throws Exception {
        CodexAdapter adapter = start("ok");

        String session = adapter.resumeSession("thread-auto", "default");

        assertThatThrownBy(() -> ask(adapter, session, "hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Codex would not leave its requests for approval to the owner: approvalsReviewer is "
                        + "auto_review; check the requirements of Codex CLI");
        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo("thread-auto");
    }

    @Test
    @Tag("ADAPTER-25")
    @Tag("CODEX-18")
    void noThreadIsLookedForButTheOneTheServiceNames() throws Exception {
        CodexAdapter adapter = start("ok");
        SessionStart first = adapter.startSession("default");
        adapter.endSession(first.id());
        String resumed = adapter.resumeSession(first.externalId().orElseThrow(), "default");

        assertThat(answer(ask(adapter, resumed, "show-methods")).split(",")).containsExactly("initialize",
                "account/read", "config/read", "thread/start", "model/list", "thread/unsubscribe", "thread/resume",
                "turn/start");
    }

    @Test
    @Tag("CODEX-4")
    void eachSessionIsAThreadOfItsOwn() throws Exception {
        CodexAdapter adapter = start("ok");

        String first = adapter.startSession("default").id();
        String second = adapter.startSession("default").id();

        assertThat(first).isNotEqualTo(second);
        assertThat(answer(ask(adapter, first, "a"))).isEqualTo("You said: a");
        assertThat(answer(ask(adapter, second, "b"))).isEqualTo("You said: b");
    }

    @Test
    @Tag("CODEX-2")
    void codexRunsInItsOwnFolderAndItsThreadsInTheWorkingFolder() throws Exception {
        CodexAdapter adapter = start("ok");

        assertThat(Path.of(answer(adapter, "show-cwd")).toRealPath()).isEqualTo(processes.toRealPath());
        assertThat(AppServer.JSON.readTree(answer(adapter, "show-thread")).path("cwd").asString())
                .isEqualTo(workingDirectory.toString());
    }

    @Test
    @Tag("CODEX-9")
    void theExperimentalApiIsNeverAskedFor() throws Exception {
        CodexAdapter adapter = start("ok");

        JsonNode initialize = AppServer.JSON.readTree(answer(adapter, "show-initialize"));

        assertThat(initialize.path("clientInfo").path("name").asString()).isEqualTo("crawdad");
        assertThat(initialize.toString()).doesNotContain("experimental");
    }

    @Test
    @Tag("CODEX-9")
    void otherNotificationsAndTheErrorOutputAreNotPartOfTheAnswer() throws Exception {
        CodexAdapter adapter = start("ok");

        assertThat(answer(adapter, "hello")).isEqualTo("You said: hello");
    }

    @ParameterizedTest
    @Tag("CODEX-8")
    @CsvSource(delimiter = '|', textBlock = """
            execCommandApproval                   | {"result":{"decision":"denied"}}
            applyPatchApproval                    | {"result":{"decision":"denied"}}
            """)
    void theOlderRequestsForApprovalAreDenied(String request, String reply) throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), request);

        assertThat(AppServer.JSON.readTree(answer(events))).isEqualTo(AppServer.JSON.readTree(reply));
        assertThat(events).noneMatch(AgentEvent.ApprovalRequest.class::isInstance);
    }

    @ParameterizedTest
    @Tag("CODEX-8")
    @Tag("CODEX-12")
    @Tag("ADAPTER-15")
    @CsvSource(delimiter = '|', textBlock = """
            item/commandExecution/requestApproval | accept           | {"result":{"decision":"accept"}}
            item/commandExecution/requestApproval | acceptForSession | {"result":{"decision":"acceptForSession"}}
            item/commandExecution/requestApproval | decline          | {"result":{"decision":"decline"}}
            item/commandExecution/requestApproval | cancel           | {"result":{"decision":"cancel"}}
            item/fileChange/requestApproval       | accept           | {"result":{"decision":"accept"}}
            item/fileChange/requestApproval       | acceptForSession | {"result":{"decision":"acceptForSession"}}
            item/fileChange/requestApproval       | decline          | {"result":{"decision":"decline"}}
            item/fileChange/requestApproval       | cancel           | {"result":{"decision":"cancel"}}
            item/permissions/requestApproval      | turn             | {"result":{"permissions":{"network":{"enabled":true},"fileSystem":{"read":null,"write":["/work/out"]}},"scope":"turn"}}
            item/permissions/requestApproval      | session          | {"result":{"permissions":{"network":{"enabled":true},"fileSystem":{"read":null,"write":["/work/out"]}},"scope":"session"}}
            item/permissions/requestApproval      | decline          | {"result":{"permissions":{}}}
            """)
    void codexGetsTheOwnersChoice(String request, String option, String reply) throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        List<AgentEvent> events = askAnswering(adapter, session, request, option);

        assertThat(AppServer.JSON.readTree(answer(events))).isEqualTo(AppServer.JSON.readTree(reply));
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-12")
    @Tag("CODEX-13")
    void aCommandIsShownWithItsFolderAndReasonAndTheFourOptionsOnly() throws Exception {
        CodexAdapter adapter = start("ok");

        AgentEvent.ApprovalRequest request = requestOf(askAnswering(adapter, adapter.startSession("default").id(),
                "item/commandExecution/requestApproval", "decline"));

        assertThat(request.kind()).isEqualTo(AgentEvent.ToolKind.EXECUTE);
        assertThat(request.toolId()).isEqualTo("item-0");
        assertThat(request.title()).isEqualTo("Run touch hello.txt");
        assertThat(request.details()).isEqualTo("Command: touch hello.txt\nFolder: /work\nReason: May I create hello.txt?");
        // Codex proposes an amendment of its exec policy too; it is never offered.
        assertThat(request.options()).extracting(AgentEvent.Option::id)
                .containsExactly("accept", "acceptForSession", "decline", "cancel");
        assertThat(request.options()).extracting(AgentEvent.Option::label)
                .containsExactly("Allow", "Allow for this session", "Decline", "Decline and stop");
        assertThat(request.options()).extracting(AgentEvent.Option::kind).containsExactly(
                AgentEvent.OptionKind.ALLOW_ONCE, AgentEvent.OptionKind.ALLOW_ALWAYS,
                AgentEvent.OptionKind.REJECT_ONCE, AgentEvent.OptionKind.REJECT_ONCE);
    }

    @ParameterizedTest
    @Tag("CODEX-13")
    @CsvSource(delimiter = '|', textBlock = """
            network      | Allow network access to example.com (https)       | Network: example.com (https)/Command: touch hello.txt/Folder: _work/Reason: May I create hello.txt?
            network-only | Allow network access to example.com (https)       | Network: example.com (https)
            stdin        | Send input to a running command: touch hello.txt  | Command: touch hello.txt/Folder: _work/Reason: May I create hello.txt?
            """)
    void accessToAHostAndInputForACommandAreNotShownAsACommandToRun(String extra, String title, String details)
            throws Exception {
        CodexAdapter adapter = start("ok");

        AgentEvent.ApprovalRequest request = requestOf(askAnswering(adapter, adapter.startSession("default").id(),
                "item/commandExecution/requestApproval?" + extra, "decline"));

        assertThat(request.kind()).isEqualTo(AgentEvent.ToolKind.EXECUTE);
        assertThat(request.title()).isEqualTo(title);
        assertThat(request.details()).isEqualTo(details.replace('/', '\n').replace('_', '/'));
    }

    @Test
    @Tag("CODEX-13")
    void aChangeOfFilesShowsTheFolderItAlsoOpensForWriting() throws Exception {
        CodexAdapter adapter = start("ok");

        AgentEvent.ApprovalRequest request = requestOf(askAnswering(adapter, adapter.startSession("default").id(),
                "item/fileChange/requestApproval?root", "decline"));

        assertThat(request.details()).startsWith("Reason: May I write hello.txt?\n"
                + "Also allows writing for the rest of the session in: /work/out\nhello.txt (add)\n");
    }

    @Test
    @Tag("CODEX-13")
    void aChangeOfFilesIsShownWithEveryPathAndDiffOfItsItem() throws Exception {
        CodexAdapter adapter = start("ok");

        AgentEvent.ApprovalRequest request = requestOf(askAnswering(adapter, adapter.startSession("default").id(),
                "item/fileChange/requestApproval", "decline"));

        assertThat(request.kind()).isEqualTo(AgentEvent.ToolKind.EDIT);
        assertThat(request.toolId()).isEqualTo("item-0");
        assertThat(request.title()).isEqualTo("Change hello.txt, old.txt");
        assertThat(request.details()).isEqualTo(
                "Reason: May I write hello.txt?\nhello.txt (add)\n+hello\nold.txt (update to new.txt)\n-a\n+b");
        assertThat(request.options()).extracting(AgentEvent.Option::id)
                .containsExactly("accept", "acceptForSession", "decline", "cancel");
    }

    @Test
    @Tag("CODEX-12")
    @Tag("CODEX-13")
    void morePermissionsAreShownWithTheFoldersAndTheNetwork() throws Exception {
        CodexAdapter adapter = start("ok");

        AgentEvent.ApprovalRequest request = requestOf(askAnswering(adapter, adapter.startSession("default").id(),
                "item/permissions/requestApproval", "decline"));

        assertThat(request.kind()).isEqualTo(AgentEvent.ToolKind.OTHER);
        assertThat(request.title()).isEqualTo("Allow more permissions");
        assertThat(request.details()).isEqualTo(
                "Folder: /work\nReason: May I reach the network?\nWrite: /work/out\nNetwork: access to the network");
        assertThat(request.options()).extracting(AgentEvent.Option::id).containsExactly("turn", "session", "decline");
        assertThat(request.options()).extracting(AgentEvent.Option::kind).containsExactly(
                AgentEvent.OptionKind.ALLOW_ONCE, AgentEvent.OptionKind.ALLOW_ALWAYS, AgentEvent.OptionKind.REJECT_ONCE);
    }

    @Test
    @Tag("CODEX-11")
    @Tag("MSG-19")
    @Tag("ADAPTER-15")
    void aRequestWaitsForTheOwnerLongerThanTheSilenceLimitAndNothingIsSentWithoutAnAnswer() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<Void> turn = java.util.concurrent.CompletableFuture.runAsync(
                () -> adapter.sendMessage(session, "item/commandExecution/requestApproval", "default", events::add));
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (events.stream().noneMatch(AgentEvent.ApprovalRequest.class::isInstance)) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(10);
        }

        // Twice the silence limit: the turn neither fails nor is interrupted, and Codex has got no reply.
        Thread.sleep(2 * SHORT.turnSilence().toMillis() + 500);
        assertThat(turn).isNotDone();
        assertThat(events).noneMatch(AgentEvent.Delta.class::isInstance);

        adapter.answer(session, requestOf(events).requestId(), "accept");
        turn.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(AppServer.JSON.readTree(answer(events)))
                .isEqualTo(AppServer.JSON.readTree("{\"result\":{\"decision\":\"accept\"}}"));
    }

    @ParameterizedTest
    @Tag("CODEX-14")
    @Tag("MSG-21")
    @CsvSource({"accept, done", "decline, declined"})
    void commandsAndChangesOfFilesAreToolCallsAndOtherItemsAreNot(String option, String commandEnd) throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = askAnswering(adapter, adapter.startSession("default").id(), "tools", option);

        String messageId = events.getFirst().messageId();
        AgentEvent.ApprovalRequest request = requestOf(events);
        assertThat(events).filteredOn(event -> event instanceof AgentEvent.ToolCall
                || event instanceof AgentEvent.ApprovalRequest).containsExactly(
                new AgentEvent.ToolCall(messageId, "cmd-1", AgentEvent.ToolKind.EXECUTE, "touch hello.txt",
                        AgentEvent.ToolStatus.RUNNING),
                request,
                new AgentEvent.ToolCall(messageId, "cmd-1", AgentEvent.ToolKind.EXECUTE, "touch hello.txt",
                        AgentEvent.ToolStatus.valueOf(commandEnd.toUpperCase(java.util.Locale.ROOT))),
                // No request was open for it: Codex declined it by itself.
                new AgentEvent.ToolCall(messageId, "fc-1", AgentEvent.ToolKind.EDIT, "a.txt, b.txt",
                        AgentEvent.ToolStatus.RUNNING),
                new AgentEvent.ToolCall(messageId, "fc-1", AgentEvent.ToolKind.EDIT, "a.txt, b.txt",
                        AgentEvent.ToolStatus.DECLINED),
                new AgentEvent.ToolCall(messageId, "cmd-2", AgentEvent.ToolKind.EXECUTE, "false",
                        AgentEvent.ToolStatus.RUNNING),
                new AgentEvent.ToolCall(messageId, "cmd-2", AgentEvent.ToolKind.EXECUTE, "false",
                        AgentEvent.ToolStatus.FAILED));
        assertThat(request.toolId()).isEqualTo("cmd-1");
        // The MCP tool call becomes no event.
        assertThat(events).filteredOn(AgentEvent.ToolCall.class::isInstance)
                .noneMatch(event -> ((AgentEvent.ToolCall) event).toolId().equals("mcp-1"));
        assertThat(answer(events)).isEqualTo("Done.");
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    /** {@code S-PIC-8}. */
    @Test
    @Tag("CODEX-27")
    @Tag("ADAPTER-56")
    void aGeneratedPictureIsReportedWhereItCameAndAFailedOrViewedOneIsNot() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession("default").id(), "draw");

        String messageId = events.getFirst().messageId();
        assertThat(events).containsExactly(new AgentEvent.Start(messageId),
                new AgentEvent.Delta(messageId, "Here it is."),
                new AgentEvent.PictureMade(messageId, new byte[] {1, 2, 3}, "/codex/cat.png"),
                new AgentEvent.PictureMade(messageId, null, null),
                new AgentEvent.PictureMade(messageId, null, null),
                new AgentEvent.End(messageId));
    }

    /** Runs {@code text} on another thread; returns once the answer has started, or its request is shown. */
    private static java.util.concurrent.CompletableFuture<Void> inBackground(CodexAdapter adapter, String session,
            String text, List<AgentEvent> events, Class<? extends AgentEvent> until) throws InterruptedException {
        java.util.concurrent.CompletableFuture<Void> turn = java.util.concurrent.CompletableFuture.runAsync(
                () -> adapter.sendMessage(session, text, "default", events::add));
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (events.stream().noneMatch(until::isInstance)) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(10);
        }
        return turn;
    }

    @Test
    @Tag("CODEX-15")
    @Tag("ADAPTER-18")
    void stoppingDuringARequestCancelsItInterruptsTheTurnAndEndsTheAnswerAsStopped() throws Exception {
        CodexAdapter adapter = start("ok");
        assertThat(adapter.canStop()).isTrue();
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<Void> turn =
                inBackground(adapter, session, "stoppable", events, AgentEvent.ApprovalRequest.class);
        AgentEvent.ApprovalRequest request = requestOf(events);

        adapter.stop(session);
        turn.get(10, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(events).contains(new AgentEvent.ApprovalClosed(request.messageId(), request.requestId()));
        assertThat(events.getLast()).isEqualTo(new AgentEvent.Stopped(request.messageId()));
        assertThat(answer(events)).isEmpty();
        // Codex got turn/interrupt for this turn; an answer that comes late changes nothing.
        adapter.answer(session, request.requestId(), "accept");
        JsonNode interrupt = AppServer.JSON.readTree(answer(ask(adapter, session, "show-interrupt")));
        assertThat(interrupt.path("turnId").asString()).isNotEmpty();
    }

    @Test
    @Tag("CODEX-15")
    void stoppingATurnWithoutARequestInterruptsIt() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<Void> turn =
                inBackground(adapter, session, "stoppable-plain", events, AgentEvent.Start.class);

        adapter.stop(session);
        turn.get(10, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(events.getLast()).isInstanceOf(AgentEvent.Stopped.class);
        assertThat(answer(ask(adapter, session, "hello")))
                .isEqualTo("You said: hello");
    }

    @Test
    @Tag("CODEX-15")
    void aStopWithoutATurnDoesNothing() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        adapter.stop(session);
        adapter.stop("no-such-session");

        assertThat(answer(ask(adapter, session, "hello"))).isEqualTo("You said: hello");
    }

    @Test
    @Tag("CODEX-7")
    void anInterruptedTurnThatWasNotStoppedStillFails() throws Exception {
        CodexAdapter adapter = start("ok");

        assertThatThrownBy(() -> ask(adapter, adapter.startSession("default").id(), "interrupted"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("interrupted");
    }

    @Test
    @Tag("CODEX-15")
    @Tag("ADAPTER-14")
    void endingASessionStopsItsTurnUnsubscribesItsThreadAndForgetsIt() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<Void> turn =
                inBackground(adapter, session, "stoppable", events, AgentEvent.ApprovalRequest.class);

        adapter.endSession(session);
        turn.get(10, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(events.getLast()).isInstanceOf(AgentEvent.Stopped.class);
        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo("thread-1");
        assertThatThrownBy(() -> ask(adapter, session, "hello")).isInstanceOf(IllegalArgumentException.class);
        adapter.endSession(session);
    }

    @Test
    @Tag("CODEX-15")
    @Tag("SES-13")
    void aThreadIsLetGoOnlyOnceItsTurnHasEnded() throws Exception {
        // Codex tells the end of a turn to those subscribed to its thread only; without it the turn would wait on.
        CodexAdapter adapter = start("ok");
        SessionStart first = adapter.startSession("default");
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<Void> turn =
                inBackground(adapter, first.id(), "stoppable-plain", events, AgentEvent.Start.class);

        adapter.endSession(first.id());
        turn.get(5, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(events.getLast()).isInstanceOf(AgentEvent.Stopped.class);
        String resumed = adapter.resumeSession(first.externalId().orElseThrow(), "default");
        assertThat(answer(ask(adapter, resumed, "hello"))).isEqualTo("You said: hello");
        assertThat(answer(ask(adapter, resumed, "show-unsubscribed"))).isEqualTo("thread-1");
    }

    @Test
    @Tag("CODEX-11")
    @Tag("CODEX-15")
    void aStopThatCodexNeverConfirmsEndsTheAnswerAllTheSame() throws Exception {
        CodexAdapter adapter = start("ok", new CodexAdapter.Timeouts(Duration.ofSeconds(20), Duration.ofSeconds(1),
                Duration.ofMinutes(5)));
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CompletableFuture<Void> turn =
                inBackground(adapter, session, "stop-unheard", events, AgentEvent.Start.class);

        adapter.stop(session);
        turn.get(5, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(events.getLast()).isInstanceOf(AgentEvent.Stopped.class);
        assertThat(answer(ask(adapter, session, "hello"))).isEqualTo("You said: hello");
    }

    @Test
    @Tag("ADAPTER-14")
    void endingASessionWithoutATurnOnlyUnsubscribesItsThread() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        adapter.endSession(session);

        assertThat(answer(adapter, "show-unsubscribed")).isEqualTo("thread-1");
    }

    @Test
    @Tag("MSG-19")
    void aRequestCodexClosesIsClosedForTheOwner() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        List<AgentEvent> events = ask(adapter, session, "close:item/commandExecution/requestApproval");

        AgentEvent.ApprovalRequest request = requestOf(events);
        assertThat(events).contains(new AgentEvent.ApprovalClosed(request.messageId(), request.requestId()));
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
        // An answer that comes after it changes nothing.
        adapter.answer(session, request.requestId(), "accept");
        assertThat(answer(adapter, "hello")).isEqualTo("You said: hello");
    }

    @Test
    @Tag("MSG-3")
    void anotherSessionOrAnUnknownOptionCannotAnswer() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        String other = adapter.startSession("default").id();
        List<AgentEvent> events = new java.util.concurrent.CopyOnWriteArrayList<>();

        adapter.sendMessage(session, "item/commandExecution/requestApproval", "default", event -> {
            events.add(event);
            if (event instanceof AgentEvent.ApprovalRequest request) {
                adapter.answer(other, request.requestId(), "accept");
                adapter.answer("no-such-session", request.requestId(), "accept");
                adapter.answer(session, request.requestId(), "turn");
                adapter.answer(session, "no-such-request", "accept");
                adapter.answer(session, request.requestId(), "decline");
                adapter.answer(session, request.requestId(), "accept");
            }
        });

        assertThat(AppServer.JSON.readTree(answer(events)))
                .isEqualTo(AppServer.JSON.readTree("{\"result\":{\"decision\":\"decline\"}}"));
    }

    @ParameterizedTest
    @Tag("CODEX-8")
    @CsvSource({"item/tool/requestUserInput", "mcpServer/elicitation/request", "item/tool/call",
            "account/chatgptAuthTokens/refresh", "attestation/generate"})
    void everyOtherRequestGetsAnError(String request) throws Exception {
        CodexAdapter adapter = start("ok");

        JsonNode reply = AppServer.JSON.readTree(answer(adapter, request));

        assertThat(reply.has("result")).isFalse();
        assertThat(reply.path("error").path("code").asInt()).isEqualTo(AppServer.METHOD_NOT_FOUND);
        assertThat(reply.path("error").path("message").asString()).contains(request);
    }

    @Test
    @Tag("CODEX-7")
    void aTurnThatFailsFailsTheText() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "fail")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("failed");
        assertThat(answer(ask(adapter, session, "again"))).isEqualTo("You said: again");
    }

    @Test
    @Tag("CODEX-7")
    void aTurnCodexDoesNotStartFailsTheText() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "reject")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("turn rejected");
        assertThat(answer(ask(adapter, session, "again"))).isEqualTo("You said: again");
    }

    @Test
    @Tag("CODEX-7")
    void afterCodexStopsEveryTextFails() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new ArrayList<>();

        assertThatThrownBy(() -> adapter.sendMessage(session, "die", "default", events::add))
                .isInstanceOf(IllegalStateException.class);
        assertThat(events.getFirst()).isInstanceOf(AgentEvent.Start.class);
        assertThat(events).noneMatch(AgentEvent.End.class::isInstance);

        assertThatThrownBy(() -> ask(adapter, session, "again")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stopped");
        String later = adapter.startSession("default").id();
        assertThatThrownBy(() -> ask(adapter, later, "hello")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Tag("CODEX-7")
    void aSessionWithoutAThreadFailsItsTexts() throws Exception {
        CodexAdapter adapter = start("thread-error");
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "hello")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("thread");
    }

    @Test
    @Tag("CODEX-11")
    void aTurnCodexGoesSilentOnFailsAndIsInterrupted() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "hang")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("the turn is stopped");

        JsonNode interrupt = AppServer.JSON.readTree(answer(ask(adapter, session, "show-interrupt")));
        assertThat(interrupt.path("turnId").asString()).isEqualTo("turn-1");
        assertThat(interrupt.path("threadId").asString()).startsWith("thread-");
    }

    @Test
    @Tag("CODEX-11")
    void whatCodexSendsLateAboutAFailedTurnIsNotPartOfTheNextAnswer() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession("default").id();
        assertThatThrownBy(() -> ask(adapter, session, "hang")).isInstanceOf(IllegalStateException.class);

        // The stand-in sends a part and the interrupted end of the old turn right after it accepts this one.
        List<AgentEvent> next = ask(adapter, session, "hello");

        assertThat(answer(next)).isEqualTo("You said: hello");
        assertThat(next.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-11")
    void aTurnCodexDoesNotAcceptInTimeFails() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);

        assertThatThrownBy(() -> ask(adapter, adapter.startSession("default").id(), "no-turn"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("did not answer turn/start");
    }

    @Test
    @Tag("CODEX-11")
    void aTurnCodexAcceptsTooLateIsStopped() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession("default").id();
        assertThatThrownBy(() -> ask(adapter, session, "late-turn")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("did not answer turn/start");

        // The stand-in reads the next text before turn/interrupt when both wait for it: asked until it got one.
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String interrupt = answer(ask(adapter, session, "show-interrupt"));
        while (interrupt.equals("null") && System.nanoTime() < deadline) {
            interrupt = answer(ask(adapter, session, "show-interrupt"));
        }

        assertThat(AppServer.JSON.readTree(interrupt).path("turnId").asString("")).isEqualTo("turn-1");
    }

    @Test
    @Tag("CODEX-11")
    void aThreadCodexDoesNotStartInTimeFailsTheTextsOfItsSession() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("thread-silent"), processes, workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, session, "hello")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("thread");
    }

    @Test
    void anUnknownSessionOrAnEmptyTextIsRefused() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> ask(adapter, "nobody", "hello")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ask(adapter, session, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("CODEX-10")
    void itExecutesRepositoryConfiguration() throws Exception {
        assertThat(start("ok").executesRepositoryConfiguration()).isTrue();
    }

    @Test
    @Tag("CODEX-24")
    void itListsWhatCodexReadsWithTheVersionOfCodexAndTheMarkersOfTheOwner() throws Exception {
        // The stand-in says it is version 0.0.0 and names .hg as the marker of a root and CLAUDE.md as a fallback.
        Files.createDirectory(workingDirectory.resolve(".hg"));
        Files.writeString(workingDirectory.resolve("CLAUDE.md"), "Be brief.");
        Path inner = Files.createDirectories(workingDirectory.resolve("module"));
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), processes, inner, PLACES, HOME, TIMEOUT);
        started.add(adapter);

        assertThat(adapter.repositoryConfiguration()).extracting(ConfigurationItem::path, ConfigurationItem::kind,
                ConfigurationItem::name).containsExactly(
                        org.assertj.core.groups.Tuple.tuple("../CLAUDE.md", ConfigurationItem.Kind.INSTRUCTIONS, null),
                        org.assertj.core.groups.Tuple.tuple(".", ConfigurationItem.Kind.SETTINGS, "Codex 0.0.0"));
    }

    @ParameterizedTest
    @Tag("CODEX-24")
    @CsvSource(delimiter = '|', value = {
            "crawdad/0.180.0 (Ubuntu 26.10.0; x86_64) VTE/8401 (crawdad; 0.1.0)|0.180.0",
            "stand-in/0.0.0|0.0.0", "codex|unknown", "|unknown"})
    void theVersionOfCodexIsTheOneOfItsUserAgent(String userAgent, String version) {
        assertThat(CodexAdapter.codexVersion(userAgent == null ? "" : userAgent)).isEqualTo(version);
    }

    @Test
    @Tag("CODEX-3")
    void codexThatIsNotSignedInRefusesTheStart() {
        assertThatThrownBy(() -> start("not-signed-in")).isInstanceOf(AdapterStartException.class)
                .hasMessage("Codex CLI is not signed in; sign in with an API key: " + CodexAdapter.SIGN_IN);
    }

    @Test
    @Tag("CODEX-3")
    void codexThatAnswersInitializeWithAnErrorRefusesTheStart() {
        assertThatThrownBy(() -> start("init-error")).isInstanceOf(AdapterStartException.class)
                .hasMessageContaining("initialize failed: unsupported client")
                .hasMessageContaining("check that codex app-server runs");
    }

    @Test
    @Tag("CODEX-3")
    void codexThatEndsAtOnceRefusesTheStart() {
        assertThatThrownBy(() -> start("exit")).isInstanceOf(AdapterStartException.class)
                .hasMessageContaining("stopped before it answered initialize");
    }

    @Test
    @Tag("CODEX-3")
    void codexThatDoesNotAnswerRefusesTheStartAndIsStopped() throws Exception {
        long before = ProcessHandle.current().children().count();

        assertThatThrownBy(() -> CodexAdapter.start(standIn("silent"), processes, workingDirectory,
                new CodexAdapter.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(2))))
                .isInstanceOf(AdapterStartException.class)
                .hasMessage("Codex CLI did not answer initialize within 2 seconds; check that codex app-server runs");
        assertThat(ProcessHandle.current().children().filter(ProcessHandle::isAlive).count()).isEqualTo(before);
    }

    @Test
    @Tag("CODEX-3")
    void aCommandThatCannotRunRefusesTheStart() throws IOException {
        Path notExecutable = Files.writeString(workingDirectory.resolve("codex"), "");

        assertThatThrownBy(() -> CodexAdapter.start(List.of(notExecutable.toString(), "app-server"), processes, workingDirectory,
                TIMEOUT)).isInstanceOf(AdapterStartException.class)
                .hasMessageStartingWith("Codex CLI could not be started as " + notExecutable + " app-server");
    }

    private static final Picture ONE = new Picture("image/png", new byte[] {1, 2, 3});
    private static final Picture TWO = new Picture("image/webp", new byte[] {4, 5});

    /** The input of the turn that {@code answer} tells back. */
    private static String input(List<AgentEvent> events) {
        return AppServer.JSON.readTree(answer(events)).path("input").toString();
    }

    /** Gives a picture until the adapter answers {@code NOT_SUPPORTED}: the models come in the background. */
    private static boolean refusesSoon(CodexAdapter adapter, String session) throws InterruptedException {
        for (int attempt = 0; attempt < 500; attempt++) {
            if (adapter.givePictures(session, List.of(ONE)) == PicturesOutcome.NOT_SUPPORTED) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    /** {@code S-CODEX-14}. */
    @Test
    @Tag("CODEX-25")
    @Tag("ADAPTER-53")
    void picturesGoWithTheNextTextOnlyInTheirOrder() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();

        assertThat(adapter.givePictures(session, List.of(TWO, ONE))).isEqualTo(PicturesOutcome.TAKEN);

        assertThat(input(ask(adapter, session, "show-turn"))).isEqualTo("[{\"type\":\"text\",\"text\":\"show-turn\"},"
                + "{\"type\":\"image\",\"url\":\"data:image/webp;base64,BAU=\"},"
                + "{\"type\":\"image\",\"url\":\"data:image/png;base64,AQID\"}]");
        assertThat(input(ask(adapter, session, "show-turn")))
                .isEqualTo("[{\"type\":\"text\",\"text\":\"show-turn\"}]");
    }

    @Test
    @Tag("CODEX-25")
    @Tag("ADAPTER-53")
    void picturesGoWithoutATextAndAnEmptyMessageDoesNot() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.resumeSession("thread-kept", "default");
        adapter.givePictures(session, List.of(ONE));

        assertThat(input(ask(adapter, session, "")))
                .isEqualTo("[{\"type\":\"image\",\"url\":\"data:image/png;base64,AQID\"}]");
        assertThatThrownBy(() -> ask(adapter, session, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("ADAPTER-52")
    @Tag("ADAPTER-53")
    void picturesAreReplacedDroppedAndForgottenWithAFailedText() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        adapter.givePictures(session, List.of(ONE));
        adapter.givePictures(session, List.of(TWO));
        assertThat(input(ask(adapter, session, "show-turn"))).contains("BAU=").doesNotContain("AQID");

        adapter.givePictures(session, List.of(ONE));
        adapter.givePictures(session, List.of());
        assertThat(input(ask(adapter, session, "show-turn"))).doesNotContain("image");

        adapter.givePictures(session, List.of(ONE));
        assertThatThrownBy(() -> ask(adapter, session, "reject")).isInstanceOf(IllegalStateException.class);
        assertThat(input(ask(adapter, session, "show-turn"))).doesNotContain("image");
        assertThatThrownBy(() -> adapter.givePictures("no-such-session", List.of(ONE)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** The service writes the failure of a text to its log. */
    @Test
    @Tag("ADAPTER-54")
    @Tag("CODEX-7")
    void aRefusalThatRepeatsAPictureIsToldWithoutIt() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession("default").id();
        adapter.givePictures(session, List.of(ONE));

        assertThatThrownBy(() -> ask(adapter, session, "reject-picture")).isInstanceOf(IllegalStateException.class)
                .hasMessage("Codex did not start the turn: it refused a picture").hasNoCause();
    }

    @Test
    @Tag("CODEX-26")
    @Tag("ADAPTER-52")
    void aModelWithoutPicturesGetsNone() throws Exception {
        CodexAdapter adapter = start("words-only");
        String session = adapter.startSession("default").id();

        assertThat(refusesSoon(adapter, session)).isTrue();

        assertThat(input(ask(adapter, session, "show-turn"))).doesNotContain("image");
    }

    @Test
    @Tag("CODEX-26")
    void theModelIsThatOfTheThreadAlsoResumedOrChanged() throws Exception {
        CodexAdapter adapter = start("ok");
        String resumed = adapter.resumeSession("thread-words", "default");
        assertThat(refusesSoon(adapter, resumed)).isTrue();
        String session = adapter.startSession("default").id();
        assertThat(adapter.givePictures(session, List.of(ONE))).isEqualTo(PicturesOutcome.TAKEN);

        ask(adapter, session, "switch-model");

        assertThat(adapter.givePictures(session, List.of(ONE))).isEqualTo(PicturesOutcome.NOT_SUPPORTED);
    }

    /** Without the list, a model is taken to support pictures, and nothing waits for it. */
    @ParameterizedTest
    @ValueSource(strings = {"no-models", "mute-models"})
    @Tag("CODEX-26")
    void withoutAListOfModelsPicturesAreSent(String mode) throws Exception {
        CodexAdapter adapter = start(mode, SHORT);
        String session = adapter.startSession("default").id();
        adapter.givePictures(session, List.of(ONE));

        assertThat(input(ask(adapter, session, "show-turn"))).contains("AQID");
        // Past the limit for an answer of Codex.
        Thread.sleep(1200);
        assertThat(adapter.givePictures(session, List.of(ONE))).isEqualTo(PicturesOutcome.TAKEN);
    }
}
