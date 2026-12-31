package io.github.artemdbondarenko.crawdad.protocol;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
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
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangedLine;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesChanged;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesEntry;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFile;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesFilePage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesList;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ChangesWatch;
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
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserPicturesUnseen;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.Picture;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Checks that the hand-written Java messages and the protocol schema describe the same messages. */
class ProtocolConformanceTest {

    private static final String AT = "2026-12-12T10:00:00Z";

    private static final Picture PICTURE = new Picture("8f1c0a7be2d94c35a6107f3e5b2c9de2", "image/png", 1280, 800);

    /** One instance of every message record. */
    private static final List<ProtocolMessage> SAMPLES = List.of(
            new UserMessage("s1", "hello", "ask"),
            new UserMessage("s1", null, "look", "ask", List.of("8f1c0a7be2d94c35a6107f3e5b2c9de2")),
            new UserMessage(null, "d1", "", "ask", Collections.nCopies(10, "8f1c0a7be2d94c35a6107f3e5b2c9de2")),
            new UserPicturesUnseen("s1"),
            new SessionHistoryPage("s1", List.of(
                    new TimelineEntry.User("look", AT, List.of(new Picture("8f1c0a7be2d94c35a6107f3e5b2c9de2", "image/png", 1, 1)), null),
                    new TimelineEntry.User("", AT, List.of(new Picture("8f1c0a7be2d94c35a6107f3e5b2c9de2", "image/jpeg", 3840, 2160),
                            new Picture("8f1c0a7be2d94c35a6107f3e5b2c9de2", "image/webp", 1, 3840)), true)), null),
            new ApprovalAnswer("s1", "r1", "allow"),
            new TurnStop("s1"),
            new AgentMessageStart("s1", "m1"),
            new AgentMessageDelta("s1", "m1", "You said:"),
            new AgentMessageDelta("s1", "m1", ""),
            new AgentMessageEnd("s1", "m1"),
            new AgentMessageStopped("s1", "m1"),
            new AgentTool("s1", "m1", "t1", "execute", "echo hello", "running"),
            new AgentTool("s1", "m1", "t1", "switch_mode", "", "declined"),
            new ProtocolMessage.AgentPicture("s1", "m1", 1, "/tmp/a.png", PICTURE, null, null),
            new ProtocolMessage.AgentPicture("s1", "m1", 2, "b.png", null, "too_large", null),
            new ProtocolMessage.AgentPicture("s1", "m1", 3, "c.png", null, null, true),
            new ProtocolMessage.AgentPicture("s1", "m1", null, null, PICTURE, null, null),
            new SessionHistoryPage("s1", List.of(
                    new TimelineEntry.Agent("m1", "![a](a.png)", "end", AT, List.of(
                            new ProtocolMessage.AnswerPicture(1, "a.png", PICTURE, null, null),
                            new ProtocolMessage.AnswerPicture(2, "b.png", null, "missing", null),
                            new ProtocolMessage.AnswerPicture(3, "c.png", null, null, true))),
                    new TimelineEntry.AgentPicture("m1", PICTURE, null),
                    new TimelineEntry.AgentPicture("m1", null, "no_space")), null),
            new AgentApprovalRequest("s1", "m1", "r1", "t1", "execute", "Run echo hello", "echo hello",
                    List.of(new ApprovalOption("allow", "Allow", "allow_once"),
                            new ApprovalOption("always", "Allow for this session", "allow_always"),
                            new ApprovalOption("decline", "Decline", "reject_once"),
                            new ApprovalOption("never", "Never", "reject_always"))),
            new AgentApprovalRequest("s1", "m1", "r2", null, "other", "More permissions", "",
                    List.of(new ApprovalOption("decline", "Decline", "reject_once"))),
            new AgentApprovalClosed("s1", "m1", "r1"),
            new Error("s1", ErrorCode.INVALID_MESSAGE, "Unknown message type: user.typing"),
            new Error(null, ErrorCode.INVALID_MESSAGE, "Not a protocol message"),
            new Error(null, null, ErrorCode.CONFIGURATION_ITEM_TOO_LONG, "hook", "Too long to show"),
            new Error(null, "d1", ErrorCode.TOO_MANY_NEW_CHATS, "Too many new chats"),
            UserMessage.ofDraft("d1", "hello world", "ask"),
            new UserMessage(null, "d1", "export", "ask", null, "s1", "r1", null),
            new UserMessage(null, "d1", "export", "ask", null, "s1", "r1", true),
            new SessionList(null),
            new SessionList("c2"),
            new SessionListPage(List.of(), null),
            new SessionListPage(List.of(summary("s1", "idle"), summary("s2", "waiting")), "c2"),
            new SessionOpen("s1"),
            new SessionOpened("s1", "d1", summary("s1", "answering")),
            new SessionOpened("s1", null, summary("s1", "interrupted")),
            new SessionClose("s1"),
            new SessionHistory("s1", null),
            new SessionHistory("s1", "12:0"),
            new SessionHistoryPage("s1", List.of(
                    new TimelineEntry.Note("context_lost", AT),
                    new TimelineEntry.User("approve: hello", AT),
                    new TimelineEntry.Tool("m1", "t1", "execute", "echo hello", "done"),
                    new TimelineEntry.Approval("m1", "r1", "t1", "execute", "Run echo hello", "echo hello",
                            List.of(new ApprovalOption("allow", "Allow", "allow_once")), "allow"),
                    new TimelineEntry.Approval("m2", "r2", null, "other", "More", "",
                            List.of(new ApprovalOption("decline", "Decline", "reject_once")), null),
                    new TimelineEntry.Agent("m1", "You said: hello", "end", AT),
                    new TimelineEntry.Agent("m2", "", null, "2026-12-12T10:00:01.5Z"),
                    new TimelineEntry.Note("no_client", AT)), null),
            new SessionHistoryPage("s1", List.of(), "12:0"),
            new SessionChanged(summary("s1", "waiting")),
            new SessionBusy("s1"),
            new SessionModeSet("s1", "sandbox"),
            new ProtocolMessage.SessionRename("s1", "Release notes"),
            new ProtocolMessage.SessionPinSet("s1", true),
            new ProtocolMessage.SessionArchiveSet("s1", true),
            new ProtocolMessage.SessionDelete("s1", "waiting", AT, null),
            new ProtocolMessage.SessionDelete("s1", "idle", AT,
                    List.of(new ProtocolMessage.ShownChat("s2", "waiting", AT))),
            new ProtocolMessage.SessionDeleted("s1", true),
            new SettingsNewChatModeSet("sandbox"),
            new SettingsChanged("sandbox", "r1"),
            new ServiceReady(true, "1.0", List.of(
                    new Mode("ask", "Ask", "Asks first.", List.of("read_command"), "owner", "os_sandbox", true, false, true, null),
                    new Mode("all", "All", "Asks nothing.", List.of("edit", "read_command", "change_command", "outside"),
                            "nobody", "none", false, false, false, "data_directory"),
                    new Mode("auto-2", "Auto", "A model decides.", List.of(), "model", "agent_rules", false, false, true, null),
                    new Mode("default", "Default", "Not known.", null, null, null, false, false, true, null)), "ask", "r1", false),
            new SessionChanged(new SessionSummary("s2", "export", AT, AT, "idle", "ask", false, false, false, "s1", true)),
            new SessionChanged(new SessionSummary("s1", "hello world", AT, AT, "idle", "ask", false, false, false)),
            new AgentApprovalRequest("s1", "m1", "r3", null, "edit", "Edit", "",
                    List.of(new ApprovalOption("mode", "Allow all edits", "allow_always", "edit"))),
            new SessionHistoryPage("s1", List.of(
                    new TimelineEntry.Mode("sandbox", "owner", "Phone", AT),
                    new TimelineEntry.Mode("edit", "agent", "Laptop", AT),
                    new TimelineEntry.Mode("ask", "reset", null, AT)), null),
            new FolderTrustGet(null),
            new FolderTrustGet("c2"),
            new FolderTrustPage("fake", "/src", "9c1e", 3, List.of(
                    new TrustItem("fake-hooks.txt", "hook", "lint", "new", null, true, null),
                    new TrustItem("../.env", "environment", "TOKEN", "changed", "outside", false, null),
                    new TrustItem("FAKE.md", "instructions", null, "changed", "inside", true, "-a\n+b"),
                    new TrustItem("OLD.md", "instructions", null, "removed", null, true, null)), "c2"),
            new FolderTrustPage("fake", "/src", "9c1e", 0, List.of(), null),
            new FolderTrustGive("fake", "/src", "9c1e"),
            new FolderTrustChanged(true),
            new FolderTrustChanged(false),
            new ChangesChanged("5f0c-7", "ready", 3, 1, 2, 1, 4, 5, 6),
            new ChangesChanged(null, "untrusted", 0, 0, 0, 0, 0, 0, 0),
            new ChangesWatch(true),
            new ChangesWatch(false),
            new ChangesList("5f0c-7", null),
            new ChangesList("5f0c-7", "400"),
            new ChangesPage("5f0c-7", List.of(
                    new ChangesEntry.File("a", null, "0", "new", true, null, "text", 5L, "added", true),
                    new ChangesEntry.File("b", null, "1", "changed", null, null, "line_ends", 5_000_000_000L, null,
                            null),
                    new ChangesEntry.File("c", null, "2", "deleted", null, null, "binary", null, "removed", null),
                    new ChangesEntry.File("\\xff", true, "3", "renamed", null, "d", "link", 0L, null, null),
                    new ChangesEntry.File("e", null, "4", "new", null, null, "too_large", 0L, null, null),
                    new ChangesEntry.File("f", null, "5", "new", null, null, "not_read", 0L, null, null),
                    new ChangesEntry.Nested("vendor", null),
                    new ChangesEntry.Nested("\\xfe", true),
                    new ChangesEntry.Recent("../.gitignore", null, "gitignore", AT),
                    new ChangesEntry.Recent(".git/info/exclude", null, "exclude", AT),
                    new ChangesEntry.Recent(null, null, "global", AT),
                    new ChangesEntry.Recent(null, null, "repository", AT)), "12"),
            new ChangesPage("5f0c-7", List.of(), null),
            new ChangesFile("5f0c-7", "0", null),
            new ChangesFile("5f0c-7", "0", "1"),
            new ChangesFilePage("5f0c-7", "0", List.of(new ChangedLine("same", "", null),
                    new ChangedLine("added", "a", true), new ChangedLine("removed", "b", null)), "1"),
            new ChangesFilePage("5f0c-7", "0", List.of(), null),
            new PairingRequest("p1", "phone", "100.64.0.7", "Mozilla/5.0", "KXRT", 281),
            new PairingRequest("p2", "Browser", "127.0.0.1", null, "AAAA", 0),
            new PairingAnswer("p1", true),
            new PairingAnswer("p1", false),
            new PairingClosed("p1", "confirmed", "laptop"),
            new PairingClosed("p1", "declined", "laptop"),
            new PairingClosed("p1", "expired", null),
            new PairingClosed("p1", "left", null),
            new PairingClosed("p1", "no_confirmer", null),
            new PairingClosed("p1", "failed", null),
            new PairingNotice("phone", "100.64.0.7", AT));

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static SessionSummary summary(String session, String state) {
        return new SessionSummary(session, "hello world", AT, AT, state, "ask", false, false, false);
    }

