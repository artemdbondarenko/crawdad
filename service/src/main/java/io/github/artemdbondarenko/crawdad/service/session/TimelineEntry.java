package io.github.artemdbondarenko.crawdad.service.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * One entry of the timeline of a chat: what the clients were shown ({@code SES-16}, Timeline entries). Entries are
 * written once they are final; an answer under way is not an entry of the store.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "entry")
@JsonSubTypes({
    @JsonSubTypes.Type(value = TimelineEntry.User.class, name = "user"),
    @JsonSubTypes.Type(value = TimelineEntry.Agent.class, name = "agent"),
    @JsonSubTypes.Type(value = TimelineEntry.AgentPicture.class, name = "picture"),
    @JsonSubTypes.Type(value = TimelineEntry.Tool.class, name = "tool"),
    @JsonSubTypes.Type(value = TimelineEntry.Approval.class, name = "approval"),
    @JsonSubTypes.Type(value = TimelineEntry.Note.class, name = "note"),
    @JsonSubTypes.Type(value = TimelineEntry.Mode.class, name = "mode")
})
public sealed interface TimelineEntry {

    /** A message of the owner; {@code unseen} says that the agent did not get its pictures ({@code PIC-20}). */
    record User(
            String text,
            Instant at,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Picture> pictures,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean unseen)
            implements TimelineEntry {
        public User {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(at, "at");
            // An entry without pictures does not name them.
            pictures = pictures == null ? List.of() : List.copyOf(pictures);
        }

        /** A message without pictures. */
        public User(String text, Instant at) {
            this(text, at, List.of(), false);
        }
    }

    /** A picture of a message of the owner or of an answer; its size is in pixels, as it is shown. */
    record Picture(String id, String type, int width, int height) {
        public Picture {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
        }
    }

    /** A text segment of an answer, or the part of it that fits a page ({@code SES-17}); {@code end} is null while under way. */
    record Agent(
            String messageId,
            String text,
            End end,
            Instant at,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AnswerPicture> pictures)
            implements TimelineEntry {
        public Agent {
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(at, "at");
            // Neither a segment without pictures names them, nor a line written before there were any.
            pictures = pictures == null ? List.of() : List.copyOf(pictures);
        }

        /** A segment without pictures. */
        public Agent(String messageId, String text, End end, Instant at) {
            this(messageId, text, end, at, List.of());
        }

        /** A part of the segment with this text and no pictures. */
        Agent withText(String part) {
            return new Agent(messageId, part, end, at);
        }

        /** A part of the segment with these pictures and no text. */
        Agent withPictures(List<AnswerPicture> part) {
            return new Agent(messageId, "", end, at, part);
        }

        /** The longest the entry gets, whenever and however it ends, apart from its text and pictures. */
        Agent withoutContent() {
            return new Agent(messageId, "", End.INTERRUPTED, Instant.ofEpochSecond(0, 1));
        }
    }

    /**
     * What became of the image {@code place}, from 1, of a text segment ({@code PIC-27}); {@code source} is its
     * destination as it is written. Exactly one of the others is not null: {@code shown} is true when the image names a
     * picture the adapter has reported.
     */
    record AnswerPicture(
            int place,
            String source,
            @JsonInclude(JsonInclude.Include.NON_NULL) Picture picture,
            @JsonInclude(JsonInclude.Include.NON_NULL) PictureProblem problem,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean shown) {
        public AnswerPicture {
            Objects.requireNonNull(source, "source");
            if (Stream.of(picture, problem, shown).filter(Objects::nonNull).count() != 1) {
                throw new IllegalArgumentException("An image has a picture, a problem or is shown already");
            }
        }
    }

