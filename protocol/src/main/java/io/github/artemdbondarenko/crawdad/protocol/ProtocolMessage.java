package io.github.artemdbondarenko.crawdad.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A message between the service and a client, as described in {@code crawdad-protocol.schema.json}.
 * Each record is one message kind; the JSON {@code type} field selects it. Records check their own
 * fields, so a message that exists in code is always valid against the schema.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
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
    @JsonSubTypes.Type(value = ProtocolMessage.SessionModeSet.class, name = "session.mode.set"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionRename.class, name = "session.rename"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionPinSet.class, name = "session.pin.set"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionArchiveSet.class, name = "session.archive.set"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionDelete.class, name = "session.delete"),
    @JsonSubTypes.Type(value = ProtocolMessage.SessionDeleted.class, name = "session.deleted"),
    @JsonSubTypes.Type(value = ProtocolMessage.SettingsNewChatModeSet.class, name = "settings.new_chat_mode.set"),
    @JsonSubTypes.Type(value = ProtocolMessage.SettingsChanged.class, name = "settings.changed"),
    @JsonSubTypes.Type(value = ProtocolMessage.FolderTrustGet.class, name = "folder.trust.get"),
    @JsonSubTypes.Type(value = ProtocolMessage.FolderTrustPage.class, name = "folder.trust.page"),
    @JsonSubTypes.Type(value = ProtocolMessage.FolderTrustGive.class, name = "folder.trust.give"),
    @JsonSubTypes.Type(value = ProtocolMessage.FolderTrustChanged.class, name = "folder.trust.changed"),
    @JsonSubTypes.Type(value = ProtocolMessage.ChangesChanged.class, name = "changes.changed"),
    @JsonSubTypes.Type(value = ProtocolMessage.ChangesWatch.class, name = "changes.watch"),
    @JsonSubTypes.Type(value = ProtocolMessage.ChangesList.class, name = "changes.list"),
    @JsonSubTypes.Type(value = ProtocolMessage.ChangesPage.class, name = "changes.page"),
    @JsonSubTypes.Type(value = ProtocolMessage.ChangesFile.class, name = "changes.file"),
    @JsonSubTypes.Type(value = ProtocolMessage.ChangesFilePage.class, name = "changes.file.page"),
    @JsonSubTypes.Type(value = ProtocolMessage.UserMessage.class, name = "user.message"),
    @JsonSubTypes.Type(value = ProtocolMessage.UserPicturesUnseen.class, name = "user.pictures.unseen"),
    @JsonSubTypes.Type(value = ProtocolMessage.ApprovalAnswer.class, name = "approval.answer"),
    @JsonSubTypes.Type(value = ProtocolMessage.TurnStop.class, name = "turn.stop"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageStart.class, name = "agent.message.start"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageDelta.class, name = "agent.message.delta"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageEnd.class, name = "agent.message.end"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentMessageStopped.class, name = "agent.message.stopped"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentTool.class, name = "agent.tool"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentPicture.class, name = "agent.picture"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentApprovalRequest.class, name = "agent.approval.request"),
    @JsonSubTypes.Type(value = ProtocolMessage.AgentApprovalClosed.class, name = "agent.approval.closed"),
    @JsonSubTypes.Type(value = ProtocolMessage.PairingRequest.class, name = "pairing.request"),
    @JsonSubTypes.Type(value = ProtocolMessage.PairingAnswer.class, name = "pairing.answer"),
    @JsonSubTypes.Type(value = ProtocolMessage.PairingClosed.class, name = "pairing.closed"),
    @JsonSubTypes.Type(value = ProtocolMessage.PairingNotice.class, name = "pairing.notice"),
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

    /** What an agent may do without asking in a mode. */
    Set<String> UNASKED = Set.of("edit", "read_command", "change_command", "outside");

    /** Who decides about what a mode does not let the agent do unasked. */
    Set<String> DECIDERS = Set.of("owner", "model", "nobody");

    /** What keeps the agent to its mode. */
    Set<String> BOUNDS = Set.of("os_sandbox", "agent_rules", "none");

    /** Why a mode is not available. */
    Set<String> UNAVAILABLE_REASONS = Set.of("data_directory", "home_folder", "keys_unprotected");

    /** How a wait for the confirmation of a new device ended. */
    Set<String> PAIRING_OUTCOMES = Set.of("confirmed", "declined", "expired", "left", "no_confirmer", "failed");

    /** The outcomes of a wait that a device decided, and that name it. */
    Set<String> PAIRING_ANSWERED = Set.of("confirmed", "declined");

    /** Who changed the mode of a chat. */
    Set<String> MODE_CHANGERS = Set.of("owner", "agent", "reset");

    /** The formats of a picture. */
    Set<String> PICTURE_TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    /** The most pictures in a message ({@code PIC-18}). */
    int MAX_PICTURES = 10;

    /** Why a picture of an answer is not shown ({@code PIC-24}). */
    Set<String> PICTURE_PROBLEMS = Set.of("too_many", "missing", "unsupported", "too_large", "no_space");

    /** The id of a picture ({@code PIC-9}). */
    Pattern PICTURE_ID = Pattern.compile("[0-9a-f]{32}");

    /** Kinds of an item of the configuration the agent reads from the repository. */
    Set<String> TRUST_KINDS =
            Set.of("hook", "mcp_server", "rule", "environment", "settings", "skill", "instructions");

    /** What happened to an item since the owner last trusted the folder. */
    Set<String> TRUST_CHANGES = Set.of("new", "changed", "removed");

    /** Where a symbolic link on the path of an item leads: inside or outside the repository. */
    Set<String> TRUST_LINKS = Set.of("inside", "outside");

    /** Why the working folder cannot be compared with its last commit, or that it is. */
    Set<String> CHANGES_STATES = Set.of("home_folder", "untrusted", "no_git", "no_repository", "foreign_repository",
            "unreadable", "too_slow", "counting", "ready");

    /** How a file differs from the last commit. */
    Set<String> FILE_CHANGES = Set.of("new", "changed", "deleted", "renamed");

    /** What can be shown of the content of a changed file. */
    Set<String> FILE_CONTENTS = Set.of("text", "link", "binary", "too_large", "not_read", "line_ends");

    /** How the right to run a changed file changed. */
    Set<String> EXECUTABLE_CHANGES = Set.of("added", "removed");

    /** The rules of git that changed lately; {@code repository} is another repository. */
    Set<String> RECENT_CHANGES = Set.of("gitignore", "exclude", "global", "repository");

    /** Whether a line of a changed file is in both contents, in the new one or in the old one. */
    Set<String> LINE_CHANGES = Set.of("same", "added", "removed");

    /**
     * Service to client, first after the connection opens; {@code markdownVersion} is {@code MAJOR.MINOR};
     * {@code newChatMode} is the id of the mode a new chat starts in; {@code modeResetId} is another one after every
     * start of the service and every revocation of a device.
     */
    record ServiceReady(
            Boolean canStop,
            String markdownVersion,
            List<Mode> modes,
            String newChatMode,
            String modeResetId,
            Boolean folderTrusted)
            implements ProtocolMessage {
        public ServiceReady {
            if (canStop == null) {
                throw new IllegalArgumentException("Missing field: can_stop");
            }
            requireMatching(markdownVersion, "markdown_version", MAJOR_MINOR);
            modes = requireList(modes, "modes");
            if (modes.isEmpty()) {
                throw new IllegalArgumentException("Empty field: modes");
            }
            requireMatching(newChatMode, "new_chat_mode", MODE_ID);
            requireNotEmpty(modeResetId, "mode_reset_id");
            requirePresent(folderTrusted, "folder_trusted");
        }
    }

    /**
     * A mode of the agent. {@code unasked}, {@code decides} and {@code boundedBy} are null when the adapter does not
     * know them, and are written as null; {@code hidesPaths} says that the agent cannot read the places of device keys
     * in this mode; {@code unavailableBecause} is there only for a mode that is not available.
     */
    record Mode(
            String id,
            String label,
            String description,
            @JsonProperty(required = true) List<String> unasked,
            @JsonProperty(required = true) String decides,
            @JsonProperty(required = true) String boundedBy,
            Boolean safe,
            Boolean hidesPaths,
            Boolean available,
            @JsonInclude(JsonInclude.Include.NON_NULL) String unavailableBecause) {
        public Mode {
            requireMatching(id, "id", MODE_ID);
            requireLength(label, "label", 40);
            requireLength(description, "description", 1000);
            if (unasked != null) {
                unasked = requireList(unasked, "unasked");
                unasked.forEach(what -> requireOneOf(what, "unasked", UNASKED));
                if (Set.copyOf(unasked).size() != unasked.size()) {
                    throw new IllegalArgumentException("Repeated value in field: unasked");
                }
            }
            if (decides != null) {
                requireOneOf(decides, "decides", DECIDERS);
            }
            if (boundedBy != null) {
                requireOneOf(boundedBy, "bounded_by", BOUNDS);
            }
            requirePresent(safe, "safe");
            requirePresent(hidesPaths, "hides_paths");
            requirePresent(available, "available");
            if (!available) {
                requireOneOf(unavailableBecause, "unavailable_because", UNAVAILABLE_REASONS);
            } else if (unavailableBecause != null) {
                throw new IllegalArgumentException("An available mode has no unavailable_because");
            }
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

    /** Client to service: change the mode of a chat. */
    record SessionModeSet(String sessionId, String modeId) implements ProtocolMessage {
        public SessionModeSet {
            requireNotEmpty(sessionId, "session_id");
            requireMatching(modeId, "mode_id", MODE_ID);
        }
    }

    /** Client to service: give a chat a name, which is one line and not only of spaces ({@code SES-37}). */
    record SessionRename(String sessionId, String title) implements ProtocolMessage {
        public SessionRename {
            requireNotEmpty(sessionId, "session_id");
            requireLength(title, "title", MAX_CHAT_NAME);
            if (!CHAT_NAME_VISIBLE.matcher(title).find() || CHAT_NAME_CONTROL.matcher(title).find()) {
                throw new IllegalArgumentException("Wrong format of field: title");
            }
        }
    }

    /** Client to service: pin a chat to the top of the list, or unpin it ({@code SES-38}). */
    record SessionPinSet(String sessionId, Boolean pinned) implements ProtocolMessage {
        public SessionPinSet {
            requireNotEmpty(sessionId, "session_id");
            requirePresent(pinned, "pinned");
        }
    }

    /** Client to service: put a chat into the archive, or take it out ({@code SES-39}). */
    record SessionArchiveSet(String sessionId, Boolean archived) implements ProtocolMessage {
        public SessionArchiveSet {
            requireNotEmpty(sessionId, "session_id");
            requirePresent(archived, "archived");
        }
    }

    /**
     * Client to service: delete a chat ({@code SES-41}). {@code state} and {@code lastTurnAt} are those of the summary
     * the owner was shown. {@code subchats} are all the subchats of the chat the owner was shown, archived ones too
     * ({@code SES-53}); null or left out is none.
     */
    record SessionDelete(String sessionId, String state, String lastTurnAt,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ShownChat> subchats) implements ProtocolMessage {
        public SessionDelete {
            requireNotEmpty(sessionId, "session_id");
            requireOneOf(state, "state", SESSION_STATES);
            requireMatching(lastTurnAt, "last_turn_at", TIME);
            subchats = subchats == null ? List.of() : requireList(subchats, "subchats");
        }
    }

    /** A subchat that is to be deleted with its main chat, as its summary was when the owner was shown it. */
    record ShownChat(String sessionId, String state, String lastTurnAt) {
        public ShownChat {
            requireNotEmpty(sessionId, "session_id");
            requireOneOf(state, "state", SESSION_STATES);
            requireMatching(lastTurnAt, "last_turn_at", TIME);
        }
    }

    /**
     * Service to client, on every open connection: a chat is deleted ({@code SES-44}). {@code agentRecordLeft} says
     * that the adapter does not support deleting, so the agent keeps its record.
     */
    record SessionDeleted(String sessionId, Boolean agentRecordLeft) implements ProtocolMessage {
        public SessionDeleted {
            requireNotEmpty(sessionId, "session_id");
            requirePresent(agentRecordLeft, "agent_record_left");
        }
    }

    /** Client to service: set the mode of a new chat. */
    record SettingsNewChatModeSet(String modeId) implements ProtocolMessage {
        public SettingsNewChatModeSet {
            requireMatching(modeId, "mode_id", MODE_ID);
        }
    }

    /** Service to client, on every open connection: the mode of a new chat changed, or a device was revoked. */
    record SettingsChanged(String newChatMode, String modeResetId) implements ProtocolMessage {
        public SettingsChanged {
            requireMatching(newChatMode, "new_chat_mode", MODE_ID);
            requireNotEmpty(modeResetId, "mode_reset_id");
        }
    }

    /** Client to service: ask for a page of what the owner is asked to trust; {@code cursor} is null for the first one. */
    record FolderTrustGet(@JsonInclude(JsonInclude.Include.NON_NULL) String cursor) implements ProtocolMessage {
        public FolderTrustGet {
            requireNotEmptyIfPresent(cursor, "cursor");
        }
    }

    /**
     * Service to client: a page of the items that changed since the owner last trusted the folder; {@code unchanged}
     * counts the others, {@code fingerprint} is of the whole configuration, {@code nextCursor} is null on the last page.
     */
    record FolderTrustPage(
            String adapter,
            String folder,
            String fingerprint,
            Integer unchanged,
            List<TrustItem> items,
            @JsonProperty(required = true) String nextCursor)
            implements ProtocolMessage {
        public FolderTrustPage {
            requireNotEmpty(adapter, "adapter");
            requireNotEmpty(folder, "folder");
            requireNotEmpty(fingerprint, "fingerprint");
            requireNumber(unchanged, "unchanged");
            items = requireList(items, "items");
            requireNotEmptyIfPresent(nextCursor, "next_cursor");
        }
    }

    /**
     * One item of the configuration the agent reads from the repository; it never carries its own fingerprint.
     * {@code name} and {@code link} may be null; {@code diff} is only for instructions that are new or changed.
     */
    record TrustItem(
            String path,
            String kind,
            @JsonInclude(JsonInclude.Include.NON_NULL) String name,
            String change,
            @JsonInclude(JsonInclude.Include.NON_NULL) String link,
            Boolean checked,
            @JsonInclude(JsonInclude.Include.NON_NULL) String diff) {
        public TrustItem {
            requireNotEmpty(path, "path");
            requireOneOf(kind, "kind", TRUST_KINDS);
            requireNotEmptyIfPresent(name, "name");
            requireOneOf(change, "change", TRUST_CHANGES);
            if (link != null) {
                requireOneOf(link, "link", TRUST_LINKS);
            }
            requirePresent(checked, "checked");
            if (diff != null && (!kind.equals("instructions") || change.equals("removed"))) {
                throw new IllegalArgumentException("Only new or changed instructions have a diff");
            }
        }
    }

    /** Client to service: the owner trusts the configuration the client showed. */
    record FolderTrustGive(String adapter, String folder, String fingerprint) implements ProtocolMessage {
        public FolderTrustGive {
            requireNotEmpty(adapter, "adapter");
            requireNotEmpty(folder, "folder");
            requireNotEmpty(fingerprint, "fingerprint");
        }
    }

    /** Service to client, on every open connection: the working folder became trusted or untrusted. */
    record FolderTrustChanged(Boolean trusted) implements ProtocolMessage {
        public FolderTrustChanged {
            requirePresent(trusted, "trusted");
        }
    }

    /**
     * What the list shows of a chat; times are UTC in RFC 3339 with {@code Z}. A subchat, and only it, names its main
     * chat in {@code mainSessionId} and says in {@code withoutFork} whether its agent does not know that chat.
     */
    record SessionSummary(
            String sessionId,
            String title,
            String createdAt,
            String lastTurnAt,
            String state,
            String modeId,
            Boolean pinned,
            Boolean archived,
            Boolean canFork,
            @JsonInclude(JsonInclude.Include.NON_NULL) String mainSessionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean withoutFork) {
        /** A chat that is not a subchat. */
        public SessionSummary(String sessionId, String title, String createdAt, String lastTurnAt, String state,
                String modeId, Boolean pinned, Boolean archived, Boolean canFork) {
            this(sessionId, title, createdAt, lastTurnAt, state, modeId, pinned, archived, canFork, null, null);
        }

        public SessionSummary {
            requireNotEmpty(sessionId, "session_id");
            requirePresent(title, "title");
            requireMatching(createdAt, "created_at", TIME);
            requireMatching(lastTurnAt, "last_turn_at", TIME);
            requireOneOf(state, "state", SESSION_STATES);
            requireMatching(modeId, "mode_id", MODE_ID);
            requirePresent(pinned, "pinned");
            requirePresent(archived, "archived");
            requirePresent(canFork, "can_fork");
            if (mainSessionId != null) {
                requireNotEmpty(mainSessionId, "main_session_id");
                requirePresent(withoutFork, "without_fork");
            } else if (withoutFork != null) {
                throw new IllegalArgumentException("Wrong value of field: without_fork");
            }
        }
    }

    /** One entry of the timeline of a chat; the JSON {@code entry} field selects it. */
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
    sealed interface TimelineEntry {

        /**
         * A message of the owner. {@code pictures} is null or left out when there are none, which reads as an empty
         * list; {@code unseen} is true when the agent did not get them, and null otherwise.
         */
        record User(
                String text,
                String at,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Picture> pictures,
                @JsonInclude(JsonInclude.Include.NON_NULL) Boolean unseen)
                implements TimelineEntry {
            public User {
                pictures = requirePictures(pictures);
                requireTextOrPictures(text, pictures);
                requireMatching(at, "at", TIME);
                if (unseen != null && (!unseen || pictures.isEmpty())) {
                    throw new IllegalArgumentException("Wrong value of field: unseen");
                }
            }

            /** A message without pictures. */
            public User(String text, String at) {
                this(text, at, null, null);
            }
        }

        /**
         * A text segment of an answer, or a part of one; {@code end} is null while the answer is under way.
         * {@code pictures} is null or left out when there are none, which reads as an empty list.
         */
        record Agent(
                String messageId,
                String text,
                @JsonProperty(required = true) String end,
                String at,
                @JsonInclude(JsonInclude.Include.NON_EMPTY) List<AnswerPicture> pictures)
                implements TimelineEntry {
            public Agent {
                requireNotEmpty(messageId, "message_id");
                requirePresent(text, "text");
                if (end != null) {
                    requireOneOf(end, "end", ANSWER_ENDS);
                }
                requireMatching(at, "at", TIME);
                if (pictures != null && pictures.isEmpty()) {
                    throw new IllegalArgumentException("Empty field: pictures");
                }
                pictures = pictures == null ? List.of() : requireList(pictures, "pictures");
            }

            /** A part without pictures. */
            public Agent(String messageId, String text, String end, String at) {
                this(messageId, text, end, at, null);
            }
        }

        /** A picture the adapter reported, or the {@code problem} it is not shown for; the other one is null. */
        record AgentPicture(
                String messageId,
                @JsonInclude(JsonInclude.Include.NON_NULL) Picture picture,
                @JsonInclude(JsonInclude.Include.NON_NULL) String problem)
                implements TimelineEntry {
            public AgentPicture {
                requireNotEmpty(messageId, "message_id");
                requireOutcome(picture, problem, null);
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

        /** A change of the mode of the chat; {@code device} is the name of its device, null for a reset. */
        record Mode(String modeId, String by, @JsonInclude(JsonInclude.Include.NON_NULL) String device, String at)
                implements TimelineEntry {
            public Mode {
                requireMatching(modeId, "mode_id", MODE_ID);
                requireOneOf(by, "by", MODE_CHANGERS);
                if (!by.equals("reset")) {
                    requireNotEmpty(device, "device");
                } else if (device != null) {
                    throw new IllegalArgumentException("A reset has no device");
                }
                requireMatching(at, "at", TIME);
            }
        }
    }

    /**
     * What became of the image {@code place}, from 1, of a text segment; {@code source} is its destination as it is
     * written. One of the other fields says the rest, as in {@link AgentPicture}.
     */
    record AnswerPicture(
            int place,
            String source,
            @JsonInclude(JsonInclude.Include.NON_NULL) Picture picture,
            @JsonInclude(JsonInclude.Include.NON_NULL) String problem,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean shown) {
        public AnswerPicture {
            requirePlace(place, source);
            requireOutcome(picture, problem, shown);
        }
    }

    /** A picture of a message of the owner or of an answer; its size is in pixels, as it is shown. */
    record Picture(String id, String type, int width, int height) {
        public Picture {
            requireMatching(id, "id", PICTURE_ID);
            requireOneOf(type, "type", PICTURE_TYPES);
            if (width < 1 || height < 1) {
                throw new IllegalArgumentException("Wrong size of a picture");
            }
        }
    }

    /**
     * Client to service: a text for the agent, in the chat of {@code sessionId} or a new chat named by {@code draftId};
     * {@code modeId} is the mode the client showed, or null. {@code pictures} is null or left out when there are none,
     * which reads as an empty list. The first text of a subchat also names its main chat and, as {@code modeResetId},
     * the last reset of modes the client was told; {@code withoutFork} is true when the owner agreed that the agent
     * will not know the main chat, and may be null.
     */
    record UserMessage(
            @JsonInclude(JsonInclude.Include.NON_NULL) String sessionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String draftId,
            String text,
            String modeId,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> pictures,
            @JsonInclude(JsonInclude.Include.NON_NULL) String mainSessionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String modeResetId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean withoutFork)
            implements ProtocolMessage {
        public UserMessage {
            requireExactlyOne(sessionId, draftId);
            if (mainSessionId != null) {
                requireNotEmpty(draftId, "draft_id");
                requireNotEmpty(mainSessionId, "main_session_id");
                requireNotEmpty(modeResetId, "mode_reset_id");
            } else if (modeResetId != null || withoutFork != null) {
                throw new IllegalArgumentException("Missing field: main_session_id");
            }
            requireNotEmptyIfPresent(sessionId, "session_id");
            requireNotEmptyIfPresent(draftId, "draft_id");
            pictures = requirePictures(pictures);
            pictures.forEach(id -> requireMatching(id, "pictures", PICTURE_ID));
            requireTextOrPictures(text, pictures);
            requireMatching(modeId, "mode_id", MODE_ID);
        }

        /** A message in a chat, or the first one of a chat that is not a subchat. */
        public UserMessage(String sessionId, String draftId, String text, String modeId, List<String> pictures) {
            this(sessionId, draftId, text, modeId, pictures, null, null, null);
        }

        /** A message without pictures. */
        public UserMessage(String sessionId, String draftId, String text, String modeId) {
            this(sessionId, draftId, text, modeId, null);
        }

        /** A text in the chat {@code sessionId}. */
        public UserMessage(String sessionId, String text, String modeId) {
            requireNotEmpty(sessionId, "session_id");
            this(sessionId, null, text, modeId);
        }

        /** The first text of a new chat. */
        public static UserMessage ofDraft(String draftId, String text, String modeId) {
            return new UserMessage(null, requireNotEmpty(draftId, "draft_id"), text, modeId);
        }
    }

    /** Service to client: the agent does not get the pictures of the last message of the owner in the chat. */
    record UserPicturesUnseen(String sessionId) implements ProtocolMessage {
        public UserPicturesUnseen {
            requireNotEmpty(sessionId, "session_id");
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

    /**
     * Service to client: what became of a picture of an answer. {@code place} and {@code source} are null for a picture
     * the adapter reported. Exactly one of {@code picture}, {@code problem} and {@code shown} is not null; the last one
     * says that the image names a picture the adapter has reported.
     */
    record AgentPicture(
            String sessionId,
            String messageId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer place,
            @JsonInclude(JsonInclude.Include.NON_NULL) String source,
            @JsonInclude(JsonInclude.Include.NON_NULL) Picture picture,
            @JsonInclude(JsonInclude.Include.NON_NULL) String problem,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean shown)
            implements ProtocolMessage {
        public AgentPicture {
            requireNotEmpty(sessionId, "session_id");
            requireNotEmpty(messageId, "message_id");
            if (place != null || source != null) {
                requirePresent(place, "place");
                requirePlace(place, source);
            } else if (shown != null) {
                throw new IllegalArgumentException("Missing field: place");
            }
            requireOutcome(picture, problem, shown);
        }
    }

    /** One answer the owner can give to a request for approval; {@code modeId} when it also changes the mode, or null. */
    record ApprovalOption(
            String id, String label, String kind, @JsonInclude(JsonInclude.Include.NON_NULL) String modeId) {
        public ApprovalOption {
            requireNotEmpty(id, "id");
            requireNotEmpty(label, "label");
            requireOneOf(kind, "kind", OPTION_KINDS);
            requireModeIfPresent(modeId, "mode_id");
        }

        /** An option that leaves the mode of the chat as it is. */
        public ApprovalOption(String id, String label, String kind) {
            this(id, label, kind, null);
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
     * Service to client: a new device waits for a confirmation. {@code name} and {@code userAgent} come from the new
     * device, escaped and cut by the service; {@code userAgent} is null when it sent none; {@code expiresIn} is the
     * seconds left of the term of the code.
     */
    record PairingRequest(
            String requestId,
            String name,
            String address,
            @JsonProperty(required = true) String userAgent,
            String check,
            Integer expiresIn)
            implements ProtocolMessage {
        public PairingRequest {
            requireNotEmpty(requestId, "request_id");
            requireNotEmpty(name, "name");
            requireNotEmpty(address, "address");
            requireNotEmptyIfPresent(userAgent, "user_agent");
            requireMatching(check, "check", CHECK);
            requirePresent(expiresIn, "expires_in");
            if (expiresIn < 0) {
                throw new IllegalArgumentException("Negative field: expires_in");
            }
        }
    }

    /** Client to service: the owner confirms ({@code true}) or declines the new device of a request. */
    record PairingAnswer(String requestId, Boolean confirm) implements ProtocolMessage {
        public PairingAnswer {
            requireNotEmpty(requestId, "request_id");
            requirePresent(confirm, "confirm");
        }
    }

    /** Service to client: the wait ended; {@code device} names the device that answered, and only when one did. */
    record PairingClosed(String requestId, String outcome, @JsonInclude(JsonInclude.Include.NON_NULL) String device)
            implements ProtocolMessage {
        public PairingClosed {
            requireNotEmpty(requestId, "request_id");
            requireOneOf(outcome, "outcome", PAIRING_OUTCOMES);
            if (PAIRING_ANSWERED.contains(outcome)) {
                requireNotEmpty(device, "device");
            } else if (device != null) {
                throw new IllegalArgumentException("Only an outcome a device decided has a device");
            }
        }
    }

    /** Service to client: a device was paired. */
    record PairingNotice(String name, String address, String at) implements ProtocolMessage {
        public PairingNotice {
            requireNotEmpty(name, "name");
            requireNotEmpty(address, "address");
            requireMatching(at, "at", TIME);
        }
    }

    /**
     * Service to client, after {@link ServiceReady} and whenever a count ended with another result: numbers only.
     * {@code revision} is null when there is nothing to list.
     */
    record ChangesChanged(
            @JsonProperty(required = true) String revision,
            String state,
            Integer files,
            Integer untracked,
            Integer hiddenFiles,
            Integer hiddenFolders,
            Integer closedFolders,
            Integer nested,
            Integer recent)
            implements ProtocolMessage {
        public ChangesChanged {
            requireNotEmptyIfPresent(revision, "revision");
            requireOneOf(state, "state", CHANGES_STATES);
            requireNumber(files, "files");
            requireNumber(untracked, "untracked");
            requireNumber(hiddenFiles, "hidden_files");
            requireNumber(hiddenFolders, "hidden_folders");
            requireNumber(closedFolders, "closed_folders");
            requireNumber(nested, "nested");
            requireNumber(recent, "recent");
        }
    }

    /** Client to service: whether the owner can see the changed files or the code of one. */
    record ChangesWatch(Boolean open) implements ProtocolMessage {
        public ChangesWatch {
            requirePresent(open, "open");
        }
    }

    /** Client to service: ask for a page of what a revision lists; {@code cursor} is null for the first one. */
    record ChangesList(String revision, @JsonInclude(JsonInclude.Include.NON_NULL) String cursor)
            implements ProtocolMessage {
        public ChangesList {
            requireNotEmpty(revision, "revision");
            requireNotEmptyIfPresent(cursor, "cursor");
        }
    }

    /** Service to client: files by path, then nested repositories, then recent changes, newest first. */
    record ChangesPage(String revision, List<ChangesEntry> entries, @JsonProperty(required = true) String nextCursor)
            implements ProtocolMessage {
        public ChangesPage {
            requireNotEmpty(revision, "revision");
            entries = requireList(entries, "entries");
            requireNotEmptyIfPresent(nextCursor, "next_cursor");
        }
    }

    /**
     * What a revision lists; the JSON {@code kind} field selects it. {@code escaped} is true when the paths of the
     * entry are written with {@code \x} and two digits for a byte that is not UTF-8, and null otherwise.
     */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = ChangesEntry.File.class, name = "file"),
        @JsonSubTypes.Type(value = ChangesEntry.Nested.class, name = "nested"),
        @JsonSubTypes.Type(value = ChangesEntry.Recent.class, name = "recent")
    })
    sealed interface ChangesEntry {

        /** A changed file; what does not apply to it is null, such as {@code size} for a deleted one. */
        record File(
                String path,
                @JsonInclude(JsonInclude.Include.NON_NULL) Boolean escaped,
                String fileId,
                String change,
                @JsonInclude(JsonInclude.Include.NON_NULL) Boolean untracked,
                @JsonInclude(JsonInclude.Include.NON_NULL) String oldPath,
                String content,
                @JsonInclude(JsonInclude.Include.NON_NULL) Long size,
                @JsonInclude(JsonInclude.Include.NON_NULL) String executable,
                @JsonInclude(JsonInclude.Include.NON_NULL) Boolean lossy)
                implements ChangesEntry {
            public File {
                requireNotEmpty(path, "path");
                requireTrueIfPresent(escaped, "escaped");
                requireNotEmpty(fileId, "file_id");
                requireOneOf(change, "change", FILE_CHANGES);
                requireTrueIfPresent(untracked, "untracked");
                requireNotEmptyIfPresent(oldPath, "old_path");
                if ((oldPath != null) != change.equals("renamed")) {
                    throw new IllegalArgumentException("The field old_path is for a renamed file only");
                }
                requireOneOf(content, "content", FILE_CONTENTS);
                if (size != null && size < 0) {
                    throw new IllegalArgumentException("Negative field: size");
                }
                if (executable != null) {
                    requireOneOf(executable, "executable", EXECUTABLE_CHANGES);
                }
                requireTrueIfPresent(lossy, "lossy");
            }
        }

        /** A repository inside the working folder. */
        record Nested(String path, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean escaped)
                implements ChangesEntry {
            public Nested {
                requireNotEmpty(path, "path");
                requireTrueIfPresent(escaped, "escaped");
            }
        }

        /** Rules of git that changed within the last hour; {@code path} is null when there is none to tell. */
        record Recent(
                @JsonProperty(required = true) String path,
                @JsonInclude(JsonInclude.Include.NON_NULL) Boolean escaped,
                String what,
                String changedAt)
                implements ChangesEntry {
            public Recent {
                requireNotEmptyIfPresent(path, "path");
                requireTrueIfPresent(escaped, "escaped");
                requireOneOf(what, "what", RECENT_CHANGES);
                requireMatching(changedAt, "changed_at", TIME);
            }
        }
    }

    /** Client to service: ask for a page of the lines of a file; {@code cursor} is null for the first one. */
    record ChangesFile(String revision, String fileId, @JsonInclude(JsonInclude.Include.NON_NULL) String cursor)
            implements ProtocolMessage {
        public ChangesFile {
            requireNotEmpty(revision, "revision");
            requireNotEmpty(fileId, "file_id");
            requireNotEmptyIfPresent(cursor, "cursor");
        }
    }

    /** Service to client: a page of the lines of a file, the old and the new ones in one text. */
    record ChangesFilePage(
            String revision,
            String fileId,
            List<ChangedLine> lines,
            @JsonProperty(required = true) String nextCursor)
            implements ProtocolMessage {
        public ChangesFilePage {
            requireNotEmpty(revision, "revision");
            requireNotEmpty(fileId, "file_id");
            lines = requireList(lines, "lines");
            requireNotEmptyIfPresent(nextCursor, "next_cursor");
        }
    }

    /** A line without its end; {@code more} is true when the next one goes on with it, and null otherwise. */
    record ChangedLine(String change, String text, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean more) {
        public ChangedLine {
            requireOneOf(change, "change", LINE_CHANGES);
            requirePresent(text, "text");
            requireTrueIfPresent(more, "more");
        }
    }

    /**
     * Service to client: the last message from the client was rejected; the connection stays open. It names the chat
     * or the new chat of that message, when it named one: at most one of {@code sessionId} and {@code draftId}.
     * {@code itemKind} is the kind of the item of {@link ErrorCode#CONFIGURATION_ITEM_TOO_LONG}, null with any other
     * code. {@code message} is in English, for people who read the protocol; a client shows the {@code code}.
     */
    record Error(
            @JsonInclude(JsonInclude.Include.NON_NULL) String sessionId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String draftId,
            ErrorCode code,
            @JsonInclude(JsonInclude.Include.NON_NULL) String itemKind,
            String message)
            implements ProtocolMessage {
        public Error {
            if (code == null) {
                throw new IllegalArgumentException("Missing field: code");
            }
            if ((itemKind != null) != (code == ErrorCode.CONFIGURATION_ITEM_TOO_LONG)) {
                throw new IllegalArgumentException("The field item_kind is for configuration_item_too_long only");
            }
            if (itemKind != null) {
                requireOneOf(itemKind, "item_kind", TRUST_KINDS);
            }
            if (sessionId != null && draftId != null) {
                throw new IllegalArgumentException("Both fields: session_id and draft_id");
            }
            requireNotEmptyIfPresent(sessionId, "session_id");
            requireNotEmptyIfPresent(draftId, "draft_id");
            requireNotEmpty(message, "message");
        }

        /** An error about the chat {@code sessionId}, or about no chat when it is null. */
        public Error(String sessionId, ErrorCode code, String message) {
            this(sessionId, null, code, message);
        }

        public Error(String sessionId, String draftId, ErrorCode code, String message) {
            this(sessionId, draftId, code, null, message);
        }
    }

    /** {@code MAJOR.MINOR}, as the schema has it. */
    Pattern MAJOR_MINOR = Pattern.compile("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");

    /** The id of a mode, as the schema has it. */
    Pattern MODE_ID = Pattern.compile("[a-z][a-z0-9-]{0,31}");
    /** How long a name of a chat may be, and what it needs and may not hold, as in the schema ({@code SES-37}). */
    int MAX_CHAT_NAME = 100;
    Pattern CHAT_NAME_VISIBLE = Pattern.compile("[^\\x{0}-\\x{20}\\x{7f}-\\x{a0}\\x{1680}\\x{2000}-\\x{200a}"
            + "\\x{2028}\\x{2029}\\x{202f}\\x{205f}\\x{3000}\\x{feff}]");
    Pattern CHAT_NAME_CONTROL = Pattern.compile("[\\x{0}-\\x{1f}\\x{7f}-\\x{9f}\\x{2028}\\x{2029}]");

    /** The check value of a new device: four capital letters, as the schema has it. */
    Pattern CHECK = Pattern.compile("[A-Z]{4}");

    /** A time in UTC as RFC 3339 with {@code Z}, as the schema has it. */
    Pattern TIME = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?Z");

    private static void requirePresent(Object value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("Missing field: " + field);
        }
    }

    private static void requireNumber(Integer value, String field) {
        requirePresent(value, field);
        if (value < 0) {
            throw new IllegalArgumentException("Negative field: " + field);
        }
    }

    private static void requireTrueIfPresent(Boolean value, String field) {
        if (value != null && !value) {
            throw new IllegalArgumentException("Wrong value of field: " + field);
        }
    }

    private static void requireNotEmptyIfPresent(String value, String field) {
        if (value != null && value.isEmpty()) {
            throw new IllegalArgumentException("Empty field: " + field);
        }
    }

    private static void requireModeIfPresent(String value, String field) {
        if (value != null) {
            requireMatching(value, field, MODE_ID);
        }
    }

    /** Counts characters as JSON Schema does: by code points. */
    private static void requireLength(String value, String field, int most) {
        requireNotEmpty(value, field);
        if (value.codePointCount(0, value.length()) > most) {
            throw new IllegalArgumentException("Too long field: " + field);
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

    /** Null, for a field left out, is no pictures; a list that is there holds 1 to {@link #MAX_PICTURES}. */
    private static <T> List<T> requirePictures(List<T> pictures) {
        if (pictures == null) {
            return List.of();
        }
        if (pictures.isEmpty()) {
            throw new IllegalArgumentException("Empty field: pictures");
        }
        if (pictures.size() > MAX_PICTURES) {
            throw new IllegalArgumentException("Too many pictures");
        }
        return requireList(pictures, "pictures");
    }

    private static void requirePlace(int place, String source) {
        if (place < 1) {
            throw new IllegalArgumentException("Wrong value of field: place");
        }
        requireNotEmpty(source, "source");
    }

    /** Exactly one of the three says what became of a picture. */
    private static void requireOutcome(Picture picture, String problem, Boolean shown) {
        if (Stream.of(picture, problem, shown).filter(Objects::nonNull).count() != 1) {
            throw new IllegalArgumentException("Not exactly one field: picture, problem or shown");
        }
        if (problem != null) {
            requireOneOf(problem, "problem", PICTURE_PROBLEMS);
        }
        if (shown != null && !shown) {
            throw new IllegalArgumentException("Wrong value of field: shown");
        }
    }

    private static void requireTextOrPictures(String text, List<?> pictures) {
        requirePresent(text, "text");
        if (pictures.isEmpty()) {
            requireNotEmpty(text, "text");
        }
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
