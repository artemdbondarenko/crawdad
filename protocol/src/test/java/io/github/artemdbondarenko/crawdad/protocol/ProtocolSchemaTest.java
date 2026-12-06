package io.github.artemdbondarenko.crawdad.protocol;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Checks the messages described in the protocol schema: what it accepts and what it rejects. */
class ProtocolSchemaTest {

    private static final Path PROTOCOL_SCHEMA = Path.of("schema", "crawdad-protocol.schema.json");

    /** Message kinds of the protocol, keyed by their name in {@code $defs}. */
    private static final Map<String, String> MESSAGE_TYPES = Map.ofEntries(
            Map.entry("SessionStarted", "session.started"),
            Map.entry("UserMessage", "user.message"),
            Map.entry("ApprovalAnswer", "approval.answer"),
            Map.entry("TurnStop", "turn.stop"),
            Map.entry("AgentMessageStart", "agent.message.start"),
            Map.entry("AgentMessageDelta", "agent.message.delta"),
            Map.entry("AgentMessageEnd", "agent.message.end"),
            Map.entry("AgentMessageStopped", "agent.message.stopped"),
            Map.entry("AgentTool", "agent.tool"),
            Map.entry("AgentApprovalRequest", "agent.approval.request"),
            Map.entry("AgentApprovalClosed", "agent.approval.closed"),
            Map.entry("Error", "error"));

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode schemaJson;
    private static Schema schema;

    @BeforeAll
    static void loadSchema() throws IOException {
        String text = Files.readString(PROTOCOL_SCHEMA);
        schemaJson = JSON.readTree(text);
        schema = SchemaRegistry.withDialect(Dialects.getDraft202012()).getSchema(text, InputFormat.JSON);
    }

    @Test
    @Tag("MSG-2")
    void definesExactlyTheMessagesOfTheContract() {
        Map<String, String> defined = new HashMap<>();
        messageDefinitions().forEach((name, definition) ->
                defined.put(name, definition.at("/properties/type/const").asString()));

        assertThat(defined).isEqualTo(MESSAGE_TYPES);
    }

    @Test
    void everyMessageHasExamplesAndTheyAreValid() {
        List<String> checked = new ArrayList<>();
        messageDefinitions().forEach((name, definition) -> {
            JsonNode examples = definition.get("examples");
            assertThat(examples).as("examples of %s", name).isNotNull().isNotEmpty();
            for (JsonNode example : examples) {
                assertThat(validate(example.toString())).as("example %s", example).isEmpty();
                checked.add(example.get("type").asString());
            }
        });

        assertThat(checked).containsAll(MESSAGE_TYPES.values());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // no session_id
        "{\"type\":\"user.message\",\"text\":\"hello\"}",
        // unknown message kind
        "{\"type\":\"user.typing\",\"session_id\":\"s1\"}",
        // a field the message does not have
        "{\"type\":\"session.started\",\"session_id\":\"s1\",\"extra\":true}",
        // a field of the wrong type
        "{\"type\":\"agent.message.delta\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"text\":42}",
        // a response event without message_id
        "{\"type\":\"agent.message.end\",\"session_id\":\"s1\"}",
        // an empty session_id
        "{\"type\":\"session.started\",\"session_id\":\"\"}",
        // no type at all
        "{\"session_id\":\"s1\"}"
    })
    @Tag("MSG-7")
    void rejectsMessagesOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // session.started without can_stop, or with a string for it
        "{\"type\":\"session.started\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.started\",\"session_id\":\"s1\",\"can_stop\":\"true\"}",
        // a tool call with a status outside the list, or with an empty kind
        "{\"type\":\"agent.tool\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"tool_id\":\"t1\",\"kind\":\"execute\",\"title\":\"ls\",\"status\":\"cancelled\"}",
        "{\"type\":\"agent.tool\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"tool_id\":\"t1\",\"kind\":\"\",\"title\":\"ls\",\"status\":\"running\"}",
        // a request without options, with no option, with an option of an unknown kind or with an extra field
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\"}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow\"}]}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\",\"color\":\"red\"}]}",
        // a request with an empty tool_id
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"tool_id\":\"\",\"kind\":\"execute\",\"title\":\"Run\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\"}]}",
        // an answer without its option, a stop with a field it does not have
        "{\"type\":\"approval.answer\",\"session_id\":\"s1\",\"request_id\":\"r1\"}",
        "{\"type\":\"turn.stop\",\"session_id\":\"s1\",\"message_id\":\"m1\"}"
    })
    @Tag("MSG-7")
    void rejectsRequestsAndToolCallsOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    /** The message kinds the root accepts: definitions referenced from its {@code oneOf}, by name. */
    private static Map<String, JsonNode> messageDefinitions() {
        Map<String, JsonNode> definitions = new HashMap<>();
        for (JsonNode ref : schemaJson.get("oneOf")) {
            String name = ref.get("$ref").asString().replace("#/$defs/", "");
            definitions.put(name, schemaJson.get("$defs").get(name));
        }
        return definitions;
    }

    private static List<Error> validate(String message) {
        return schema.validate(message, InputFormat.JSON);
    }
}
