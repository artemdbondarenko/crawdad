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
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionBusy;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionClose;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistory;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistoryPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionList;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionListPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpen;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpened;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionStarted;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionSummary;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TimelineEntry;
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
                field("message", v -> new Error("s1", v)),
                field("message", v -> new Error(null, "d1", v)),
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
                field("session_id", v -> new TurnStop(v)),
                field("markdown_version", v -> new ServiceReady(true, v), "1.0"),
                field("session_id", v -> new SessionOpen(v)),
                field("session_id", v -> new SessionClose(v)),
                field("session_id", v -> new SessionBusy(v)),
                field("session_id", v -> new SessionHistory(v, null)),
                field("session_id", v -> new SessionHistoryPage(v, List.of(), null)),
                field("session_id", v -> new SessionOpened(v, null, summary("x"))),
                field("draft_id", v -> UserMessage.ofDraft(v, "hello")),
                field("text", v -> UserMessage.ofDraft("d1", v)),
                field("session_id", v -> new SessionSummary(v, "t", AT, AT, "idle")),
                field("created_at", v -> new SessionSummary("s1", "t", v, AT, "idle"), AT),
                field("last_turn_at", v -> new SessionSummary("s1", "t", AT, v, "idle"), AT),
                field("state", v -> new SessionSummary("s1", "t", AT, AT, v), "idle"),
                field("text", v -> new TimelineEntry.User(v, AT)),
                field("at", v -> new TimelineEntry.User("hello", v), AT),
                field("message_id", v -> new TimelineEntry.Agent(v, "", null, AT)),
                field("at", v -> new TimelineEntry.Agent("m1", "", null, v), AT),
                field("message_id", v -> new TimelineEntry.Tool(v, "t1", "execute", "ls", "done")),
                field("tool_id", v -> new TimelineEntry.Tool("m1", v, "execute", "ls", "done")),
                field("kind", v -> new TimelineEntry.Tool("m1", "t1", v, "ls", "done")),
                field("status", v -> new TimelineEntry.Tool("m1", "t1", "execute", "ls", v), "done"),
                field("message_id", v -> approval(v, "r1", "execute")),
                field("request_id", v -> approval("m1", v, "execute")),
                field("kind", v -> approval("m1", "r1", v)),
                field("note", v -> new TimelineEntry.Note(v, AT), "interrupted"),
                field("at", v -> new TimelineEntry.Note("interrupted", v), AT));
    }

    private static final ApprovalOption ALLOW = new ApprovalOption("allow", "Allow", "allow_once");
    private static final String AT = "2026-12-12T10:00:00Z";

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

    @Test
    @Tag("SES-2")
    @Tag("MSG-3")
    void aTextNamesExactlyOneOfItsChatAndANewChat() {
        assertThat(new UserMessage("s1", "hello").draftId()).isNull();
        assertThat(UserMessage.ofDraft("d1", "hello").sessionId()).isNull();
        assertThatThrownBy(() -> new UserMessage(null, null, "hello"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: session_id or draft_id");
        assertThatThrownBy(() -> new UserMessage("s1", "d1", "hello"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Both fields: session_id and draft_id");
        assertThatThrownBy(() -> new UserMessage("", null, "hello"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: session_id");
        assertThatThrownBy(() -> new UserMessage(null, "", "hello"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: draft_id");
    }

    @Test
    @Tag("MSG-8")
    void anErrorNamesAtMostOneOfItsChatAndANewChat() {
        assertThat(new Error(null, "Not a protocol message").sessionId()).isNull();
        assertThat(new Error(null, "d1", "Too many").draftId()).isEqualTo("d1");
        assertThatThrownBy(() -> new Error("s1", "d1", "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Both fields: session_id and draft_id");
        assertThatThrownBy(() -> new Error("", null, "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: session_id");
        assertThatThrownBy(() -> new Error(null, "", "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: draft_id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "1.0.0", "01.0", "1.x", "v1.0", "1234567890.0"})
    @Tag("MD-19")
    void aMarkdownVersionIsMajorDotMinor(String version) {
        assertThat(new ServiceReady(false, "12.3").markdownVersion()).isEqualTo("12.3");
        assertThatThrownBy(() -> new ServiceReady(true, version))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wrong format of field: markdown_version");
        assertThatThrownBy(() -> new ServiceReady(null, "1.0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: can_stop");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-12", "2026-12-12T10:00:00", "2026-12-12T10:00:00+01:00", "2026-12-12 10:00:00Z",
        "2026-12-12T10:00:00.Z"})
    @Tag("SES-7")
    void aTimeIsUtcWithZ(String time) {
        assertThat(new SessionSummary("s1", "t", "2026-12-12T10:00:00.123Z", AT, "idle").createdAt())
                .isEqualTo("2026-12-12T10:00:00.123Z");
        assertThatThrownBy(() -> new SessionSummary("s1", "t", time, AT, "idle"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wrong format of field: created_at");
    }

    @ParameterizedTest
    @ValueSource(strings = {"idle", "answering", "waiting", "interrupted"})
    @Tag("SES-8")
    void aSummaryTakesTheFourStates(String state) {
        assertThat(new SessionSummary("s1", "", AT, AT, state).state()).isEqualTo(state);
        assertThatThrownBy(() -> new SessionSummary("s1", "", AT, AT, "busy"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: state");
        assertThatThrownBy(() -> new SessionSummary("s1", null, AT, AT, state))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: title");
    }

    @Test
    @Tag("SES-2")
    @Tag("SES-21")
    void anOpenedChatCarriesItsOwnSummary() {
        assertThat(new SessionOpened("s1", "d1", summary("s1")).draftId()).isEqualTo("d1");
        assertThatThrownBy(() -> new SessionOpened("s1", null, summary("s2")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("The summary is of another chat");
        assertThatThrownBy(() -> new SessionOpened("s1", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: summary");
        assertThatThrownBy(() -> new SessionOpened("s1", "", summary("s1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: draft_id");
        assertThatThrownBy(() -> new SessionChanged(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: summary");
    }

    @Test
    @Tag("SES-17")
    @Tag("SES-19")
    void cursorsMayBeAbsentButNotEmpty() {
        assertThat(new SessionList(null).cursor()).isNull();
        assertThat(new SessionListPage(List.of(), null).nextCursor()).isNull();
        assertThat(new SessionHistory("s1", null).before()).isNull();
        assertThat(new SessionHistoryPage("s1", List.of(), null).before()).isNull();
        for (Runnable empty : List.<Runnable>of(
                () -> new SessionList(""),
                () -> new SessionListPage(List.of(), ""),
                () -> new SessionHistory("s1", ""),
                () -> new SessionHistoryPage("s1", List.of(), ""))) {
            assertThatThrownBy(empty::run).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("Empty field: ");
        }
    }

    @Test
    @Tag("SES-17")
    @Tag("SES-19")
    void pagesNeedTheirListsWithoutGaps() {
        List<SessionSummary> withNull = new ArrayList<>();
        withNull.add(null);

        assertThatThrownBy(() -> new SessionListPage(null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: sessions");
        assertThatThrownBy(() -> new SessionListPage(withNull, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: sessions");
        assertThatThrownBy(() -> new SessionHistoryPage("s1", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: entries");
    }

    @Test
    @Tag("SES-17")
    void anAnswerInATimelineEndsOneOfFourWaysOrIsUnderWay() {
        for (String end : List.of("end", "stopped", "failed", "interrupted")) {
            assertThat(new TimelineEntry.Agent("m1", "", end, AT).end()).isEqualTo(end);
        }
        assertThat(new TimelineEntry.Agent("m1", "", null, AT).end()).isNull();
        assertThatThrownBy(() -> new TimelineEntry.Agent("m1", "", "done", AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: end");
        assertThatThrownBy(() -> new TimelineEntry.Agent("m1", null, null, AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: text");
    }

    @Test
    @Tag("SES-17")
    void aRequestInATimelineHasOptionsAndAnOutcomeOrNone() {
        assertThat(approval("m1", "r1", "execute").outcome()).isNull();
        assertThat(new TimelineEntry.Approval("m1", "r1", null, "other", "", "", List.of(ALLOW), "declined").outcome())
                .isEqualTo("declined");
        assertThatThrownBy(() -> new TimelineEntry.Approval("m1", "r1", "t1", "other", "", "", List.of(ALLOW), ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: outcome");
        assertThatThrownBy(() -> new TimelineEntry.Approval("m1", "r1", "", "other", "", "", List.of(ALLOW), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: tool_id");
        assertThatThrownBy(() -> new TimelineEntry.Approval("m1", "r1", "t1", "other", "", "", List.of(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: options");
        assertThatThrownBy(() -> new TimelineEntry.Approval("m1", "r1", "t1", "other", null, "", List.of(ALLOW), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: title");
        assertThatThrownBy(() -> new TimelineEntry.Approval("m1", "r1", "t1", "other", "", null, List.of(ALLOW), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: details");
        assertThatThrownBy(() -> new TimelineEntry.Tool("m1", "t1", "execute", null, "done"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: title");
        assertThatThrownBy(() -> new TimelineEntry.Note("forgotten", AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: note");
    }

    @Test
    @Tag("MSG-2")
    void onlyMessagesAboutAChatNameOne() {
        assertThat(new ServiceReady(true, "1.0").sessionId()).isNull();
        assertThat(new SessionList(null).sessionId()).isNull();
        assertThat(new SessionChanged(summary("s1")).sessionId()).isNull();
        assertThat(new SessionBusy("s1").sessionId()).isEqualTo("s1");
    }

    private static SessionSummary summary(String session) {
        return new SessionSummary(session, "hello world", AT, AT, "idle");
    }

    private static TimelineEntry.Approval approval(String message, String request, String kind) {
        return new TimelineEntry.Approval(message, request, "t1", kind, "Run ls", "ls -la", List.of(ALLOW), null);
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
