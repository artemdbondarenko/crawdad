package io.github.artemdbondarenko.crawdad.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalClosed;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageDelta;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStopped;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentTool;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.Error;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionStarted;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TurnStop;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every record checks every one of its fields, the same way the schema does. */
class ProtocolMessageTest {

    /** A required non-empty field: the record built with the given value in that field, valid values elsewhere. */
    static Stream<Arguments> nonEmptyFields() {
        return Stream.of(
                field("session_id", v -> new SessionStarted(v, false)),
                field("session_id", v -> new UserMessage(v, "hello")),
                field("text", v -> new UserMessage("s1", v)),
                field("session_id", v -> new AgentMessageStart(v, "m1")),
                field("message_id", v -> new AgentMessageStart("s1", v)),
                field("session_id", v -> new AgentMessageDelta(v, "m1", "part")),
                field("message_id", v -> new AgentMessageDelta("s1", v, "part")),
                field("session_id", v -> new AgentMessageEnd(v, "m1")),
                field("message_id", v -> new AgentMessageEnd("s1", v)),
                field("session_id", v -> new Error(v, "bad")),
                field("message", v -> new Error("s1", v)),
                field("session_id", v -> new AgentMessageStopped(v, "m1")),
                field("message_id", v -> new AgentMessageStopped("s1", v)),
                field("session_id", v -> tool(v, "m1", "t1", "execute", "running")),
                field("message_id", v -> tool("s1", v, "t1", "execute", "running")),
                field("tool_id", v -> tool("s1", "m1", v, "execute", "running")),
                field("kind", v -> tool("s1", "m1", "t1", v, "running")),
                field("status", v -> tool("s1", "m1", "t1", "execute", v), "running"),
                field("session_id", v -> request(v, "m1", "r1", "execute", List.of(ALLOW))),
                field("message_id", v -> request("s1", v, "r1", "execute", List.of(ALLOW))),
                field("request_id", v -> request("s1", "m1", v, "execute", List.of(ALLOW))),
                field("kind", v -> request("s1", "m1", "r1", v, List.of(ALLOW))),
                field("id", v -> new ApprovalOption(v, "Allow", "allow_once")),
                field("label", v -> new ApprovalOption("allow", v, "allow_once")),
                field("kind", v -> new ApprovalOption("allow", "Allow", v), "allow_once"),
                field("session_id", v -> new AgentApprovalClosed(v, "m1", "r1")),
                field("message_id", v -> new AgentApprovalClosed("s1", v, "r1")),
                field("request_id", v -> new AgentApprovalClosed("s1", "m1", v)),
                field("session_id", v -> new ApprovalAnswer(v, "r1", "allow")),
                field("request_id", v -> new ApprovalAnswer("s1", v, "allow")),
                field("option_id", v -> new ApprovalAnswer("s1", "r1", v)),
                field("session_id", v -> new TurnStop(v)));
    }

    private static final ApprovalOption ALLOW = new ApprovalOption("allow", "Allow", "allow_once");

