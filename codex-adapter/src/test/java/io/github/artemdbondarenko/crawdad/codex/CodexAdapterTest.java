package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.AdapterStartException;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

/** The adapter against {@link StandInCodex}, which speaks the protocol of {@code codex app-server}. */
class CodexAdapterTest {

    private static final CodexAdapter.Timeouts TIMEOUT = new CodexAdapter.Timeouts(Duration.ofSeconds(20),
            Duration.ofSeconds(20), Duration.ofSeconds(20));

    /** Short limits for the tests of a Codex that stops talking. */
    private static final CodexAdapter.Timeouts SHORT = new CodexAdapter.Timeouts(Duration.ofSeconds(20),
            Duration.ofSeconds(1), Duration.ofSeconds(1));

    @TempDir
    Path workingDirectory;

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
        CodexAdapter adapter = CodexAdapter.start(standIn(mode), workingDirectory, TIMEOUT);
        started.add(adapter);
        return adapter;
    }

    private static List<AgentEvent> ask(CodexAdapter adapter, String session, String text) {
        List<AgentEvent> events = new ArrayList<>();
        adapter.sendMessage(session, text, events::add);
        return events;
    }

    private static String answer(List<AgentEvent> events) {
        return events.stream().filter(AgentEvent.Delta.class::isInstance).map(AgentEvent.Delta.class::cast)
                .map(AgentEvent.Delta::text).collect(Collectors.joining());
    }

    private static String answer(CodexAdapter adapter, String text) {
        return answer(ask(adapter, adapter.startSession(), text));
    }

    @Test
    @Tag("CODEX-2")
    @Tag("CODEX-6")
    void aTextIsAnsweredInPartsBetweenAStartAndAnEnd() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession(), "hello");

        String messageId = events.getFirst().messageId();
        assertThat(events).containsExactly(new AgentEvent.Start(messageId), new AgentEvent.Delta(messageId, "You said:"),
                new AgentEvent.Delta(messageId, " hello"), new AgentEvent.End(messageId));
    }

    @Test
    @Tag("CODEX-6")
    void twoMessagesOfATurnAreSeparatedByAnEmptyLine() throws Exception {
        CodexAdapter adapter = start("ok");

        List<AgentEvent> events = ask(adapter, adapter.startSession(), "two");

        assertThat(events).filteredOn(AgentEvent.Delta.class::isInstance).extracting(e -> ((AgentEvent.Delta) e).text())
                .containsExactly("I will look.", "\n\n", "It is ", "done.");
        assertThat(events.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-6")
    void eachTextOfASessionGetsItsOwnAnswer() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession();

        List<AgentEvent> first = ask(adapter, session, "one");
        List<AgentEvent> second = ask(adapter, session, "two");

        assertThat(answer(first)).isEqualTo("You said: one");
        assertThat(answer(second)).isEqualTo("I will look.\n\nIt is done.");
        assertThat(first.getFirst().messageId()).isNotEqualTo(second.getFirst().messageId());
    }

    @Test
    @Tag("CODEX-4")
    @Tag("CODEX-5")
    void aSessionIsAReadOnlyThreadThatAsksInTheWorkingFolder() throws Exception {
        CodexAdapter adapter = start("ok");

        JsonNode thread = AppServer.JSON.readTree(answer(adapter, "show-thread"));

        assertThat(thread.path("cwd").asString()).isEqualTo(workingDirectory.toString());
        assertThat(thread.path("sandbox").asString()).isEqualTo("read-only");
        assertThat(thread.path("approvalPolicy").asString()).isEqualTo("on-request");
        assertThat(thread.path("ephemeral").asBoolean()).isTrue();
    }

    @Test
    @Tag("CODEX-4")
    void eachSessionIsAThreadOfItsOwn() throws Exception {
        CodexAdapter adapter = start("ok");

        String first = adapter.startSession();
        String second = adapter.startSession();

        assertThat(first).isNotEqualTo(second);
        assertThat(answer(ask(adapter, first, "a"))).isEqualTo("You said: a");
        assertThat(answer(ask(adapter, second, "b"))).isEqualTo("You said: b");
    }

    @Test
    @Tag("CODEX-2")
    void codexRunsInTheWorkingFolder() throws Exception {
        CodexAdapter adapter = start("ok");

        assertThat(Path.of(answer(adapter, "show-cwd")).toRealPath()).isEqualTo(workingDirectory.toRealPath());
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
            item/commandExecution/requestApproval | {"result":{"decision":"decline"}}
            item/fileChange/requestApproval       | {"result":{"decision":"decline"}}
            item/permissions/requestApproval      | {"result":{"permissions":{}}}
            execCommandApproval                   | {"result":{"decision":"denied"}}
            applyPatchApproval                    | {"result":{"decision":"denied"}}
            """)
    void everyRequestForApprovalIsRefused(String request, String reply) throws Exception {
        CodexAdapter adapter = start("ok");

        assertThat(AppServer.JSON.readTree(answer(adapter, request))).isEqualTo(AppServer.JSON.readTree(reply));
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
        String session = adapter.startSession();

        assertThatThrownBy(() -> ask(adapter, session, "fail")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("failed");
        assertThat(answer(ask(adapter, session, "again"))).isEqualTo("You said: again");
    }

    @Test
    @Tag("CODEX-7")
    void aTurnCodexDoesNotStartFailsTheText() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession();

        assertThatThrownBy(() -> ask(adapter, session, "reject")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("turn rejected");
        assertThat(answer(ask(adapter, session, "again"))).isEqualTo("You said: again");
    }

    @Test
    @Tag("CODEX-7")
    void afterCodexStopsEveryTextFails() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession();
        List<AgentEvent> events = new ArrayList<>();

        assertThatThrownBy(() -> adapter.sendMessage(session, "die", events::add))
                .isInstanceOf(IllegalStateException.class);
        assertThat(events.getFirst()).isInstanceOf(AgentEvent.Start.class);
        assertThat(events).noneMatch(AgentEvent.End.class::isInstance);

        assertThatThrownBy(() -> ask(adapter, session, "again")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stopped");
        String later = adapter.startSession();
        assertThatThrownBy(() -> ask(adapter, later, "hello")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Tag("CODEX-7")
    void aSessionWithoutAThreadFailsItsTexts() throws Exception {
        CodexAdapter adapter = start("thread-error");
        String session = adapter.startSession();

        assertThatThrownBy(() -> ask(adapter, session, "hello")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("thread");
    }

    @Test
    @Tag("CODEX-11")
    void aTurnCodexGoesSilentOnFailsAndIsInterrupted() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession();

        assertThatThrownBy(() -> ask(adapter, session, "hang")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("the turn is stopped");

        JsonNode interrupt = AppServer.JSON.readTree(answer(ask(adapter, session, "show-interrupt")));
        assertThat(interrupt.path("turnId").asString()).isEqualTo("turn-1");
        assertThat(interrupt.path("threadId").asString()).startsWith("thread-");
    }

    @Test
    @Tag("CODEX-11")
    void whatCodexSendsLateAboutAFailedTurnIsNotPartOfTheNextAnswer() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession();
        assertThatThrownBy(() -> ask(adapter, session, "hang")).isInstanceOf(IllegalStateException.class);

        // The stand-in sends a part and the interrupted end of the old turn right after it accepts this one.
        List<AgentEvent> next = ask(adapter, session, "hello");

        assertThat(answer(next)).isEqualTo("You said: hello");
        assertThat(next.getLast()).isInstanceOf(AgentEvent.End.class);
    }

    @Test
    @Tag("CODEX-11")
    void aTurnCodexDoesNotAcceptInTimeFails() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("ok"), workingDirectory, SHORT);
        started.add(adapter);

        assertThatThrownBy(() -> ask(adapter, adapter.startSession(), "no-turn"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("did not answer turn/start");
    }

    @Test
    @Tag("CODEX-11")
    void aThreadCodexDoesNotStartInTimeFailsTheTextsOfItsSession() throws Exception {
        CodexAdapter adapter = CodexAdapter.start(standIn("thread-silent"), workingDirectory, SHORT);
        started.add(adapter);
        String session = adapter.startSession();

        assertThatThrownBy(() -> ask(adapter, session, "hello")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("thread");
    }

    @Test
    void anUnknownSessionOrAnEmptyTextIsRefused() throws Exception {
        CodexAdapter adapter = start("ok");
        String session = adapter.startSession();

        assertThatThrownBy(() -> ask(adapter, "nobody", "hello")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ask(adapter, session, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("CODEX-10")
    void itExecutesRepositoryConfiguration() throws Exception {
        assertThat(start("ok").executesRepositoryConfiguration()).isTrue();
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

        assertThatThrownBy(() -> CodexAdapter.start(standIn("silent"), workingDirectory,
                new CodexAdapter.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(2))))
                .isInstanceOf(AdapterStartException.class)
                .hasMessage("Codex CLI did not answer initialize within 2 seconds; check that codex app-server runs");
        assertThat(ProcessHandle.current().children().filter(ProcessHandle::isAlive).count()).isEqualTo(before);
    }

    @Test
    @Tag("CODEX-3")
    void aCommandThatCannotRunRefusesTheStart() throws IOException {
        Path notExecutable = Files.writeString(workingDirectory.resolve("codex"), "");

        assertThatThrownBy(() -> CodexAdapter.start(List.of(notExecutable.toString(), "app-server"), workingDirectory,
                TIMEOUT)).isInstanceOf(AdapterStartException.class)
                .hasMessageStartingWith("Codex CLI could not be started as " + notExecutable + " app-server");
    }
}
