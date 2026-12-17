package io.github.artemdbondarenko.crawdad.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A message between the service and a client, as described in {@code crawdad-protocol.schema.json}.
 * Each record is one message kind; the JSON {@code type} field selects it. Records check their own
 * fields, so a message that exists in code is always valid against the schema.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = ProtocolMessage.SessionStarted.class, name = "session.started"),
    @JsonSubTypes.Type(value = ProtocolMessage.ServiceReady.class, name = "service.ready"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionList.class, name = "session.list"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionListPage.class, name = "session.list.page"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionOpen.class, name = "session.open"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionOpened.class, name = "session.opened"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionClose.class, name = "session.close"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionHistory.class, name = "session.history"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionHistoryPage.class, name = "session.history.page"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionChanged.class, name = "session.changed"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionBusy.class, name = "session.busy"),
    @JsonSubTypes.Type(value = ProtocolMessage.UserMessage.class, name = "user.message"),
    @JsonSubTypes.Type(value = ProtocolMessage.ApprovalAnswer.class, name = "approval.answer"),
    @JsonSubTypes.Type(value = ProtocolMessage.TurnStop.class, name = "turn.stop"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageStart.class, name = "agent.message.start"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageDelta.class, name = "agent.message.delta"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageEnd.class, name = "agent.message.end"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageStopped.class, name = "agent.message.stopped"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentTool.class, name = "agent.tool"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentApprovalRequest.class, name = "agent.approval.request"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentApprovalClosed.class, name = "agent.approval.closed"),
    @JsonSubTypes.Type(value = ProtocolMessage.Error.class, name = "error")
})
public sealed interface ProtocolMessage {

    /** The chat the message is about; null when it is about none, or names a new chat by its {@code draft_id}. */
    default String sessionId() {
        return null;
    }

    /** Statuses of a tool call. */
    Set<String> TOOL_STATUSES = Set.of("running", "done", "failed", "declined");

    /** Kinds of an option of a request for approval. */
    Set<String> OPTION_KINDS = Set.of("allow_once", "allow_always", "reject_once", "reject_always");

    /** States of a chat in its summary. */
    Set<String> SESSION_STATES = Set.of("idle", "answering", "waiting", "interrupted");

    /** How an answer in a timeline ended; null while it is under way. */
    Set<String> ANSWER_ENDS = Set.of("end", "stopped", "failed", "interrupted");

    /** The notes of the service in a timeline. */
    Set<String> NOTES = Set.of("context_lost", "interrupted", "no_client", "device_revoked");

    /** Service to client, right after the connection opens; {@code canStop} says whether turn.stop works. */
    record SessionStarted(String sessionId, Boolean canStop) implements ProtocolMessage {
        public SessionStarted {
            requireNotEmpty(sessionId, "session_id");
            if (canStop == null) {
                throw new IllegalArgumentException("Missing field: can_stop");
            }
        }
    }

    /** Service to client, first after the connection opens; {@code markdownVersion} is {@code MAJOR.MINOR}. */
    record ServiceReady(Boolean canStop, String markdownVersion) implements ProtocolMessage {
        public ServiceReady {
            if (canStop == null) {
                throw new IllegalArgumentException("Missing field: can_stop");
            }
            requireMatching(markdownVersion, "markdown_version", MAJOR_MINOR);
        }
    }

    /** Client to service: ask for a page of the list of chats; {@code cursor} is null for the first one. */
    record SessionList(@JsonInclude(JsonInclude.Include.NON_NULL) String cursor) implements ProtocolMessage {
        public SessionList {
            requireNotEmptyIfPresent(cursor, "cursor");
        }
    }

    /** Service to client: a page of the list of chats; {@code nextCursor} is null on the last page. */
    record SessionListPage(List<SessionSummary> sessions, @JsonProperty(required = true) String nextCursor)
            implements ProtocolMessage {
        public SessionListPage {
            sessions = requireList(sessions, "sessions");
            requireNotEmptyIfPresent(nextCursor, "next_cursor");
        }
    }

