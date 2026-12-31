package io.github.artemdbondarenko.crawdad.protocol;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/**
 * What an {@code error} is about ({@code MSG-10}). A client shows its own text for a code, in its language, so a code
 * is never used with another meaning. The list is in {@code specs/conversation.md}, "Codes of errors".
 */
public enum ErrorCode {
    /** The text is not a message a client may send. */
    INVALID_MESSAGE,
    /** The cursor of a list, a timeline or the question about trust is not one the service gave. */
    UNKNOWN_CURSOR,
    /** No chat has this {@code session_id}. */
    UNKNOWN_CHAT,
    /** This connection does not have the chat open. */
    CHAT_NOT_OPEN,
    /** The request was never sent to this connection, or is closed. */
    UNKNOWN_REQUEST,
    /** The option is not one of the request. */
    UNKNOWN_OPTION,
    /** The agent cannot stop an answer. */
    CANNOT_STOP,
    /** The owner has not trusted the working folder. */
    FOLDER_UNTRUSTED,
    /** The mode of new chats is not the one the client showed. */
    NEW_CHAT_MODE_CHANGED,
    /** The mode of the chat is not the one the client showed. */
    CHAT_MODE_CHANGED,
    /** The limit of new chats from one device. */
    TOO_MANY_NEW_CHATS,
    /** Every live session is busy. */
    TOO_MANY_ANSWERS,
    /** The chat could not be written. */
    CHAT_NOT_CREATED,
    /** The agent could not fork the session of the main chat, or did not in time; no subchat was created. */
    FORK_UNAVAILABLE,
    /** The timeline of the chat could not be read. */
    TIMELINE_UNREADABLE,
    /** The text could not be written to the timeline and was not sent to the agent. */
    TEXT_NOT_KEPT,
    /** A picture of the message is not there for this device; the message was not sent to the agent. */
    PICTURE_GONE,
    /** The agent has not let go of an answer that was stopped. */
    AGENT_NOT_RELEASED,
    /** The agent could not answer. */
    AGENT_FAILED,
    /** The agent could not change its mode for this text. */
    AGENT_MODE_NOT_CHANGED,
    /** The mode is unknown or not available. */
    MODE_UNAVAILABLE,
    /** The limit of changes of the mode of a chat. */
    MODE_CHANGES_TOO_OFTEN,
    /** The mode of the chat could not be written. */
    MODE_NOT_SAVED,
    /** The mode of new chats could not be written. */
    NEW_CHAT_MODE_NOT_SAVED,
    /** The name of the chat, or that it is pinned or archived, could not be written. */
    CHAT_NOT_SAVED,
    /** The chat is to be archived while an answer is under way. */
    CHAT_BUSY,
    /** An archived chat is to be pinned. */
    CHAT_ARCHIVED,
    /** A subchat is to be pinned. */
    SUBCHAT_NOT_PINNED,
    /** A turn has started since the owner was shown the chat that is to be deleted. */
    CHAT_CHANGED,
    /** The chat is being deleted. */
    CHAT_DELETING,
    /** Another program holds the agent's record of the chat, which was not deleted. */
    AGENT_RECORD_BUSY,
    /** The agent could not delete its record of the chat. */
    AGENT_DELETE_FAILED,
    /** The agent did not say in time whether it deleted its record of the chat. */
    AGENT_DELETE_UNKNOWN,
    /** A file of the chat could not be deleted. */
    CHAT_NOT_DELETED,
    /** The device was unpaired meanwhile. */
    DEVICE_UNPAIRED,
    /** What is trusted is not what the folder holds now. */
    FOLDER_CHANGED,
    /** The working folder became another one while it was read. */
    FOLDER_REPLACED,
    /** The working folder cannot be read. */
    FOLDER_UNREADABLE,
    /** The trust could not be written. */
    TRUST_NOT_SAVED,
    /** The adapter failed to list the configuration and gave no reason. */
    CONFIGURATION_UNLISTED,
    /** An item does not fit a page; {@code item_kind} is its kind. */
    CONFIGURATION_ITEM_TOO_LONG,
    /** The adapter gave the reason, and {@code message} holds it. */
    ADAPTER_MESSAGE,
    /** The request to confirm a new device was never sent to this connection, or is closed. */
    PAIRING_REQUEST_CLOSED,
    /** The service does not have this revision of the changes, or no such file in it. */
    UNKNOWN_REVISION,
    /** The lines of a changed file cannot be given. */
    CHANGE_UNAVAILABLE;

    /** The code as the messages have it. */
    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
