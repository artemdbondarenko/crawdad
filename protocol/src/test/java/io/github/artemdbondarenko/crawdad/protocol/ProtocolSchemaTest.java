package io.github.artemdbondarenko.crawdad.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Checks the messages described in the protocol schema: what it accepts and what it rejects. */
class ProtocolSchemaTest {

    private static final Path PROTOCOL_SCHEMA = Path.of("schema", "crawdad-protocol.schema.json");

    /** Message kinds of the protocol, keyed by their name in {@code $defs}. */
    private static final Map<String, String> MESSAGE_TYPES = Map.ofEntries(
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
            Map.entry("SessionModeSet", "session.mode.set"),
            Map.entry("SessionRename", "session.rename"),
            Map.entry("SessionPinSet", "session.pin.set"),
            Map.entry("SessionArchiveSet", "session.archive.set"),
            Map.entry("SessionDelete", "session.delete"),
            Map.entry("SessionDeleted", "session.deleted"),
            Map.entry("SettingsNewChatModeSet", "settings.new_chat_mode.set"),
            Map.entry("SettingsChanged", "settings.changed"),
            Map.entry("FolderTrustGet", "folder.trust.get"),
            Map.entry("FolderTrustPage", "folder.trust.page"),
            Map.entry("FolderTrustGive", "folder.trust.give"),
            Map.entry("FolderTrustChanged", "folder.trust.changed"),
            Map.entry("ChangesChanged", "changes.changed"),
            Map.entry("ChangesWatch", "changes.watch"),
            Map.entry("ChangesList", "changes.list"),
            Map.entry("ChangesPage", "changes.page"),
            Map.entry("ChangesFile", "changes.file"),
            Map.entry("ChangesFilePage", "changes.file.page"),
            Map.entry("UserMessage", "user.message"),
            Map.entry("UserPicturesUnseen", "user.pictures.unseen"),
            Map.entry("ApprovalAnswer", "approval.answer"),
            Map.entry("TurnStop", "turn.stop"),
            Map.entry("AgentMessageStart", "agent.message.start"),
            Map.entry("AgentMessageDelta", "agent.message.delta"),
            Map.entry("AgentMessageEnd", "agent.message.end"),
            Map.entry("AgentMessageStopped", "agent.message.stopped"),
            Map.entry("AgentTool", "agent.tool"),
            Map.entry("AgentPicture", "agent.picture"),
            Map.entry("AgentApprovalRequest", "agent.approval.request"),
            Map.entry("AgentApprovalClosed", "agent.approval.closed"),
            Map.entry("PairingRequest", "pairing.request"),
            Map.entry("PairingAnswer", "pairing.answer"),
            Map.entry("PairingClosed", "pairing.closed"),
            Map.entry("PairingNotice", "pairing.notice"),
            Map.entry("Error", "error"));

    /** The field {@code modes} of a valid {@code service.ready}. */
    private static final String MODES = ",\"modes\":"
            + "[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":null,\"decides\":null,\"bounded_by\":null,\"safe\":true,\"hides_paths\":true,\"available\":true}]";

    private static final String PICTURE = "8f1c0a7be2d94c35a6107f3e5b2c9de2";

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