    /** Client to service: open a chat for this connection. */
    record SessionOpen(String sessionId) implements ProtocolMessage {
        public SessionOpen {
            requireNotEmpty(sessionId, "session_id");
        }
    }

    /** Service to client: the chat is open; {@code draftId} only for a chat its first message created. */
    record SessionOpened(
            String sessionId, @JsonInclude(JsonInclude.Include.NON_NULL) String draftId, SessionSummary summary)
            implements ProtocolMessage {
        public SessionOpened {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmptyIfPresent(draftId, "draft_id");
            if (summary == null) {
                throw new IllegalArgumentException("Missing field: summary");
            }
            if (!summary.sessionId().equals(sessionId)) {
                throw new IllegalArgumentException("The summary is of another chat");
            }
        }
    }

    /** Client to service: close a chat for this connection. */
    record SessionClose(String sessionId) implements ProtocolMessage {
        public SessionClose {
            requireNotEmpty(sessionId, "session_id");
        }
    }

    /** Client to service: ask for a page of the timeline; {@code before} is null for the last one. */
    record SessionHistory(String sessionId, @JsonInclude(JsonInclude.Include.NON_NULL) String before)
            implements ProtocolMessage {
        public SessionHistory {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmptyIfPresent(before, "before");
        }
    }

    /** Service to client: a page of the timeline; {@code before} is null on the first page of the chat. */
    record SessionHistoryPage(
            String sessionId, List<TimelineEntry> entries, @JsonProperty(required = true) String before)
            implements ProtocolMessage {
        public SessionHistoryPage {
            requireNotEmpty(sessionId, "session_id");
            entries = requireList(entries, "entries");
            requireNotEmptyIfPresent(before, "before");
        }
    }

    /** Service to client, on every open connection: a chat was created or its summary changed. */
    record SessionChanged(SessionSummary summary) implements ProtocolMessage {
        public SessionChanged {
            if (summary == null) {
                throw new IllegalArgumentException("Missing field: summary");
            }
        }
    }

    /** Service to client: the session of the chat is held elsewhere; the text was not accepted. */
    record SessionBusy(String sessionId) implements ProtocolMessage {
        public SessionBusy {
            requireNotEmpty(sessionId, "session_id");
        }
    }

    /** What the list shows of a chat; times are UTC in RFC 3339 with {@code Z}. */
    record SessionSummary(String sessionId, String title, String createdAt, String lastTurnAt, String state) {
        public SessionSummary {
            requireNotEmpty(sessionId, "session_id");
            requirePresent(title, "title");
            requireMatching(createdAt, "created_at", TIME);
            requireMatching(lastTurnAt, "last_turn_at", TIME);
            requireOneOf(state, "state", SESSION_STATES);
        }
    }

    /** One entry of the timeline of a chat; the JSON {@code entry} field selects it. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "entry")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = TimelineEntry.User.class, name = "user"),
        @JsonSubTypes.Type(value = TimelineEntry.Agent.class, name = "agent"),
        @JsonSubTypes.Type(value = TimelineEntry.Tool.class, name = "tool"),
        @JsonSubTypes.Type(value = TimelineEntry.Approval.class, name = "approval"),
        @JsonSubTypes.Type(value = TimelineEntry.Note.class, name = "note")
    })
    sealed interface TimelineEntry {

        /** A text of the owner. */
        record User(String text, String at) implements TimelineEntry {
            public User {
                requireNotEmpty(text, "text");
                requireMatching(at, "at", TIME);
            }
        }

        /** An answer, or the next part of one; {@code end} is null while it is under way. */
        record Agent(String messageId, String text, @JsonProperty(required = true) String end, String at)
                implements TimelineEntry {
            public Agent {
                requireNotEmpty(messageId, "message_id");
                requirePresent(text, "text");
                if (end != null) {
                    requireOneOf(end, "end", ANSWER_ENDS);
                }
                requireMatching(at, "at", TIME);
            }
        }

