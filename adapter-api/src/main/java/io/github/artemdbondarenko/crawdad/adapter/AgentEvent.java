package io.github.artemdbondarenko.crawdad.adapter;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * One event of an agent's answer. An answer is a {@link Start}, then any number of {@link Delta} parts,
 * {@link ToolCall}s, {@link PictureMade}s, {@link ApprovalRequest}s, {@link ApprovalClosed} and {@link ModeChanged},
 * and ends with an {@link End}, or with {@link Stopped} when the owner stopped it; all with the same message id.
 */
public sealed interface AgentEvent {

    String messageId();

    record Start(String messageId) implements AgentEvent {}

    /** The next part of the answer text; the parts joined in order give the whole answer. */
    record Delta(String messageId, String text) implements AgentEvent {}

    record End(String messageId) implements AgentEvent {}

    /** The answer ends because the owner stopped it ({@link AgentAdapter#stop}); it has not failed. */
    record Stopped(String messageId) implements AgentEvent {
        public Stopped {
            requireNotEmpty(messageId, "messageId");
        }
    }

    /**
     * A tool call of the agent starts or changes its status. Every event about one call carries its
     * {@code toolId}. A call declined with no request for it is one the agent declined by itself.
     */
    record ToolCall(String messageId, String toolId, ToolKind kind, String title, ToolStatus status)
            implements AgentEvent {
        public ToolCall {
            requireNotEmpty(messageId, "messageId");
            requireNotEmpty(toolId, "toolId");
            requirePresent(kind, "kind");
            requirePresent(title, "title");
            requirePresent(status, "status");
        }
    }

    /**
     * The agent has made a picture itself and reports it apart from its text ({@code ADAPTER-56}); optional.
     * {@code content} is null when the agent gave none, {@code path} is the absolute path of its file, null when it is
     * not known. Neither gets into a log, so {@link #toString()} leaves both out.
     */
    record PictureMade(String messageId, byte[] content, String path) implements AgentEvent {
        public PictureMade {
            requireNotEmpty(messageId, "messageId");
            content = content == null ? null : content.clone();
            if (path != null) {
                requireNotEmpty(path, "path");
            }
        }

        /** A copy: call it once and keep the result, since a picture may take megabytes. */
        @Override
        public byte[] content() {
            return content == null ? null : content.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PictureMade made && messageId.equals(made.messageId)
                    && Arrays.equals(content, made.content) && Objects.equals(path, made.path);
        }

        @Override
        public int hashCode() {
            return Objects.hash(messageId, Arrays.hashCode(content), path);
        }

        @Override
        public String toString() {
            return "PictureMade[messageId=" + messageId + ", "
                    + (content == null ? "no content" : content.length + " bytes") + "]";
        }
    }

    /**
     * The agent asks the owner to allow something. The owner's choice comes back through
     * {@link AgentAdapter#answer} with the id of one of the {@code options}. {@code toolId} is null
     * when the request belongs to no tool call.
     */
    record ApprovalRequest(
            String messageId,
            String requestId,
            String toolId,
            ToolKind kind,
            String title,
            String details,
            List<Option> options)
            implements AgentEvent {
        public ApprovalRequest {
            requireNotEmpty(messageId, "messageId");
            requireNotEmpty(requestId, "requestId");
            if (toolId != null) {
                requireNotEmpty(toolId, "toolId");
            }
            requirePresent(kind, "kind");
            requirePresent(title, "title");
            requirePresent(details, "details");
            if (options == null || options.stream().anyMatch(Objects::isNull)) {
                throw new IllegalArgumentException("Missing options");
            }
            if (options.isEmpty()) {
                throw new IllegalArgumentException("No options");
            }
            Set<String> ids = new HashSet<>();
            for (Option option : options) {
                if (!ids.add(option.id())) {
                    throw new IllegalArgumentException("Two options with the id " + option.id());
                }
            }
            options = List.copyOf(options);
        }
    }

    /** A request was closed without the owner's answer, for example after a limit of the agent's own. */
    record ApprovalClosed(String messageId, String requestId) implements AgentEvent {
        public ApprovalClosed {
            requireNotEmpty(messageId, "messageId");
            requireNotEmpty(requestId, "requestId");
        }
    }

    /**
     * The agent has changed its mode to {@code modeId}, because the owner chose the option of the request
     * {@code requestId} that carries it; never for another reason ({@code ADAPTER-37}).
     */
    record ModeChanged(String messageId, String requestId, String modeId) implements AgentEvent {
        public ModeChanged {
            requireNotEmpty(messageId, "messageId");
            requireNotEmpty(requestId, "requestId");
            requireNotEmpty(modeId, "modeId");
        }
    }

    /**
     * One answer the owner can give to a request; the adapter turns its id into the agent's own answer.
     * {@code modeId} is the mode the option moves the agent to ({@code ADAPTER-37}), null when it moves to none.
     */
    record Option(String id, String label, OptionKind kind, String modeId) {
        public Option {
            requireNotEmpty(id, "id");
            requireNotEmpty(label, "label");
            requirePresent(kind, "kind");
            if (modeId != null) {
                requireNotEmpty(modeId, "modeId");
            }
        }

        /** An option that leaves the agent in its mode. */
        public Option(String id, String label, OptionKind kind) {
            this(id, label, kind, null);
        }
    }

    /** What a tool call does, as the Agent Client Protocol names it. */
    enum ToolKind {
        READ, EDIT, DELETE, MOVE, SEARCH, EXECUTE, THINK, FETCH, OTHER;

        /** The name in the client protocol, such as {@code execute}. */
        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    enum ToolStatus {
        RUNNING, DONE, FAILED, DECLINED;

        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Whether an option allows or declines, once or for what the agent remembers within the session. */
    enum OptionKind {
        ALLOW_ONCE, ALLOW_ALWAYS, REJECT_ONCE, REJECT_ALWAYS;

        public String wireName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static void requirePresent(Object value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("Missing " + field);
        }
    }

    private static void requireNotEmpty(String value, String field) {
        requirePresent(value, field);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Empty " + field);
        }
    }
}