    @Test
    @Tag("MSG-10")
    void theCodesOfErrorsAreThoseOfTheSpecification() throws IOException {
        String specification = Files.readString(PROTOCOL_SCHEMA.resolveSibling("../../specs/conversation.md"));
        String table = specification.substring(specification.indexOf("### Codes of errors"),
                specification.indexOf("A code MUST NOT be reused"));
        List<String> specified = Pattern.compile("^\\| `([a-z_]+)` \\| ", Pattern.MULTILINE).matcher(table)
                .results().map(row -> row.group(1)).filter(code -> !code.equals("code")).toList();
        List<String> inSchema = new ArrayList<>();
        schemaJson.get("$defs").get("ErrorCode").get("enum").forEach(code -> inSchema.add(code.asString()));

        assertThat(inSchema).isEqualTo(specified);
        assertThat(ErrorCode.values()).extracting(ErrorCode::value).isEqualTo(specified);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // no code, and one that is not in the list
        "{\"type\":\"error\",\"message\":\"bad\"}",
        "{\"type\":\"error\",\"code\":\"odd\",\"message\":\"bad\"}",
        // item_kind without its code, the code without it, and a kind that is not in the list
        "{\"type\":\"error\",\"code\":\"agent_failed\",\"item_kind\":\"hook\",\"message\":\"bad\"}",
        "{\"type\":\"error\",\"code\":\"configuration_item_too_long\",\"message\":\"bad\"}",
        "{\"type\":\"error\",\"code\":\"configuration_item_too_long\",\"item_kind\":\"odd\",\"message\":\"bad\"}"
    })
    @Tag("MSG-10")
    void rejectsAnErrorWithoutItsCode(String message) {
        assertThat(validate(message)).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(message)).isInstanceOf(ProtocolException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // no session_id
        "{\"type\":\"user.message\",\"text\":\"hello\",\"mode_id\":\"ask\"}",
        // unknown message kind
        "{\"type\":\"user.typing\",\"session_id\":\"s1\"}",
        // a field the message does not have
        "{\"type\":\"turn.stop\",\"session_id\":\"s1\",\"extra\":true}",
        // a field of the wrong type
        "{\"type\":\"agent.message.delta\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"text\":42}",
        // a response event without message_id
        "{\"type\":\"agent.message.end\",\"session_id\":\"s1\"}",
        // an empty session_id
        "{\"type\":\"turn.stop\",\"session_id\":\"\"}",
        // no type at all
        "{\"session_id\":\"s1\"}"
    })
    @Tag("MSG-7")
    void rejectsMessagesOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // service.ready without can_stop, or with a string for it
        "{\"type\":\"service.ready\",\"markdown_version\":\"1.0\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"markdown_version\":\"1.0\",\"can_stop\":\"true\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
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

    /** The schema and the reader take and refuse the same messages with pictures. */
    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    @Tag("PIC-6")
    @Tag("PIC-18")
    void acceptsAMessageWithPicturesAndNoText(int count) {
        String message = withPictures("", Collections.nCopies(count, PICTURE));

        assertThat(validate(message)).isEmpty();
        assertThat(ProtocolCodec.read(message)).isEqualTo(new ProtocolMessage.UserMessage("s1", null, "", "ask",
                Collections.nCopies(count, PICTURE)));
    }

    static List<List<String>> wrongPictures() {
        return List.of(List.of(), Collections.nCopies(11, PICTURE), List.of(""), List.of(PICTURE.substring(1)),
                List.of(PICTURE + "0"), List.of(PICTURE.toUpperCase(Locale.ROOT)), List.of("../" + PICTURE.substring(3)),
                List.of(PICTURE + "\n"));
    }

    @ParameterizedTest
    @MethodSource("wrongPictures")
    @Tag("PIC-9")
    @Tag("PIC-18")
    void rejectsPicturesOutsideTheContract(List<String> pictures) {
        String message = withPictures("look", pictures);

        assertThat(validate(message)).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(message)).isInstanceOf(ProtocolException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // a message with neither a text nor pictures
        "{\"entry\":\"user\",\"text\":\"\",\"at\":\"2026-12-12T10:00:00Z\"}",
        // unseen without pictures, and false
        "{\"entry\":\"user\",\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\",\"unseen\":true}",
        "{\"entry\":\"user\",\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\",\"unseen\":false,\"pictures\":[{\"id\":\"" + PICTURE
                + "\",\"type\":\"image/png\",\"width\":1,\"height\":1}]}",
        // a picture of another format, of no width, and without its height
        "{\"entry\":\"user\",\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[{\"id\":\"" + PICTURE
                + "\",\"type\":\"image/gif\",\"width\":1,\"height\":1}]}",
        "{\"entry\":\"user\",\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[{\"id\":\"" + PICTURE
                + "\",\"type\":\"image/png\",\"width\":0,\"height\":1}]}",
        "{\"entry\":\"user\",\"text\":\"hi\",\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[{\"id\":\"" + PICTURE
                + "\",\"type\":\"image/png\",\"width\":1}]}"
    })
    @Tag("PIC-7")
    void rejectsAnEntryOfTheOwnerOutsideTheContract(String entry) {
        String page = "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[" + entry
                + "],\"before\":null}";

        assertThat(validate(page)).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(page)).isInstanceOf(ProtocolException.class);
    }

    private static final String FILE = "{\"id\":\"" + PICTURE + "\",\"type\":\"image/png\",\"width\":1,\"height\":1}";

    @ParameterizedTest
    @ValueSource(strings = {
        "\"place\":1,\"source\":\"a.png\",\"picture\":FILE",
        "\"place\":100,\"source\":\"a.png\",\"problem\":\"too_many\"",
        "\"place\":1,\"source\":\"a.png\",\"problem\":\"missing\"",
        "\"place\":1,\"source\":\"a.png\",\"problem\":\"unsupported\"",
        "\"place\":1,\"source\":\"a.png\",\"problem\":\"too_large\"",
        "\"place\":2,\"source\":\"a.png\",\"shown\":true"
    })
    @Tag("PIC-24")
    @Tag("PIC-27")
    void acceptsWhatBecameOfAnImage(String fields) {
        assertAccepted(agentPicture(fields));
        assertAccepted(page("{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"\",\"end\":null,"
                + "\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[{" + fields + "}]}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"picture\":FILE", "\"problem\":\"no_space\""})
    @Tag("PIC-26")
    @Tag("PIC-27")
    void acceptsWhatBecameOfAPictureOfTheAdapter(String fields) {
        assertAccepted(agentPicture(fields));
        assertAccepted(page("{\"entry\":\"picture\",\"message_id\":\"m1\"," + fields + "}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // nothing that became of it, and two or three of them
        "\"place\":1,\"source\":\"a.png\"",
        "\"place\":1,\"source\":\"a.png\",\"picture\":FILE,\"problem\":\"missing\"",
        "\"place\":1,\"source\":\"a.png\",\"picture\":FILE,\"shown\":true",
        "\"place\":1,\"source\":\"a.png\",\"problem\":\"missing\",\"shown\":true",
        "\"place\":1,\"source\":\"a.png\",\"picture\":FILE,\"problem\":\"missing\",\"shown\":true",
        // a reason that is not in the list, and shown that is false
        "\"place\":1,\"source\":\"a.png\",\"problem\":\"odd\"",
        "\"place\":1,\"source\":\"a.png\",\"shown\":false",
        // no such place, a place without its source, the source without its place, and an empty one
        "\"place\":0,\"source\":\"a.png\",\"problem\":\"missing\"",
        "\"place\":1,\"problem\":\"missing\"",
        "\"source\":\"a.png\",\"problem\":\"missing\"",
        "\"place\":1,\"source\":\"\",\"problem\":\"missing\""
    })
    @Tag("PIC-27")
    void rejectsAnImageOutsideTheContract(String fields) {
        assertRefused(agentPicture(fields));
        assertRefused(page("{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"\",\"end\":null,"
                + "\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[{" + fields + "}]}"));
    }

    @Test
    @Tag("PIC-26")
    @Tag("PIC-27")
    void rejectsAPictureOfTheAdapterOutsideTheContract() {
        // An image that is shown already has its place in the text.
        assertRefused(agentPicture("\"shown\":true"));
        for (String fields : List.of("\"shown\":true", "\"picture\":FILE,\"problem\":\"missing\"", "\"problem\":\"odd\"",
                "\"place\":1,\"source\":\"a.png\",\"problem\":\"missing\"")) {
            assertRefused(page("{\"entry\":\"picture\",\"message_id\":\"m1\"," + fields + "}"));
        }
        assertRefused(page("{\"entry\":\"picture\",\"message_id\":\"m1\"}"));
        assertRefused(page("{\"entry\":\"agent\",\"message_id\":\"m1\",\"text\":\"\",\"end\":null,"
                + "\"at\":\"2026-12-12T10:00:00Z\",\"pictures\":[]}"));
    }

    private static String agentPicture(String fields) {
        return "{\"type\":\"agent.picture\",\"session_id\":\"s1\",\"message_id\":\"m1\"," + fields + "}";
    }

    private static String page(String entry) {
        return "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[" + entry
                + "],\"before\":null}";
    }

    private void assertAccepted(String message) {
        String whole = message.replace("FILE", FILE);
        assertThat(validate(whole)).as(whole).isEmpty();
        assertThat(JSON.readTree(ProtocolCodec.write(ProtocolCodec.read(whole)))).isEqualTo(JSON.readTree(whole));
    }

    private void assertRefused(String message) {
        String whole = message.replace("FILE", FILE);
        assertThat(validate(whole)).as(whole).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(whole)).as(whole).isInstanceOf(ProtocolException.class);
    }

    private static String withPictures(String text, List<String> pictures) {
        return JSON.writeValueAsString(Map.of("type", "user.message", "session_id", "s1", "text", text, "mode_id",
                "ask", "pictures", pictures));
    }

    /** The schema and the reader take and refuse the same names. */
    @ParameterizedTest
    @ValueSource(strings = {"Release notes", "x", " x ", "\u00a0\u00e9", "\ud83e\udd9e", "a\u200db"})
    @Tag("SES-37")
    void acceptsANameOfAChat(String title) {
        assertThat(validate(rename(title))).isEmpty();
        assertThat(ProtocolCodec.read(rename(title)))
                .isEqualTo(new ProtocolMessage.SessionRename("s1", title));
        String longest = "\ud83e\udd9e".repeat(100);
        assertThat(validate(rename(longest))).isEmpty();
        assertThat(ProtocolCodec.read(rename(longest))).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\u00a0\u2003\u3000", "a\nb", "a\n", "a\r", "\ta", "a\u0000b", "a\u0085b", "a\u2028b",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    @Tag("SES-37")
    void rejectsWhatIsNotANameOfAChat(String title) {
        assertThat(validate(rename(title))).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(rename(title))).isInstanceOf(ProtocolException.class);
    }

    private static String rename(String title) {
        return JSON.writeValueAsString(Map.of("type", "session.rename", "session_id", "s1", "title", title));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"type\":\"session.rename\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.pin.set\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.pin.set\",\"session_id\":\"s1\",\"pinned\":\"true\"}",
        "{\"type\":\"session.pin.set\",\"pinned\":true}",
        "{\"type\":\"session.archive.set\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.archive.set\",\"session_id\":\"s1\",\"archived\":1}",
        "{\"type\":\"session.delete\",\"session_id\":\"s1\"}",
        "{\"type\":\"session.delete\",\"session_id\":\"s1\",\"state\":\"idle\"}",
        "{\"type\":\"session.delete\",\"session_id\":\"s1\",\"last_turn_at\":\"2026-12-12T10:00:00Z\"}",
        "{\"type\":\"session.delete\",\"session_id\":\"s1\",\"state\":\"idle\","
                + "\"last_turn_at\":\"2026-12-12T10:00:00Z\","
                + "\"subchats\":[{\"session_id\":\"s2\",\"state\":\"idle\"}]}",
        "{\"type\":\"session.delete\",\"session_id\":\"s1\",\"state\":\"idle\","
                + "\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"subchats\":[null]}",
        "{\"type\":\"session.deleted\",\"session_id\":\"s1\"}"
    })
    @Tag("SES-37")
    @Tag("SES-38")
    @Tag("SES-39")
    @Tag("SES-41")
    void rejectsAChangeOfAChatWithoutItsFields(String message) {
        assertThat(validate(message)).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(message)).isInstanceOf(ProtocolException.class);
    }

    static final String SUMMARY =
            "{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"pinned\":false,\"archived\":false,\"can_fork\":true}";

    /** The same text with {@code SUMMARY} put in place of each {@code %s}. */
    static String withSummary(String message) {
        return message.replace("%s", SUMMARY);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // a text that names both its chat and a new chat, or neither
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"draft_id\":\"d1\",\"text\":\"hello\",\"mode_id\":\"ask\"}",
        "{\"type\":\"user.message\",\"draft_id\":\"\",\"text\":\"hello\",\"mode_id\":\"ask\"}",
        // an error that names both
        "{\"type\":\"error\",\"session_id\":\"s1\",\"draft_id\":\"d1\",\"code\":\"invalid_message\",\"message\":\"bad\"}",
        // service.ready without markdown_version, with a version that is not MAJOR.MINOR, or with a session
        "{\"type\":\"service.ready\",\"can_stop\":true" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"session_id\":\"s1\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // a list request with an empty cursor; a page without next_cursor or with a summary of an unknown state
        "{\"type\":\"session.list\",\"cursor\":\"\"}",
        "{\"type\":\"session.list.page\",\"sessions\":[]}",
        "{\"type\":\"session.list.page\",\"sessions\":[{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"busy\",\"mode_id\":\"ask\"}],\"next_cursor\":null}",
        // a summary with a time that is not UTC with Z, or with the adapter's id of the session
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00+01:00\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"pinned\":false,\"archived\":false}}",
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"external_id\":\"thread-1\"}}",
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
        "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hello\",\"mode_id\":\"ask\"}",
        "{\"type\":\"error\",\"code\":\"invalid_message\",\"message\":\"Not a protocol message\"}",
        "{\"type\":\"error\",\"draft_id\":\"d1\",\"code\":\"too_many_new_chats\",\"message\":\"Too many new chats\"}",
        "{\"type\":\"session.opened\",\"session_id\":\"s1\",\"summary\":%s}",
        "{\"type\":\"session.list.page\",\"sessions\":[%s,%s],\"next_cursor\":null}"
    })
    @Tag("SES-2")
    @Tag("MSG-8")
    void acceptsTheChatMessagesOfTheContract(String message) {
        assertThat(validate(withSummary(message))).isEmpty();
    }

    @Test
    @Tag("SES-47")
    void theFirstMessageOfASubchatNamesItsMainChatTogetherWithAReset() {
        String first = "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hello\",\"mode_id\":\"ask\"%s}";
        String both = ",\"main_session_id\":\"s1\",\"mode_reset_id\":\"r1\"";

        assertThat(validate(first.formatted(both))).isEmpty();
        assertThat(validate(first.formatted(both + ",\"without_fork\":true"))).isEmpty();
        assertThat(validate(first.formatted(",\"main_session_id\":\"s1\""))).isNotEmpty();
        assertThat(validate(first.formatted(",\"mode_reset_id\":\"r1\""))).isNotEmpty();
        assertThat(validate(first.formatted(",\"without_fork\":false"))).isNotEmpty();
        assertThat(validate(first.formatted(both).replace("draft_id", "session_id"))).isNotEmpty();
    }

    @Test
    @Tag("SES-46")
    void aSummaryNamesTheMainChatTogetherWithWhetherTheSubchatStartedWithoutAFork() {
        String summary = "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\","
                + "\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"ask\",\"pinned\":false,"
                + "\"archived\":false,\"can_fork\":true%s}}";

        assertThat(validate(summary.formatted(""))).isEmpty();
        assertThat(validate(summary.formatted(",\"main_session_id\":\"s0\",\"without_fork\":true"))).isEmpty();
        assertThat(validate(summary.formatted(",\"main_session_id\":\"s0\""))).isNotEmpty();
        assertThat(validate(summary.formatted(",\"without_fork\":false"))).isNotEmpty();
        assertThat(validate(summary.formatted(",\"main_session_id\":\"\",\"without_fork\":false"))).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // an id that is not lower-case ASCII, starts with a digit or is too long
        "{\"type\":\"session.mode.set\",\"session_id\":\"s1\",\"mode_id\":\"Ask\"}",
        "{\"type\":\"session.mode.set\",\"session_id\":\"s1\",\"mode_id\":\"1ask\"}",
        "{\"type\":\"settings.changed\",\"new_chat_mode\":\"abbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\",\"mode_reset_id\":\"r1\"}",
        // a change of a mode without its chat or its mode; the mode of a new chat with a chat
        "{\"type\":\"session.mode.set\",\"mode_id\":\"ask\"}",
        "{\"type\":\"session.mode.set\",\"session_id\":\"s1\"}",
        "{\"type\":\"settings.new_chat_mode.set\"}",
        "{\"type\":\"settings.new_chat_mode.set\",\"session_id\":\"s1\",\"mode_id\":\"ask\"}",
        "{\"type\":\"settings.changed\"}",
        // no modes; a label that is empty or too long; a description that is empty
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // a property that is missing: one that is not known is null
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // a property outside its list, or twice in it
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"delete\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"edit\",\"edit\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"agent\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"container\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // a mode without safe; with null for available; unavailable without the reason; available with one; another reason
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":null}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":false}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true,\"unavailable_because\":\"home_folder\"}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":false,\"unavailable_because\":\"other\"}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        // a text, a summary and service.ready without a field about modes or trust
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"hi\"}",
        "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hi\"}",
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"pinned\":false,\"archived\":false}}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\"" + MODES + ",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\"}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\"" + MODES + ",\"new_chat_mode\":\"ask\",\"folder_trusted\":true}",
        "{\"type\":\"settings.changed\",\"new_chat_mode\":\"ask\"}",
        // a text, a summary and an option with an empty mode
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"hi\",\"mode_id\":\"\"}",
        "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hi\",\"mode_id\":\"\"}",
        "{\"type\":\"session.changed\",\"summary\":{\"session_id\":\"s1\",\"title\":\"t\",\"created_at\":\"2026-12-12T10:00:00Z\",\"last_turn_at\":\"2026-12-12T10:00:00Z\",\"state\":\"idle\",\"mode_id\":\"\",\"pinned\":false,\"archived\":false}}",
        "{\"type\":\"agent.approval.request\",\"session_id\":\"s1\",\"message_id\":\"m1\",\"request_id\":\"r1\",\"kind\":\"edit\",\"title\":\"t\",\"details\":\"\",\"options\":[{\"id\":\"a\",\"label\":\"Allow\",\"kind\":\"allow_once\",\"mode_id\":\"\"}]}",
        // a change by nobody known, by the owner without the device, by a reset with one
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"service\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"owner\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"reset\",\"device\":\"Phone\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}"
    })
    @Tag("MSG-7")
    void rejectsMessagesOfModesOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"type\":\"session.mode.set\",\"session_id\":\"s1\",\"mode_id\":\"ask\"}",
        "{\"type\":\"settings.new_chat_mode.set\",\"mode_id\":\"abbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\"}",
        "{\"type\":\"settings.changed\",\"new_chat_mode\":\"auto-2\",\"mode_reset_id\":\"r1\"}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":null,\"decides\":null,\"bounded_by\":null,\"safe\":true,\"hides_paths\":true,\"available\":true}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":false,\"unavailable_because\":\"data_directory\"}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":false,\"unavailable_because\":\"home_folder\"}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\",\"modes\":[{\"id\":\"ask\",\"label\":\"Ask\",\"description\":\"Asks first.\",\"unasked\":[\"read_command\"],\"decides\":\"owner\",\"bounded_by\":\"os_sandbox\",\"safe\":true,\"hides_paths\":true,\"available\":false,\"unavailable_because\":\"home_folder\"}],\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":true}",
        "{\"type\":\"service.ready\",\"can_stop\":true,\"markdown_version\":\"1.0\"" + MODES + ",\"new_chat_mode\":\"ask\",\"mode_reset_id\":\"r1\",\"folder_trusted\":false}",
        "{\"type\":\"user.message\",\"session_id\":\"s1\",\"text\":\"hi\",\"mode_id\":\"ask\"}",
        "{\"type\":\"user.message\",\"draft_id\":\"d1\",\"text\":\"hi\",\"mode_id\":\"ask\"}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"owner\",\"device\":\"Phone\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"agent\",\"device\":\"Phone\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}",
        "{\"type\":\"session.history.page\",\"session_id\":\"s1\",\"entries\":[{\"entry\":\"mode\",\"mode_id\":\"ask\",\"by\":\"reset\",\"at\":\"2026-12-12T10:00:00Z\"}],\"before\":null}"
    })
    @Tag("MSG-3")
    @Tag("SES-28")
    @Tag("SES-30")
    @Tag("SES-34")
    void acceptsTheMessagesOfModesOfTheContract(String message) {
        assertThat(validate(message)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // the fingerprint of a single item
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"new\",\"checked\":true,\"fingerprint\":\"9c1e\"}],\"next_cursor\":null}",
        // an item without path, kind, change or checked, or with a value outside its list
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"kind\":\"instructions\",\"change\":\"new\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"\",\"kind\":\"instructions\",\"change\":\"new\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"change\":\"new\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"script\",\"change\":\"new\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"same\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"new\"}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"new\",\"checked\":true,\"link\":\"broken\"}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"new\",\"checked\":true,\"name\":\"\"}],\"next_cursor\":null}",
        // changed lines of what is not instructions, or of what was removed
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"hook\",\"change\":\"new\",\"checked\":true,\"diff\":\"+x\"}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"removed\",\"checked\":true,\"diff\":\"-x\"}],\"next_cursor\":null}",
        // a page without its adapter, folder or fingerprint, without next_cursor, or with a wrong number of the others
        "{\"type\":\"folder.trust.page\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"unchanged\":0,\"items\":[],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[]}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":-1,\"items\":[],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":\"0\",\"items\":[],\"next_cursor\":null}",
        // trust without what is trusted; a change without its value; a request with an empty cursor
        "{\"type\":\"folder.trust.give\",\"adapter\":\"fake\",\"folder\":\"/src\"}",
        "{\"type\":\"folder.trust.give\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"\"}",
        "{\"type\":\"folder.trust.give\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\"}",
        "{\"type\":\"folder.trust.give\",\"adapter\":\"fake\",\"fingerprint\":\"9c1e\"}",
        "{\"type\":\"folder.trust.changed\"}",
        "{\"type\":\"folder.trust.changed\",\"trusted\":\"yes\"}",
        "{\"type\":\"folder.trust.get\",\"cursor\":\"\"}"
    })
    @Tag("MSG-7")
    @Tag("TRUST-11")
    void rejectsMessagesOfTrustOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"type\":\"folder.trust.get\"}",
        "{\"type\":\"folder.trust.get\",\"cursor\":\"c2\"}",
        "{\"type\":\"folder.trust.give\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\"}",
        "{\"type\":\"folder.trust.changed\",\"trusted\":true}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"new\",\"checked\":true,\"diff\":\"+Be brief.\"}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"FAKE.md\",\"kind\":\"instructions\",\"change\":\"removed\",\"checked\":true}],\"next_cursor\":null}",
        "{\"type\":\"folder.trust.page\",\"adapter\":\"fake\",\"folder\":\"/src\",\"fingerprint\":\"9c1e\",\"unchanged\":0,\"items\":[{\"path\":\"../.env\",\"kind\":\"environment\",\"change\":\"changed\",\"checked\":false,\"name\":\"TOKEN\",\"link\":\"outside\"}],\"next_cursor\":null}"
    })
    @Tag("TRUST-6")
    @Tag("TRUST-7")
    @Tag("TRUST-8")
    void acceptsTheMessagesOfTrustOfTheContract(String message) {
        assertThat(validate(message)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // a path in place of the name of a file; no revision, no file, an empty cursor
        "{'type':'changes.file','revision':'r','path':'/etc/passwd'}",
        "{'type':'changes.file','revision':'r','file_id':'0','path':'a'}",
        "{'type':'changes.file','file_id':'0'}",
        "{'type':'changes.file','revision':'r'}",
        "{'type':'changes.file','revision':'r','file_id':'0','cursor':''}",
        "{'type':'changes.list'}",
        "{'type':'changes.list','revision':null}",
        "{'type':'changes.watch'}",
        "{'type':'changes.watch','open':'yes'}",
        // numbers with a path, without a number, with a negative one or with another state
        "{'type':'changes.changed','revision':null,'state':'ready','files':0,'untracked':0,'hidden_files':0,'hidden_folders':0,'closed_folders':0,'nested':0,'recent':0,'path':'a'}",
        "{'type':'changes.changed','revision':null,'state':'ready','files':0,'untracked':0,'hidden_files':0,'hidden_folders':0,'closed_folders':0,'nested':0}",
        "{'type':'changes.changed','revision':null,'state':'ready','files':-1,'untracked':0,'hidden_files':0,'hidden_folders':0,'closed_folders':0,'nested':0,'recent':0}",
        "{'type':'changes.changed','revision':null,'state':'busy','files':0,'untracked':0,'hidden_files':0,'hidden_folders':0,'closed_folders':0,'nested':0,'recent':0}",
        // an old path without a rename and the other way round, a flag that is not true, a kind nobody knows
        "{'type':'changes.page','revision':'r','entries':[{'kind':'file','path':'a','file_id':'0','change':'new','old_path':'b','content':'text'}],'next_cursor':null}",
        "{'type':'changes.page','revision':'r','entries':[{'kind':'file','path':'a','file_id':'0','change':'renamed','content':'text'}],'next_cursor':null}",
        "{'type':'changes.page','revision':'r','entries':[{'kind':'file','path':'a','file_id':'0','change':'new','untracked':false,'content':'text'}],'next_cursor':null}",
        "{'type':'changes.page','revision':'r','entries':[{'kind':'nested','path':null}],'next_cursor':null}",
        "{'type':'changes.page','revision':'r','entries':[{'kind':'recent','what':'global','changed_at':'2026-12-31T10:15:30Z'}],'next_cursor':null}",
        "{'type':'changes.page','revision':'r','entries':[{'kind':'folder','path':'a'}],'next_cursor':null}",
        "{'type':'changes.file.page','revision':'r','file_id':'0','lines':[{'change':'new','text':'a'}],'next_cursor':null}",
        "{'type':'changes.file.page','revision':'r','file_id':'0','lines':[{'change':'same','text':'a','more':false}],'next_cursor':null}",
        "{'type':'changes.file.page','revision':'r','file_id':'0','lines':[]}"
    })
    @Tag("MSG-7")
    @Tag("CHG-11")
    @Tag("CHG-12")
    void rejectsMessagesOfTheChangesOutsideTheContract(String message) {
        String json = message.replace('\'', '"');
        assertThat(validate(json)).isNotEmpty();
        assertThatThrownBy(() -> ProtocolCodec.read(json)).isInstanceOf(ProtocolException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // a request without its id, name, address, check value or time left; a user agent that is left out, not null
        "{\"type\":\"pairing.request\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"check\":\"KXRT\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRT\"}",
        // a check value that is not four capital letters; a time left below zero or not a whole number
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"kxrt\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRTA\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"1234\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":-1}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":2.5}",
        "{\"type\":\"pairing.request\",\"request_id\":\"\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":null,\"check\":\"KXRT\",\"expires_in\":281}",
        // an answer that is not true or false, or names no request
        "{\"type\":\"pairing.answer\",\"request_id\":\"p1\"}",
        "{\"type\":\"pairing.answer\",\"request_id\":\"p1\",\"confirm\":\"yes\"}",
        "{\"type\":\"pairing.answer\",\"confirm\":true}",
        // an outcome outside the list; a device for an outcome nobody answered, or none for one somebody did
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"cancelled\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"expired\",\"device\":\"laptop\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"confirmed\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"declined\",\"device\":\"\"}",
        // a notice without its name, address or time, or with a time in another form
        "{\"type\":\"pairing.notice\",\"address\":\"100.64.0.7\",\"at\":\"2026-12-22T10:15:30Z\"}",
        "{\"type\":\"pairing.notice\",\"name\":\"phone\",\"at\":\"2026-12-22T10:15:30Z\"}",
        "{\"type\":\"pairing.notice\",\"name\":\"phone\",\"address\":\"100.64.0.7\"}",
        "{\"type\":\"pairing.notice\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"at\":\"2026-12-22 10:15\"}"
    })
    @Tag("MSG-7")
    @Tag("MSG-22")
    @Tag("MSG-23")
    @Tag("MSG-24")
    @Tag("MSG-25")
    void rejectsMessagesOfPairingOutsideTheContract(String message) {
        assertThat(validate(message)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"user_agent\":\"Mozilla/5.0\",\"check\":\"KXRT\",\"expires_in\":281}",
        "{\"type\":\"pairing.request\",\"request_id\":\"p1\",\"name\":\"Browser\",\"address\":\"127.0.0.1\",\"user_agent\":null,\"check\":\"AAAA\",\"expires_in\":0}",
        "{\"type\":\"pairing.answer\",\"request_id\":\"p1\",\"confirm\":true}",
        "{\"type\":\"pairing.answer\",\"request_id\":\"p1\",\"confirm\":false}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"confirmed\",\"device\":\"laptop\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"declined\",\"device\":\"laptop\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"expired\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"left\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"no_confirmer\"}",
        "{\"type\":\"pairing.closed\",\"request_id\":\"p1\",\"outcome\":\"failed\"}",
        "{\"type\":\"pairing.notice\",\"name\":\"phone\",\"address\":\"100.64.0.7\",\"at\":\"2026-12-22T10:15:30Z\"}"
    })
    @Tag("MSG-22")
    @Tag("MSG-23")
    @Tag("MSG-24")
    @Tag("MSG-25")
    void acceptsTheMessagesOfPairingOfTheContract(String message) {
        assertThat(validate(message)).isEmpty();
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
