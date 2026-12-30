package io.github.artemdbondarenko.crawdad.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageDelta;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProtocolCodecTest {

    /** The field {@code modes} of a valid {@code service.ready}. */
    private static final String MODES = ",\"modes\":"
            + "[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":null,\"decides\":null,\"bounded_by\":null,\"safe\":true,\"hides_paths\":false,\"available\":true}]";

    @Test
    @Tag("MSG-2")
    void readsAMessageIntoItsRecord() {
        ProtocolMessage message = ProtocolCodec.read("{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"hello\",\"mode_id\":\"ask\"}");

        assertThat(message).isEqualTo(new UserMessage("s1", "hello", "ask"));
    }

    @Test
    @Tag("MSG-2")
    void writesFieldNamesInSnakeCaseWithTheTypeFirst() {
        String json = ProtocolCodec.write(new AgentMessageDelta("s1", "m1", "You"));

        assertThat(json).isEqualTo(
                "{\"type\":\"agent.message.delta\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"text\":\"You\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // not JSON
        "hello",
        // not an object
        "[1,2]",
        // no type
        "{\"session_id\":\"s1\"}",
        // unknown message kind
        "{\"type\":\"user.typing\",\"session_id\":\"s1\"}",
        // a field the message does not have
        "{\"type\":\"turn.stop\",\"session_id\":\"s1\",\"extra\":true}",
        // a required field is missing
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"mode_id\":\"ask\"}",
        // a required field is empty
        "{\"type\":\"turn.stop\",\"session_id\":\"\"}",
        // a required field is null
        "{\"type\":\"agent.message.delta\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"text\":null}",
        // a string field holds a number, a boolean or a fraction: the schema wants a string
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":42,\"mode_id\":\"ask\"}",
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":true,\"mode_id\":\"ask\"}",
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":1.5,\"mode_id\":\"ask\"}",
        "{\"type\":\"user.message\",\"session_id\":7,\"text\":\"hello\",\"mode_id\":\"ask\"}",
        // the same field twice: which one counts would be a guess
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"a\",\"text\":\"b\",\"mode_id\":\"ask\"}",
        // can_stop missing, null, or not a boolean
        "{\"type\":\"service.ready\",\"markdown_version\":\"1.0\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"markdown_version\":\"1.0\",\"can_stop\":null" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"markdown_version\":\"1.0\",\"can_stop\":\"true\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"markdown_version\":\"1.0\",\"can_stop\":1" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // a text, a summary and service.ready without a field about modes or trust
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"hi\"}",
        "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hi\"}",
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\"}}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\"" + MODES + ",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\"" + MODES + ",\"new_chat_mode\":\"ask\"}",
        // a request whose options are missing, empty, hold null, an unknown kind or an extra field
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\"}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[null]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow\"}]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\",\"color\":\"red\"}]}",
        // an answer whose option is a number
        "{\"type\":\"approval.answer\",\"session_id\":\"s1\",\"request_id\":\"r1\",\"option_id\":1}",
        // a text that names both its chat and a new chat, or neither; an error that names both
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"draft_id\":\"d1\",\"text\":\"hello\",\"mode_id\":\"ask\"}",
        "{\"type\":\"user.message\",\"text\":\"hello\",\"mode_id\":\"ask\"}",
        "{\"type\":\"error\",\"session_id\":\"s1\",\"draft_id\":\"d1\",\"code\":\"invalid_message\",\"message\":\"bad\"}",
        // service.ready with a number for the version, or a version that is not MAJOR.MINOR
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":1.0" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0.0\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // pages whose cursor is missing: null is a value, absent is not
        "{\"type\":\"session.list.page\",\"sessions\":[]}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[]}",
        // a summary with the adapter's id of the session, a time as a number, or of another chat
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"external_id\":\"x\"}}",
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":1765533600,\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"pinned\":false,\"archived\":false}}",
        "{\"type\":\"session.opened\",\"session_id\":\"s2\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"pinned\":false,\"archived\":false}}",
        // entries of no or an unknown kind, an answer without end, a request without outcome
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"song\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"approval\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"other\",\"title\":\"t\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\"}]}],\"before\":null}"
    })
    @Tag("MSG-7")
    void rejectsWhatIsNotAProtocolMessage(String json) {
        assertThatThrownBy(() -> ProtocolCodec.read(json))
                .isInstanceOf(ProtocolException.class)
                .hasMessageNotContaining("tools.jackson");
    }

    @Test
    @Tag("SES-2")
    void readsTheFirstTextOfANewChat() {
        assertThat(ProtocolCodec.read("{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hello\",\"mode_id\":\"ask\"}"))
                .isEqualTo(ProtocolMessage.UserMessage.ofDraft("d1", "hello", "ask"));
    }

    @Test
    @Tag("PIC-7")
    void picturesThatAreNotThereAreNotWritten() {
        assertThat(ProtocolCodec.write(new UserMessage("s1", "hello", "ask"))).doesNotContain("pictures");
        assertThat(ProtocolCodec.write(new ProtocolMessage.SessionHistoryPage("s1",
                List.of(new ProtocolMessage.TimelineEntry.User("hello", "2026-12-12T10:00:00Z")), null)))
                .doesNotContain("pictures", "unseen");
    }

    @Test
    @Tag("SES-19")
    void writesAbsentCursorsAsNoFieldAndNullCursorsAsNull() {
        assertThat(ProtocolCodec.write(new ProtocolMessage.SessionList(null))).isEqualTo("{\"type\":\"session.list\"}");
        assertThat(ProtocolCodec.write(new ProtocolMessage.SessionListPage(java.util.List.of(), null)))
                .isEqualTo("{\"type\":\"session.list.page\",\"sessions\":[],\"next_cursor\":null}");
        assertThat(ProtocolCodec.write(new ProtocolMessage.Error(null, ErrorCode.INVALID_MESSAGE, "bad")))
                .isEqualTo("{\"type\":\"error\",\"code\":\"invalid_message\",\"message\":\"bad\"}");
    }

    @Test
    @Tag("MSG-3")
    void readsCanStop() {
        assertThat(ProtocolCodec.read("{\"type\":\"service.ready\",\"markdown_version\":\"1.0\",\"can_stop\":true" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}"))
                .isEqualTo(new ProtocolMessage.ServiceReady(true, "1.0", java.util.List.of(new ProtocolMessage.Mode(
                        "ask", "Ask", "Asks first.", null, null, null, true, false, true, null)), "ask", "r1", true));
    }

    @Test
    @Tag("MSG-8")
    void aRefusalNamesTheChatOfTheRejectedText() {
        assertThat(ProtocolCodec.refusal("{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"\"}", "no"))
                .isEqualTo(new ProtocolMessage.Error("s1", null, ErrorCode.INVALID_MESSAGE, "no"));
        assertThat(ProtocolCodec.refusal("{\"draft_id\":\"d1\"}", "no"))
                .isEqualTo(new ProtocolMessage.Error(null, "d1", ErrorCode.INVALID_MESSAGE, "no"));
        // An error names one of them at most.
        assertThat(ProtocolCodec.refusal("{\"draft_id\":\"d1\",\"session_id\":\"s1\"}", "no"))
                .isEqualTo(new ProtocolMessage.Error("s1", null, ErrorCode.INVALID_MESSAGE, "no"));
        for (String nameless : java.util.List.of("{not json", "", "[1]", "{\"session_id\":7}", "{\"session_id\":\"\"}")) {
            assertThat(ProtocolCodec.refusal(nameless, "no")).as(nameless)
                    .isEqualTo(new ProtocolMessage.Error(null, null, ErrorCode.INVALID_MESSAGE, "no"));
        }
    }

    @Test
    @Tag("MSG-17")
    void readsAnAnswer() {
        assertThat(ProtocolCodec.read(
                        "{\"type\":\"approval.answer\",\"session_id\":\"s1\",\"request_id\":\"r1\",\"option_id\":\"allow\"}"))
                .isEqualTo(new ApprovalAnswer("s1", "r1", "allow"));
    }

    @Test
    @Tag("MSG-16")
    void writesARequestWithoutAToolIdAsNoFieldAtAll() {
        String json = ProtocolCodec.write(new AgentApprovalRequest("s1", "m1", "r1", null, "other", "More permissions", "",
                List.of(new ApprovalOption("decline", "Decline", "reject_once"))));

        assertThat(json).isEqualTo("{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\","
                + "\"request_id\":\"r1\",\"kind\":\"other\",\"title\":\"More permissions\",\"details\":\"\","
                + "\"options\":[{\"id\":\"decline\",\"label\":\"Decline\",\"kind\":\"reject_once\"}]}");
    }

    @Test
    @Tag("MSG-3")
    void writesWhatIsNotKnownOfAModeAsNull() {
        String json = ProtocolCodec.write(new ProtocolMessage.ServiceReady(true, "1.0", List.of(new ProtocolMessage.Mode(
                "default", "Default", "Not known.", null, null, null, false, false, true, null)), "default", "r1", true));

        assertThat(json).isEqualTo("{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\","
                + "\"modes\":[{\"id\":\"default\",\"label\":\"Default\",\"description\":\"Not known.\",\"unasked\":null,"
                + "\"decides\":null,\"bounded_by\":null,\"safe\":false,\"hides_paths\":false,\"available\":true}],\"new_chat_mode\":\"default\","
                + "\"mode_reset_id\":\"r1\",\"folder_trusted\":true}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"unasked", "decides", "bounded_by"})
    @Tag("MSG-7")
    void rejectsAModeThatLeavesOutAProperty(String property) {
        String mode = "{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks.\",\"unasked\":null,\"decides\":null,"
                + "\"bounded_by\":null,\"safe\":true,\"hides_paths\":false,\"available\":true}";
        String ready = "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[%s],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}";

        assertThat(ProtocolCodec.read(ready.replace("%s", mode))).isInstanceOf(ProtocolMessage.ServiceReady.class);
        String without = mode.replace("\"" + property + "\":null,", "");
        assertThatThrownBy(() -> ProtocolCodec.read(ready.replace("%s", without))).isInstanceOf(ProtocolException.class);
    }

    @Test
    @Tag("MSG-7")
    @Tag("MSG-22")
    void aRequestToConfirmWritesAMissingUserAgentAsNullAndNeedsTheField() {
        String json = ProtocolCodec.write(new ProtocolMessage.PairingRequest("p1", "Browser", "127.0.0.1", null, "KXRT", 281));

        assertThat(json).isEqualTo("{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"Browser\","
                + "\"address\":\"127.0.0.1\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":281}");
        assertThat(ProtocolCodec.read(json)).isEqualTo(
                new ProtocolMessage.PairingRequest("p1", "Browser", "127.0.0.1", null, "KXRT", 281));
        assertThatThrownBy(() -> ProtocolCodec.read(json.replace("\"user_agent\":null,", "")))
                .isInstanceOf(ProtocolException.class);
    }

    @Test
    @Tag("MSG-24")
    void writesAnOutcomeNobodyDecidedWithoutADevice() {
        assertThat(ProtocolCodec.write(new ProtocolMessage.PairingClosed("p1", "left", null)))
                .isEqualTo("{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"left\"}");
    }

    @Test
    @Tag("TRUST-11")
    void anItemOfTrustHasNoFingerprint() {
        String json = ProtocolCodec.write(new ProtocolMessage.FolderTrustPage("fake", "/src", "9c1e", 0, List.of(
                new ProtocolMessage.TrustItem("hooks", "hook", "lint", "new", null, true, null)), null));

        assertThat(json).isEqualTo("{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\","
                + "\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"hooks\",\"kind\":\"hook\","
                + "\"name\":\"lint\",\"change\":\"new\",\"checked\":true}],\"next_cursor\":null}");
        assertThatThrownBy(() -> ProtocolCodec.read(json.replace("\"checked\":true", "\"checked\":true,\"fingerprint\":\"a\"")))
                .isInstanceOf(ProtocolException.class)
                .hasMessage("Unknown field: fingerprint");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"0\"", "true", "0.5", "null", "-1"})
    @Tag("MSG-7")
    void rejectsANumberOfTheOthersThatIsNotOne(String unchanged) {
        String page = "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\","
                + "\"unchanged\":" + unchanged + ",\"items\":[],\"next_cursor\":null}";

        assertThatThrownBy(() -> ProtocolCodec.read(page)).isInstanceOf(ProtocolException.class);
    }

    @Test
    void namesTheUnknownMessageKindInTheError() {
        assertThatThrownBy(() -> ProtocolCodec.read("{\"type\":\"user.typing\",\"session_id\":\"s1\"}"))
                .isInstanceOf(ProtocolException.class)
                .hasMessageContaining("user.typing");
    }
}