    /** A picture the adapter reported ({@code PIC-26}), or the problem it is not shown for; the other one is null. */
    record AgentPicture(
            String messageId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Picture picture,
            @JsonInclude(JsonInclude.Include.NON_NULL) PictureProblem problem)
            implements TimelineEntry {
        public AgentPicture {
            Objects.requireNonNull(messageId, "messageId");
            if ((picture == null) == (problem == null)) {
                throw new IllegalArgumentException("A picture is there or has a problem");
            }
        }
    }

    /** Why a picture of an answer is not shown ({@code PIC-24}). */
    enum PictureProblem {
        @JsonProperty("too_many")
        TOO_MANY,
        @JsonProperty("missing")
        MISSING,
        @JsonProperty("unsupported")
        UNSUPPORTED,
        @JsonProperty("too_large")
        TOO_LARGE,
        @JsonProperty("no_space")
        NO_SPACE
    }

    /** A tool call with its last status ({@code MSG-15}). */
    record Tool(String messageId, String toolId, String kind, String title, String status) implements TimelineEntry {
        public Tool {
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(toolId, "toolId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(status, "status");
        }
    }

    /**
     * A request for approval; {@code outcome} is the id of the option chosen, {@code closed}, {@code declined}, or
     * null while it is open. {@code toolId} is null for a request without a tool call.
     */
    record Approval(
            String messageId,
            String requestId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String toolId,
            String kind,
            String title,
            String details,
            List<Option> options,
            String outcome)
            implements TimelineEntry {
        public Approval {
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(details, "details");
            options = List.copyOf(Objects.requireNonNull(options, "options"));
        }

        Approval withDetails(String changed) {
            return new Approval(messageId, requestId, toolId, kind, title, changed, options, outcome);
        }

        Approval withOutcome(String changed) {
            return new Approval(messageId, requestId, toolId, kind, title, details, options, changed);
        }
    }

    /** One answer the owner could give to a request; {@code modeId} when it also changed the mode, or null. */
    record Option(String id, String label, String kind,
            @JsonInclude(JsonInclude.Include.NON_NULL) String modeId) {
        public Option {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(kind, "kind");
        }

        /** An option that left the mode of the chat as it was. */
        Option(String id, String label, String kind) {
            this(id, label, kind, null);
        }
    }

    /** A note of the service ({@code UI-24}). */
    record Note(NoteKind note, Instant at) implements TimelineEntry {
        public Note {
            Objects.requireNonNull(note, "note");
            Objects.requireNonNull(at, "at");
        }
    }

    /** A change of the mode of the chat; {@code device} is the name of the device it came from, null for a reset. */
    record Mode(String modeId, ChangedBy by, @JsonInclude(JsonInclude.Include.NON_NULL) String device, Instant at)
            implements TimelineEntry {
        public Mode {
            Objects.requireNonNull(modeId, "modeId");
            Objects.requireNonNull(by, "by");
            Objects.requireNonNull(at, "at");
            if ((by == ChangedBy.RESET) != (device == null)) {
                throw new IllegalArgumentException("A change names its device, and a reset has none");
            }
        }
    }

    /** Who changed the mode. */
    enum ChangedBy {
        /** The owner, from a client. */
        @JsonProperty("owner")
        OWNER,
        /** The agent, with an option of its request that the owner chose. */
        @JsonProperty("agent")
        AGENT,
        /** The service, back to the safe mode. */
        @JsonProperty("reset")
        RESET
    }

    /** How an answer ended. */
    enum End {
        @JsonProperty("end")
        END,
        @JsonProperty("stopped")
        STOPPED,
        @JsonProperty("failed")
        FAILED,
        @JsonProperty("interrupted")
        INTERRUPTED
    }

    /** The notes of {@code SES-9}, {@code SES-10}, {@code SES-13} and {@code SES-14}. */
    enum NoteKind {
        @JsonProperty("context_lost")
        CONTEXT_LOST,
        @JsonProperty("interrupted")
        INTERRUPTED,
        @JsonProperty("no_client")
        NO_CLIENT,
        @JsonProperty("device_revoked")
        DEVICE_REVOKED
    }
}