        /** A tool call with its last status. */
        record Tool(String messageId, String toolId, String kind, String title, String status) implements TimelineEntry {
            public Tool {
                requireNotEmpty(messageId, "message_id");
                requireNotEmpty(toolId, "tool_id");
                requireNotEmpty(kind, "kind");
                requirePresent(title, "title");
                requireOneOf(status, "status", TOOL_STATUSES);
            }
        }

        /** A request for approval with its outcome, null while it is open; {@code toolId} may be absent. */
        record Approval(
                String messageId,
                String requestId,
                @JsonInclude(JsonInclude.Include.NON_NULL) String toolId,
                String kind,
                String title,
                String details,
                List<ApprovalOption> options,
                @JsonProperty(required = true) String outcome)
                implements TimelineEntry {
            public Approval {
                requireNotEmpty(messageId, "message_id");
                requireNotEmpty(requestId, "request_id");
                requireNotEmptyIfPresent(toolId, "tool_id");
                requireNotEmpty(kind, "kind");
                requirePresent(title, "title");
                requirePresent(details, "details");
                options = requireList(options, "options");
                if (options.isEmpty()) {
                    throw new IllegalArgumentException("Empty field: options");
                }
                requireNotEmptyIfPresent(outcome, "outcome");
            }
        }

        /** A note of the service. */
        record Note(String note, String at) implements TimelineEntry {
            public Note {
                requireOneOf(note, "note", NOTES);
                requireMatching(at, "at", TIME);
            }
        }
    }

    /** Client to service: a text for the agent, in the chat of {@code sessionId} or a new chat named by {@code draftId}. */
    record UserMessage(
            @JsonInclude(JsonInclude.Include.NON_NULL) String sessionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String draftId,
            String text)
            implements ProtocolMessage {
        public UserMessage {
            requireExactlyOne(sessionId, draftId);
            requireNotEmptyIfPresent(sessionId, "session_id");
            requireNotEmptyIfPresent(draftId, "draft_id");
            requireNotEmpty(text, "text");
        }

        /** A text in the chat {@code sessionId}. */
        public UserMessage(String sessionId, String text) {
            requireNotEmpty(sessionId, "session_id");
            this(sessionId, null, text);
        }

        /** The first text of a new chat. */
        public static UserMessage ofDraft(String draftId, String text) {
            return new UserMessage(null, requireNotEmpty(draftId, "draft_id"), text);
        }
    }

    /** Client to service: the owner's choice for an open request for approval. */
    record ApprovalAnswer(String sessionId, String requestId, String optionId) implements ProtocolMessage {
        public ApprovalAnswer {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(requestId, "request_id");
            requireNotEmpty(optionId, "option_id");
        }
    }

    /** Client to service: stop the answer under way. */
    record TurnStop(String sessionId) implements ProtocolMessage {
        public TurnStop {
            requireNotEmpty(sessionId, "session_id");
        }
    }

    /** Service to client: the agent starts an answer. */
    record AgentMessageStart(String sessionId, String messageId) implements ProtocolMessage {
        public AgentMessageStart {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
        }
    }

    /** Service to client: the next part of the answer; a part may be empty. */
    record AgentMessageDelta(String sessionId, String messageId, String text) implements ProtocolMessage {
        public AgentMessageDelta {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
            requirePresent(text, "text");
        }
    }

    /** Service to client: the answer is complete. */
    record AgentMessageEnd(String sessionId, String messageId) implements ProtocolMessage {
        public AgentMessageEnd {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
        }
    }

    /** Service to client: the answer was stopped by the owner; it ends here instead of with agent.message.end. */
    record AgentMessageStopped(String sessionId, String messageId) implements ProtocolMessage {
        public AgentMessageStopped {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
        }
    }

    /**
     * Service to client: a tool call of the agent starts or changes its status. {@code kind} is not
     * checked against the list: a client shows a kind it does not know as other.
     */
    record AgentTool(String sessionId, String messageId, String toolId, String kind, String title, String status)
            implements ProtocolMessage {
        public AgentTool {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
            requireNotEmpty(toolId, "tool_id");
            requireNotEmpty(kind, "kind");
            requirePresent(title, "title");
            requireOneOf(status, "status", TOOL_STATUSES);
        }
    }

    /** One answer the owner can give to a request for approval. */
    record ApprovalOption(String id, String label, String kind) {
        public ApprovalOption {
            requireNotEmpty(id, "id");
            requireNotEmpty(label, "label");
            requireOneOf(kind, "kind", OPTION_KINDS);
        }
    }

    /** Service to client: the agent asks the owner; {@code toolId} is absent when the request has no tool call. */
    record AgentApprovalRequest(
            String sessionId,
            String messageId,
            String requestId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String toolId,
            String kind,
            String title,
            String details,
            List<ApprovalOption> options)
            implements ProtocolMessage {
        public AgentApprovalRequest {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
            requireNotEmpty(requestId, "request_id");
            if (toolId != null) {
                requireNotEmpty(toolId, "tool_id");
            }
            requireNotEmpty(kind, "kind");
            requirePresent(title, "title");
            requirePresent(details, "details");
            // List.copyOf would throw NullPointerException for a missing option; name the field instead.
            if (options == null || options.stream().anyMatch(Objects::isNull)) {
                throw new IllegalArgumentException("Missing field: options");
            }
            if (options.isEmpty()) {
                throw new IllegalArgumentException("Empty field: options");
            }
            options = List.copyOf(options);
        }
    }

    /** Service to client: a request was closed without the owner's answer. */
    record AgentApprovalClosed(String sessionId, String messageId, String requestId) implements ProtocolMessage {
        public AgentApprovalClosed {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
            requireNotEmpty(requestId, "request_id");
        }
    }

    /**
     * Service to client: the last message from the client was rejected; the connection stays open. It names the chat
     * or the new chat of that message, when it named one: at most one of {@code sessionId} and {@code draftId}.
     */
    record Error(
            @JsonInclude(JsonInclude.Include.NON_NULL) String sessionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String draftId,
            String message)
            implements ProtocolMessage {
        public Error {
            if (sessionId != null && draftId != null) {
                throw new IllegalArgumentException("Both fields: session_id and draft_id");
            }
            requireNotEmptyIfPresent(sessionId, "session_id");
            requireNotEmptyIfPresent(draftId, "draft_id");
            requireNotEmpty(message, "message");
        }

        /** An error about the chat {@code sessionId}, or about no chat when it is null. */
        public Error(String sessionId, String message) {
            this(sessionId, null, message);
        }
    }

    /** {@code MAJOR.MINOR}, as the schema has it. */
    Pattern MAJOR_MINOR = Pattern.compile("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");

    /** A time in UTC as RFC 3339 with {@code Z}, as the schema has it. */
    Pattern TIME = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?Z");

    private static void requirePresent(String value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("Missing field: " + field);
        }
    }

    private static void requireNotEmptyIfPresent(String value, String field) {
        if (value != null && value.isEmpty()) {
            throw new IllegalArgumentException("Empty field: " + field);
        }
    }

    private static void requireExactlyOne(String sessionId, String draftId) {
        if (sessionId == null && draftId == null) {
            throw new IllegalArgumentException("Missing field: session_id or draft_id");
        }
        if (sessionId != null && draftId != null) {
            throw new IllegalArgumentException("Both fields: session_id and draft_id");
        }
    }

    private static void requireMatching(String value, String field, Pattern pattern) {
        requireNotEmpty(value, field);
        if (!pattern.matcher(value).matches()) {
            throw new IllegalArgumentException("Wrong format of field: " + field);
        }
    }

    /** List.copyOf would throw NullPointerException for a missing element; name the field instead. */
    private static <T> List<T> requireList(List<T> values, String field) {
        if (values == null || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Missing field: " + field);
        }
        return List.copyOf(values);
    }

    private static void requireOneOf(String value, String field, Set<String> allowed) {
        requireNotEmpty(value, field);
        if (!allowed.contains(value)) {
            throw new IllegalArgumentException("Unknown value of field: " + field);
        }
    }

    private static String requireNotEmpty(String value, String field) {
        requirePresent(value, field);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Empty field: " + field);
        }
        return value;
    }
}
