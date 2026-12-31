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
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.Mode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingClosed;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingNotice;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.PairingRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ServiceReady;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionBusy;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionClose;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistory;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionHistoryPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionList;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionListPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpen;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpened;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionSummary;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SettingsChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SettingsNewChatModeSet;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TimelineEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TrustItem;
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
                field("session_id", v -> new UserMessage(v, "hello", "ask")),
                field("text", v -> new UserMessage("s1", v, "ask")),
                field("session_id", v -> new AgentMessageStart(v, "m1")),
                field("message_id", v -> new AgentMessageStart("s1", v)),
                field("session_id", v -> new AgentMessageDelta(v, "m1", "part")),
                field("message_id", v -> new AgentMessageDelta("s1", v, "part")),
                field("session_id", v -> new AgentMessageEnd(v, "m1")),
                field("message_id", v -> new AgentMessageEnd("s1", v)),
                field("message", v -> new Error("s1", ErrorCode.INVALID_MESSAGE, v)),
                field("message", v -> new Error(null, "d1", ErrorCode.INVALID_MESSAGE, v)),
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
                field("markdown_version", v -> ready(true, v), "1.0"),
                field("session_id", v -> new SessionOpen(v)),
                field("session_id", v -> new SessionClose(v)),
                field("session_id", v -> new SessionBusy(v)),
                field("session_id", v -> new ProtocolMessage.UserPicturesUnseen(v)),
                field("session_id", v -> new ProtocolMessage.AgentPicture(v, "m1", null, null, null, "missing", null)),
                field("message_id", v -> new ProtocolMessage.AgentPicture("s1", v, null, null, null, "missing", null)),
                field("source", v -> new ProtocolMessage.AgentPicture("s1", "m1", 1, v, null, "missing", null)),
                field("source", v -> new ProtocolMessage.AnswerPicture(1, v, null, "missing", null)),
                field("message_id", v -> new TimelineEntry.AgentPicture(v, null, "missing")),
                field("session_id", v -> new SessionHistory(v, null)),
                field("session_id", v -> new SessionHistoryPage(v, List.of(), null)),
                field("session_id", v -> new SessionOpened(v, null, summary("x"))),
                field("draft_id", v -> UserMessage.ofDraft(v, "hello", "ask")),
                field("text", v -> UserMessage.ofDraft("d1", v, "ask")),
                field("session_id", v -> new SessionSummary(v, "t", AT, AT, "idle", "ask", false, false, false)),
                field("created_at", v -> new SessionSummary("s1", "t", v, AT, "idle", "ask", false, false, false), AT),
                field("last_turn_at", v -> new SessionSummary("s1", "t", AT, v, "idle", "ask", false, false, false), AT),
                field("state", v -> new SessionSummary("s1", "t", AT, AT, v, "ask", false, false, false), "idle"),
                field("mode_id", v -> new SessionSummary("s1", "t", AT, AT, "idle", v, false, false, false)),
                field("mode_id", v -> new UserMessage("s1", "hello", v)),
                field("mode_id", v -> UserMessage.ofDraft("d1", "hello", v)),
                field("mode_reset_id", v -> new ServiceReady(true, "1.0", MODES, "ask", v, true)),
                field("mode_reset_id", v -> new SettingsChanged("ask", v)),
                field("new_chat_mode", v -> new ServiceReady(true, "1.0", MODES, v, "r1", true)),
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
                field("at", v -> new TimelineEntry.Note("interrupted", v), AT),
                field("session_id", v -> new SessionModeSet(v, "ask")),
                field("mode_id", v -> new SessionModeSet("s1", v)),
                field("mode_id", v -> new SettingsNewChatModeSet(v)),
                field("session_id", v -> new ProtocolMessage.SessionRename(v, "Release notes")),
                field("title", v -> new ProtocolMessage.SessionRename("s1", v)),
                field("session_id", v -> new ProtocolMessage.SessionPinSet(v, true)),
                field("session_id", v -> new ProtocolMessage.SessionArchiveSet(v, true)),
                field("session_id", v -> new ProtocolMessage.SessionDelete(v, "idle", AT, null)),
                field("state", v -> new ProtocolMessage.SessionDelete("s1", v, AT, null), "idle"),
                field("last_turn_at", v -> new ProtocolMessage.SessionDelete("s1", "idle", v, null), AT),
                field("session_id", v -> new ProtocolMessage.ShownChat(v, "idle", AT)),
                field("state", v -> new ProtocolMessage.ShownChat("s1", v, AT), "idle"),
                field("last_turn_at", v -> new ProtocolMessage.ShownChat("s1", "idle", v), AT),
                field("session_id", v -> new ProtocolMessage.SessionDeleted(v, false)),
                field("new_chat_mode", v -> new SettingsChanged(v, "r1")),
                field("id", v -> mode(v, "Ask", "Asks.")),
                field("label", v -> mode("ask", v, "Asks.")),
                field("description", v -> mode("ask", "Ask", v)),
                field("unavailable_because", v -> mode(List.of(), "owner", "none", false, v), "home_folder"),
                field("mode_id", v -> new TimelineEntry.Mode(v, "reset", null, AT)),
                field("by", v -> new TimelineEntry.Mode("ask", v, null, AT), "reset"),
                field("device", v -> new TimelineEntry.Mode("ask", "owner", v, AT)),
                field("at", v -> new TimelineEntry.Mode("ask", "reset", null, v), AT),
                field("adapter", v -> new FolderTrustPage(v, "/src", "9c1e", 0, List.of(), null)),
                field("folder", v -> new FolderTrustPage("fake", v, "9c1e", 0, List.of(), null)),
                field("fingerprint", v -> new FolderTrustPage("fake", "/src", v, 0, List.of(), null)),
                field("adapter", v -> new FolderTrustGive(v, "/src", "9c1e")),
                field("folder", v -> new FolderTrustGive("fake", v, "9c1e")),
                field("fingerprint", v -> new FolderTrustGive("fake", "/src", v)),
                field("path", v -> item(v, "hook", "new", null)),
                field("kind", v -> item("a", v, "new", null), "hook"),
                field("change", v -> item("a", "hook", v, null), "new"),
                field("request_id", v -> new PairingRequest(v, "phone", "127.0.0.1", null, "KXRT", 281)),
                field("name", v -> new PairingRequest("p1", v, "127.0.0.1", null, "KXRT", 281)),
                field("address", v -> new PairingRequest("p1", "phone", v, null, "KXRT", 281)),
                field("check", v -> new PairingRequest("p1", "phone", "127.0.0.1", null, v, 281), "KXRT"),
                field("request_id", v -> new PairingAnswer(v, true)),
                field("request_id", v -> new PairingClosed(v, "expired", null)),
                field("outcome", v -> new PairingClosed("p1", v, null), "expired"),
                field("device", v -> new PairingClosed("p1", "confirmed", v)),
                field("name", v -> new PairingNotice(v, "127.0.0.1", AT)),
                field("address", v -> new PairingNotice("phone", v, AT)),
                field("at", v -> new PairingNotice("phone", "127.0.0.1", v), AT));
    }

    private static final ApprovalOption ALLOW = new ApprovalOption("allow", "Allow", "allow_once");
    private static final String AT = "2026-12-12T10:00:00Z";
    private static final List<Mode> MODES = List.of(mode("ask", "Ask", "Asks."));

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
    void serviceReadyNeedsCanStop() {
        assertThatThrownBy(() -> ready(null, "1.0"))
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
        assertThat(new UserMessage("s1", "hello", "ask").draftId()).isNull();
        assertThat(UserMessage.ofDraft("d1", "hello", "ask").sessionId()).isNull();
        assertThatThrownBy(() -> new UserMessage(null, null, "hello", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: session_id or draft_id");
        assertThatThrownBy(() -> new UserMessage("s1", "d1", "hello", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Both fields: session_id and draft_id");
        assertThatThrownBy(() -> new UserMessage("", null, "hello", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: session_id");
        assertThatThrownBy(() -> new UserMessage(null, "", "hello", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: draft_id");
    }

    @Test
    @Tag("MSG-10")
    void anErrorHasACodeAndTheKindOfAnItemThatIsTooLong() {
        ErrorCode tooLong = ErrorCode.CONFIGURATION_ITEM_TOO_LONG;
        assertThat(new Error(null, null, tooLong, "hook", "too long").itemKind()).isEqualTo("hook");
        assertThatThrownBy(() -> new Error(null, null, "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: code");
        assertThatThrownBy(() -> new Error(null, tooLong, "too long"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Error(null, null, ErrorCode.AGENT_FAILED, "hook", "bad"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Error(null, null, tooLong, "hammer", "too long"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("MSG-8")
    void anErrorNamesAtMostOneOfItsChatAndANewChat() {
        assertThat(new Error(null, ErrorCode.INVALID_MESSAGE, "Not a protocol message").sessionId()).isNull();
        assertThat(new Error(null, "d1", ErrorCode.TOO_MANY_NEW_CHATS, "Too many").draftId()).isEqualTo("d1");
        assertThatThrownBy(() -> new Error("s1", "d1", ErrorCode.INVALID_MESSAGE, "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Both fields: session_id and draft_id");
        assertThatThrownBy(() -> new Error("", null, ErrorCode.INVALID_MESSAGE, "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: session_id");
        assertThatThrownBy(() -> new Error(null, "", ErrorCode.INVALID_MESSAGE, "bad"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: draft_id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "1.0.0", "01.0", "1.x", "v1.0", "1234567890.0"})
    @Tag("MD-19")
    void aMarkdownVersionIsMajorDotMinor(String version) {
        assertThat(ready(false, "12.3").markdownVersion()).isEqualTo("12.3");
        assertThatThrownBy(() -> ready(true, version))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wrong format of field: markdown_version");
        assertThatThrownBy(() -> ready(null, "1.0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: can_stop");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-12", "2026-12-12T10:00:00", "2026-12-12T10:00:00+01:00", "2026-12-12 10:00:00Z",
        "2026-12-12T10:00:00.Z"})
    @Tag("SES-7")
    void aTimeIsUtcWithZ(String time) {
        assertThat(new SessionSummary("s1", "t", "2026-12-12T10:00:00.123Z", AT, "idle", "ask", false, false, false)
                .createdAt())
                .isEqualTo("2026-12-12T10:00:00.123Z");
        assertThatThrownBy(() -> new SessionSummary("s1", "t", time, AT, "idle", "ask", false, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wrong format of field: created_at");
    }

    @Test
    @Tag("SES-46")
    void onlyASubchatNamesAMainChatAndSaysWhetherItStartedWithoutAFork() {
        SessionSummary subchat = new SessionSummary("s1", "t", AT, AT, "idle", "ask", false, false, false, "s0", false);

        assertThat(subchat.mainSessionId()).isEqualTo("s0");
        assertThat(subchat.withoutFork()).isFalse();
        assertThat(summary("s1").mainSessionId()).isNull();
        assertThatThrownBy(() -> new SessionSummary("s1", "t", AT, AT, "idle", "ask", false, false, false, "s0", null))
                .hasMessage("Missing field: without_fork");
        assertThatThrownBy(() -> new SessionSummary("s1", "t", AT, AT, "idle", "ask", false, false, false, null, true))
                .hasMessage("Wrong value of field: without_fork");
        assertThatThrownBy(() -> new SessionSummary("s1", "t", AT, AT, "idle", "ask", false, false, false, "", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SES-54")
    void aSummarySaysWhetherASubchatCanStartWithAFork() {
        assertThatThrownBy(() -> new SessionSummary("s1", "t", AT, AT, "idle", "ask", false, false, null))
                .hasMessage("Missing field: can_fork");
    }

    @Test
    @Tag("SES-47")
    void onlyTheFirstMessageOfASubchatNamesAMainChatAndAReset() {
        UserMessage first = new UserMessage(null, "d1", "hello", "ask", null, "s1", "r1", null);
        assertThat(first.mainSessionId()).isEqualTo("s1");

        assertThatThrownBy(() -> new UserMessage(null, "d1", "hello", "ask", null, "s1", null, null))
                .hasMessage("Missing field: mode_reset_id");
        assertThatThrownBy(() -> new UserMessage(null, "d1", "hello", "ask", null, null, "r1", null))
                .hasMessage("Missing field: main_session_id");
        assertThatThrownBy(() -> new UserMessage(null, "d1", "hello", "ask", null, null, null, false))
                .hasMessage("Missing field: main_session_id");
        assertThatThrownBy(() -> new UserMessage("s2", null, "hello", "ask", null, "s1", "r1", null))
                .hasMessage("Missing field: draft_id");
        assertThatThrownBy(() -> new UserMessage(null, "d1", "hello", "ask", null, "", "r1", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"idle", "answering", "waiting", "interrupted"})
    @Tag("SES-8")
    void aSummaryTakesTheFourStates(String state) {
        assertThat(new SessionSummary("s1", "", AT, AT, state, "ask", false, false, false).state()).isEqualTo(state);
        assertThatThrownBy(() -> new SessionSummary("s1", "", AT, AT, "busy", "ask", false, false, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: state");
        assertThatThrownBy(() -> new SessionSummary("s1", null, AT, AT, state, "ask", false, false, false))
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
        assertThat(ready(true, "1.0").sessionId()).isNull();
        assertThat(new SessionList(null).sessionId()).isNull();
        assertThat(new SessionChanged(summary("s1")).sessionId()).isNull();
        assertThat(new SessionBusy("s1").sessionId()).isEqualTo("s1");
    }

    @Test
    @Tag("PIC-9")
    void aPictureNeedsAnIdOfTheContract() {
        assertThatThrownBy(() -> new ProtocolMessage.Picture("p1", "image/png", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Wrong format of field: id");
    }

    @Test
    @Tag("MSG-7")
    void aMessageWithPicturesStillNeedsTheFieldOfItsText() {
        assertThatThrownBy(() -> new UserMessage("s1", null, null, "ask", List.of("0".repeat(32))))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Missing field: text");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ask", "1ask", "-ask", "a_b", "ask ", "abcdefghijabcdefghijabcdefghijabc"})
    @Tag("MSG-7")
    void aModeIdIsShortLowerCaseAscii(String id) {
        assertThat(new SettingsChanged("a-2bcdefghijabcdefghijabcdefghij", "r1").newChatMode()).hasSize(32);
        for (Runnable wrong : List.<Runnable>of(
                () -> mode(id, "Ask", "Asks."),
                () -> new SessionModeSet("s1", id),
                () -> new SettingsNewChatModeSet(id),
                () -> new SettingsChanged(id, "r1"),
                () -> new ServiceReady(true, "1.0", MODES, id, "r1", true),
                () -> new UserMessage("s1", null, "hello", id),
                () -> new SessionSummary("s1", "t", AT, AT, "idle", id, false, false, false),
                () -> new ApprovalOption("a", "Allow", "allow_once", id),
                () -> new TimelineEntry.Mode(id, "reset", null, AT))) {
            assertThatThrownBy(wrong::run).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("Wrong format of field: ");
        }
    }

    @Test
    @Tag("MSG-3")
    void theTextsOfAModeAreCountedInCodePoints() {
        String astral = new String(Character.toChars(0x1F980));

        assertThat(mode("ask", astral.repeat(40), "x".repeat(1000)).label()).hasSize(80);
        assertThatThrownBy(() -> mode("ask", "x".repeat(41), "Asks."))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Too long field: label");
        assertThatThrownBy(() -> mode("ask", "Ask", "x".repeat(1001)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Too long field: description");
    }

    @Test
    @Tag("MSG-3")
    void thePropertiesOfAModeAreListedValuesOrNotKnown() {
        Mode unknown = mode(null, null, null, true, null);
        assertThat(unknown.unasked()).isNull();
        assertThat(unknown.decides()).isNull();
        assertThat(unknown.boundedBy()).isNull();
        assertThatThrownBy(() -> mode(List.of("delete"), null, null, true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: unasked");
        assertThatThrownBy(() -> mode(List.of("edit", "edit"), null, null, true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Repeated value in field: unasked");
        assertThatThrownBy(() -> mode(null, "agent", null, true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: decides");
        assertThatThrownBy(() -> mode(null, null, "container", true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: bounded_by");
    }

    @Test
    @Tag("MSG-3")
    void onlyAModeThatIsNotAvailableSaysWhy() {
        for (String reason : List.of("data_directory", "home_folder", "keys_unprotected")) {
            assertThat(mode(null, null, null, false, reason).unavailableBecause()).isEqualTo(reason);
        }
        assertThatThrownBy(() -> mode(null, null, null, false, "other"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: unavailable_because");
        assertThatThrownBy(() -> mode(null, null, null, true, "home_folder"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An available mode has no unavailable_because");
        assertThatThrownBy(() -> mode(null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: available");
        assertThatThrownBy(() -> new Mode("ask", "Ask", "Asks.", null, null, null, null, false, true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: safe");
        assertThatThrownBy(() -> new Mode("ask", "Ask", "Asks.", null, null, null, false, null, true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: hides_paths");
    }

    @Test
    @Tag("MSG-3")
    void serviceReadyNamesItsModesAndTheTrust() {
        assertThat(ready(true, "1.0").modes()).hasSize(1);
        assertThatThrownBy(() -> new ServiceReady(true, "1.0", null, "ask", "r1", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: modes");
        assertThatThrownBy(() -> new ServiceReady(true, "1.0", List.of(), "ask", "r1", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: modes");
        assertThatThrownBy(() -> new ServiceReady(true, "1.0", MODES, "ask", "r1", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: folder_trusted");
    }

    @Test
    @Tag("SES-28")
    @Tag("SES-35")
    void onlyAResetOfTheModeHasNoDevice() {
        assertThat(new TimelineEntry.Mode("ask", "agent", "Phone", AT).device()).isEqualTo("Phone");
        assertThatThrownBy(() -> new TimelineEntry.Mode("ask", "reset", "Phone", AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A reset has no device");
        assertThatThrownBy(() -> new TimelineEntry.Mode("ask", "service", "Phone", AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: by");
    }

    @Test
    @Tag("MSG-22")
    void aRequestToConfirmTakesFourCapitalLettersAndTimeLeftThatIsNotNegative() {
        assertThat(new PairingRequest("p1", "phone", "127.0.0.1", null, "KXRT", 0).userAgent()).isNull();
        for (String check : List.of("kxrt", "KXR", "KXRTA", "K1RT")) {
            assertThatThrownBy(() -> new PairingRequest("p1", "phone", "127.0.0.1", null, check, 281))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Wrong format of field: check");
        }
        assertThatThrownBy(() -> new PairingRequest("p1", "phone", "127.0.0.1", null, "KXRT", -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Negative field: expires_in");
        assertThatThrownBy(() -> new PairingRequest("p1", "phone", "127.0.0.1", null, "KXRT", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: expires_in");
        assertThatThrownBy(() -> new PairingRequest("p1", "phone", "127.0.0.1", "", "KXRT", 281))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: user_agent");
    }

    @Test
    @Tag("MSG-23")
    void anAnswerConfirmsOrDeclines() {
        assertThat(new PairingAnswer("p1", false).confirm()).isFalse();
        assertThatThrownBy(() -> new PairingAnswer("p1", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: confirm");
    }

    @Test
    @Tag("MSG-24")
    void onlyAnOutcomeThatADeviceDecidedNamesTheDevice() {
        assertThat(new PairingClosed("p1", "declined", "laptop").device()).isEqualTo("laptop");
        assertThatThrownBy(() -> new PairingClosed("p1", "expired", "laptop"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only an outcome a device decided has a device");
        assertThatThrownBy(() -> new PairingClosed("p1", "cancelled", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: outcome");
    }

    @Test
    @Tag("TRUST-7")
    void onlyNewOrChangedInstructionsCarryTheirChangedLines() {
        assertThat(item("FAKE.md", "instructions", "new", "+a").diff()).isEqualTo("+a");
        assertThat(item("FAKE.md", "instructions", "changed", "-a").diff()).isEqualTo("-a");
        assertThatThrownBy(() -> item("FAKE.md", "instructions", "removed", "-a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only new or changed instructions have a diff");
        assertThatThrownBy(() -> item("hooks", "hook", "new", "+a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only new or changed instructions have a diff");
    }

    @Test
    @Tag("TRUST-7")
    void anItemTakesOnlyListedValues() {
        assertThatThrownBy(() -> item("a", "script", "new", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: kind");
        assertThatThrownBy(() -> item("a", "hook", "same", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: change");
        assertThatThrownBy(() -> new TrustItem("a", "hook", null, "new", "broken", true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown value of field: link");
        assertThatThrownBy(() -> new TrustItem("a", "hook", "", "new", null, true, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: name");
        assertThatThrownBy(() -> new TrustItem("a", "hook", null, "new", null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: checked");
    }

    @Test
    @Tag("TRUST-6")
    void aPageOfTrustCountsTheOthersAndNeedsItsItems() {
        assertThat(new FolderTrustPage("fake", "/src", "9c1e", 0, List.of(), null).nextCursor()).isNull();
        assertThatThrownBy(() -> new FolderTrustPage("fake", "/src", "9c1e", -1, List.of(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Negative field: unchanged");
        assertThatThrownBy(() -> new FolderTrustPage("fake", "/src", "9c1e", null, List.of(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: unchanged");
        assertThatThrownBy(() -> new FolderTrustPage("fake", "/src", "9c1e", 0, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: items");
        assertThatThrownBy(() -> new FolderTrustPage("fake", "/src", "9c1e", 0, List.of(), ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: next_cursor");
        assertThatThrownBy(() -> new FolderTrustGet(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty field: cursor");
        assertThatThrownBy(() -> new FolderTrustChanged(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing field: trusted");
    }

    private static Mode mode(String id, String label, String description) {
        return new Mode(id, label, description, List.of("edit"), "owner", "os_sandbox", true, false, true, null);
    }

    private static Mode mode(List<String> unasked, String decides, String boundedBy, Boolean available, String because) {
        return new Mode("ask", "Ask", "Asks.", unasked, decides, boundedBy, false, false, available, because);
    }

    private static ServiceReady ready(Boolean canStop, String markdownVersion) {
        return new ServiceReady(canStop, markdownVersion, MODES, "ask", "r1", true);
    }

    private static TrustItem item(String path, String kind, String change, String diff) {
        return new TrustItem(path, kind, null, change, null, true, diff);
    }

    private static SessionSummary summary(String session) {
        return new SessionSummary(session, "hello world", AT, AT, "idle", "ask", false, false, false);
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