    @ParameterizedTest(name = "{0} of {1}")
    @MethodSource("nonEmptyFields")
    @Tag("MSG-7")
    void rejectsAMissingField(String field, String record, Function<String, Object> build) {
        assertThatThrownBy(() -> build.apply(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: " + field);
    }

    @ParameterizedTest(name = "{0} of {1}")
    @MethodSource("nonEmptyFields")
    @Tag("MSG-7")
    void rejectsAnEmptyField(String field, String record, Function<String, Object> build) {
        assertThatThrownBy(() -> build.apply(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: " + field);
    }

    @Test
    @Tag("MSG-7")
    void aDeltaMayBeEmptyButNotMissing() {
        assertThatCode(() -> new AgentMessageDelta("s1", "m1", "")).doesNotThrowAnyException();
        assertThatThrownBy(() -> new AgentMessageDelta("s1", "m1", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: text");
    }

    @Test
    @Tag("MSG-3")
    void sessionStartedNeedsCanStop() {
        assertThatThrownBy(() -> new SessionStarted("s1", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: can_stop");
    }

    @ParameterizedTest
    @ValueSource(strings = {"running", "done", "failed", "declined"})
    @Tag("MSG-15")
    void aToolCallTakesTheFourStatuses(String status) {
        assertThat(tool("s1", "m1", "t1", "execute", status).status()).isEqualTo(status);
    }

    @Test
    @Tag("MSG-15")
    void aToolCallRejectsAnotherStatus() {
        assertThatThrownBy(() -> tool("s1", "m1", "t1", "execute", "cancelled"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: status");
    }

    @Test
    @Tag("MSG-15")
    void aToolCallKeepsAKindItDoesNotKnow() {
        // Agents may report kinds added to the list later; the client shows them as other (UI-14).
        assertThat(tool("s1", "m1", "t1", "switch_mode", "running").kind()).isEqualTo("switch_mode");
    }

    @Test
    @Tag("MSG-15")
    void aTitleMayBeEmptyButNotMissing() {
        assertThatCode(() -> tool("s1", "m1", "t1", "edit", "running", "")).doesNotThrowAnyException();
        assertThatThrownBy(() -> tool("s1", "m1", "t1", "edit", "running", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: title");
    }

    @ParameterizedTest
    @ValueSource(strings = {"allow_once", "allow_always", "reject_once", "reject_always"})
    @Tag("MSG-16")
    void anOptionTakesTheFourKinds(String kind) {
        assertThat(new ApprovalOption("o1", "Label", kind).kind()).isEqualTo(kind);
    }

    @Test
    @Tag("MSG-16")
    void anOptionRejectsAnotherKind() {
        assertThatThrownBy(() -> new ApprovalOption("o1", "Label", "allow"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: kind");
    }

    @Test
    @Tag("MSG-16")
    void aRequestNeedsAtLeastOneOption() {
        assertThatThrownBy(() -> request("s1", "m1", "r1", "execute", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: options");
        assertThatThrownBy(() -> request("s1", "m1", "r1", "execute", List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: options");
    }

    @Test
    @Tag("MSG-16")
    void aRequestRejectsAMissingOption() {
        List<ApprovalOption> withNull = new ArrayList<>();
        withNull.add(ALLOW);
        withNull.add(null);

        assertThatThrownBy(() -> request("s1", "m1", "r1", "execute", withNull))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: options");
    }

    @Test
    @Tag("MSG-16")
    void aRequestKeepsItsOptionsInOrderAndUnchangeable() {
        ApprovalOption decline = new ApprovalOption("decline", "Decline", "reject_once");
        List<ApprovalOption> options = new ArrayList<>(List.of(ALLOW, decline));
        AgentApprovalRequest request = request("s1", "m1", "r1", "execute", options);
        options.clear();

        assertThat(request.options()).containsExactly(ALLOW, decline);
        assertThatThrownBy(() -> request.options().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @Tag("MSG-16")
    void aRequestMayHaveNoToolButNotAnEmptyOne() {
        assertThatCode(() -> new AgentApprovalRequest("s1", "m1", "r1", null, "other", "t", "", List.of(ALLOW)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> new AgentApprovalRequest("s1", "m1", "r1", "", "other", "t", "", List.of(ALLOW)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: tool_id");
    }

    @Test
    @Tag("MSG-16")
    void detailsMayBeEmptyButNotMissing() {
        assertThatThrownBy(() -> new AgentApprovalRequest("s1", "m1", "r1", "t1", "execute", "Run", null, List.of(ALLOW)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: details");
    }

    private static AgentTool tool(String session, String message, String tool, String kind, String status) {
        return tool(session, message, tool, kind, status, "ls -la");
    }

    private static AgentTool tool(String session, String message, String tool, String kind, String status, String title) {
        return new AgentTool(session, message, tool, kind, title, status);
    }

    private static AgentApprovalRequest request(
            String session, String message, String request, String kind, List<ApprovalOption> options) {
        return new AgentApprovalRequest(session, message, request, "t1", kind, "Run ls", "ls -la in /src", options);
    }

    private static Arguments field(String field, Function<String, Object> build) {
        return field(field, build, "x");
    }

    /** {@code valid} is a value the field accepts, for fields that take only listed values. */
    private static Arguments field(String field, Function<String, Object> build, String valid) {
        String record = build.apply(valid).getClass().getSimpleName();
        return Arguments.of(field, record, build);
    }
}
