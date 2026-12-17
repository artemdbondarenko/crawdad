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
            Map.entry("ServiceReady", "service.ready"),
            Map.entry("SessionList", "session.list"),
            Map.entry("SessionListPage", "session.list.page"),
            Map.entry("SessionOpen", "session.open"),
            Map.entry("SessionOpened", "session.opened"),
            Map.entry("SessionClose", "session.close"),
            Map.entry("SessionHistory", "session.history"),
            Map.entry("SessionHistoryPage", "session.history.page"),
            Map.entry("SessionChanged", "session.changed"),
            Map.entry("SessionBusy", "session.busy"),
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
                defined.put(name, typeOf(schemaJson, definition)));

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

    static final String SUMMARY =
            "{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\"}";

    /** The same text with {@code SUMMARY} put in place of each {@code %s}. */
    static String withSummary(String message) {
        return message.replace("%s", SUMMARY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // a text that names both its chat and a new chat, or neither
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"draft_id\":\"d1\",\"text\":\"hello\"}",
        "{\"type\":\"user.message\",\"draft_id\":\"\",\"text\":\"hello\"}",
        // an error that names both
        "{\"type\":\"error\",\"session_id\":\"s1\",\"draft_id\":\"d1\",\"message\":\"bad\"}",
        // service.ready without markdown_version, with a version that is not MAJOR.MINOR, or with a session
        "{\"type\":\"service.ready\",\"can_stop\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1\"}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"session_id\":\"s1\"}",
        // a list request with an empty cursor; a page without next_cursor or with a summary of an unknown state
        "{\"type\":\"session.list\",\"cursor\":\"\"}",
        "{\"type\":\"session.list.page\",\"sessions\":[]}",
        "{\"type\":\"session.list.page\",\"sessions\":[{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"busy\"}],\"next_cursor\":null}",
        // a summary with a time that is not UTC with Z, or with the adapter's id of the session
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00+01:00\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\"}}",
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"external_id\":\"thread-1\"}}",
        // opening, closing or a busy chat without the chat; a history request with an empty cursor
        "{\"type\":\"session.open\"}",
        "{\"type\":\"session.close\",\"session_id\":\"\"}",
        "{\"type\":\"session.busy\"}",
        "{\"type\":\"session.history\",\"session_id\":\"s1\",\"before\":\"\"}",
        // session.opened without its summary; session.changed without one
        "{\"type\":\"session.opened\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.changed\"}",
        // a history page without before, with an entry of no or an unknown kind, or with fields an entry does not have
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[]}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"song\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"user\",\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\",\"kind\":\"execute\"}],\"before\":null}",
        // an answer without end, with an unknown end; a request without outcome; a note of an unknown kind
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"\",\"end\":\"done\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"approval\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"other\",\"title\":\"t\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\"}]}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"note\",\"note\":\"forgotten\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}"
    })
    @Tag("MSG-7")
    @Tag("SES-5")
    void rejectsChatMessagesOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    @Test
    @Tag("SES-5")
    void noMessageCarriesTheAdaptersIdOfASession() throws IOException {
        assertThat(Files.readString(PROTOCOL_SCHEMA)).doesNotContainIgnoringCase("external");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hello\"}",
        "{\"type\":\"error\",\"message\":\"Not a protocol message\"}",
        "{\"type\":\"error\",\"draft_id\":\"d1\",\"message\":\"Too many new chats\"}",
        "{\"type\":\"session.opened\",\"session_id\":\"s1\",\"summary\":%s}",
        "{\"type\":\"session.list.page\",\"sessions\":[%s,%s],\"next_cursor\":null}"
    })
    @Tag("SES-2")
    @Tag("MSG-8")
    void acceptsTheChatMessagesOfTheContract(String message) {
        assertThat(validate(withSummary(message))).isEmpty();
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

    /** The {@code type} of a message definition; a message of several shapes takes it from each of them alike. */
    static String typeOf(JsonNode schema, JsonNode definition) {
        if (!definition.has("oneOf")) {
            return definition.at("/properties/type/const").asString();
        }
        List<String> types = new ArrayList<>();
        for (JsonNode shape : definition.get("oneOf")) {
            String name = shape.get("$ref").asString().replace("#/$defs/", "");
            types.add(schema.get("$defs").get(name).at("/properties/type/const").asString());
        }
        assertThat(types).as("types of %s", definition).hasSizeGreaterThan(1).containsOnly(types.getFirst());
        return types.getFirst();
    }

    private static List<Error> validate(String message) {
        return schema.validate(message, InputFormat.JSON);
    }
}
