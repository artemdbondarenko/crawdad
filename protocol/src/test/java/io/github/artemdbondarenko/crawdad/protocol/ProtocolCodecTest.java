package io.github.artemdbondarenko.crawdad.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageDelta;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalOption;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionStarted;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProtocolCodecTest {

    @Test
    @Tag("MSG-2")
    void readsAMessageIntoItsRecord() {
        ProtocolMessage message = ProtocolCodec.read("{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"hello\"}");

        assertThat(message).isEqualTo(new UserMessage("s1", "hello"));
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
        "{\"type\":\"session.started\",\"session_id\":\"s1\",\"extra\":true}",
        // a required field is missing
        "{\"type\":\"user.message\",\"session_id\":\"s1\"}",
        // a required field is empty
        "{\"type\":\"session.started\",\"session_id\":\"\"}",
        // a required field is null
        "{\"type\":\"agent.message.delta\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"text\":null}",
        // a string field holds a number, a boolean or a fraction: the schema wants a string
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":42}",
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":true}",
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":1.5}",
        "{\"type\":\"user.message\",\"session_id\":7,\"text\":\"hello\"}",
        // the same field twice: which one counts would be a guess
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"a\",\"text\":\"b\"}",
        // can_stop missing, null, or not a boolean
        "{\"type\":\"session.started\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.started\",\"session_id\":\"s1\",\"can_stop\":null}",
        "{\"type\":\"session.started\",\"session_id\":\"s1\",\"can_stop\":\"true\"}",
        "{\"type\":\"session.started\",\"session_id\":\"s1\",\"can_stop\":1}",
        // a request whose options are missing, empty, hold null, an unknown kind or an extra field
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\"}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[null]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow\"}]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\",\"color\":\"red\"}]}",
        // an answer whose option is a number
        "{\"type\":\"approval.answer\",\"session_id\":\"s1\",\"request_id\":\"r1\",\"option_id\":1}"
    })
    @Tag("MSG-7")
    void rejectsWhatIsNotAProtocolMessage(String json) {
        assertThatThrownBy(() -> ProtocolCodec.read(json))
                .isInstanceOf(ProtocolException.class)
                .hasMessageNotContaining("tools.jackson");
    }

    @Test
    @Tag("MSG-3")
    void readsCanStop() {
        assertThat(ProtocolCodec.read("{\"type\":\"session.started\",\"session_id\":\"s1\",\"can_stop\":true}"))
                .isEqualTo(new SessionStarted("s1", true));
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
    void namesTheUnknownMessageKindInTheError() {
        assertThatThrownBy(() -> ProtocolCodec.read("{\"type\":\"user.typing\",\"session_id\":\"s1\"}"))
                .isInstanceOf(ProtocolException.class)
                .hasMessageContaining("user.typing");
    }
}
