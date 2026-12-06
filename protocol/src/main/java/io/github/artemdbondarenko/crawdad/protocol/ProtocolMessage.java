package io.github.artemdbondarenko.crawdad.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A message between the service and a client, as described in {@code crawdad-protocol.schema.json}.
 * Each record is one message kind; the JSON {@code type} field selects it. Records check their own
 * fields, so a message that exists in code is always valid against the schema.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = ProtocolMessage.SessionStarted.class, name = "session.started"),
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

    /** The session the message belongs to; one WebSocket connection is one session. */
    String sessionId();

    /** Statuses of a tool call. */
    Set<String> TOOL_STATUSES = Set.of("running", "done", "failed", "declined");

    /** Kinds of an option of a request for approval. */
    Set<String> OPTION_KINDS = Set.of("allow_once", "allow_always", "reject_once", "reject_always");

    /** Service to client, right after the connection opens; {@code canStop} says whether turn.stop works. */
    record SessionStarted(String sessionId, Boolean canStop) implements ProtocolMessage {
        public SessionStarted {
            requireNotEmpty(sessionId, "session_id");
            if (canStop == null) {
                throw new IllegalArgumentException("Missing field: can_stop");
            }
        }
    }

    /** Client to service: text the user sends to the agent. */
    record UserMessage(String sessionId, String text) implements ProtocolMessage {
        public UserMessage {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(text, "text");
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

    /** Service to client: the last message from the client was rejected; the connection stays open. */
    record Error(String sessionId, String message) implements ProtocolMessage {
        public Error {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(message, "message");
        }
    }

    private static void requirePresent(String value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("Missing field: " + field);
        }
    }

    private static void requireOneOf(String value, String field, Set<String> allowed) {
        requireNotEmpty(value, field);
        if (!allowed.contains(value)) {
            throw new IllegalArgumentException("Unknown value of field: " + field);
        }
    }

    private static void requireNotEmpty(String value, String field) {
        requirePresent(value, field);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Empty field: " + field);
        }
    }
}