    private static JsonNode schemaJson;
    private static Schema schema;

    @BeforeAll
    static void loadSchemaFromClasspath() throws IOException {
        // Read the same way the service will: as a resource of this module.
        try (InputStream in = ProtocolMessage.class.getResourceAsStream(ProtocolCodec.SCHEMA_RESOURCE)) {
            assertThat(in).as("schema on the classpath").isNotNull();
            schemaJson = JSON.readTree(in);
        }
        schema = SchemaRegistry.withDialect(Dialects.getDraft202012()).getSchema(schemaJson);
    }

    @Test
    void samplesCoverEveryMessageRecord() {
        Set<Class<?>> sampled = new HashSet<>();
        SAMPLES.forEach(sample -> sampled.add(sample.getClass()));

        assertThat(sampled).containsExactlyInAnyOrder(ProtocolMessage.class.getPermittedSubclasses());
    }

    @Test
    void everyRecordIsReadBackFromWhatItWrites() {
        for (ProtocolMessage sample : SAMPLES) {
            assertThat(ProtocolCodec.read(ProtocolCodec.write(sample))).as("%s", sample).isEqualTo(sample);
        }
    }

    @Test
    void everyRecordIsWrittenAsAValidSchemaMessage() {
        for (ProtocolMessage sample : SAMPLES) {
            String json = ProtocolCodec.write(sample);

            assertThat(schema.validate(json, InputFormat.JSON)).as("%s as %s", sample, json).isEmpty();
        }
    }

    @Test
    void recordsAndSchemaNameTheSameMessageKinds() {
        Set<String> written = new HashSet<>();
        SAMPLES.forEach(sample -> written.add(JSON.readTree(ProtocolCodec.write(sample)).get("type").asString()));

        Set<String> inSchema = new HashSet<>();
        for (JsonNode ref : schemaJson.get("oneOf")) {
            String name = ref.get("$ref").asString().replace("#/$defs/", "");
            inSchema.add(ProtocolSchemaTest.typeOf(schemaJson, schemaJson.get("$defs").get(name)));
        }

        assertThat(written).isEqualTo(inSchema);
    }

    @Test
    void everySchemaExampleIsReadAndWrittenBackUnchanged() {
        List<JsonNode> examples = new ArrayList<>();
        schemaJson.get("$defs").properties().forEach(def -> {
            JsonNode defExamples = def.getValue().get("examples");
            if (defExamples != null) {
                defExamples.forEach(examples::add);
            }
        });
        assertThat(examples).isNotEmpty();

        for (JsonNode example : examples) {
            ProtocolMessage message = ProtocolCodec.read(example.toString());

            assertThat(JSON.readTree(ProtocolCodec.write(message))).as("round trip of %s", example).isEqualTo(example);
        }
    }
}
