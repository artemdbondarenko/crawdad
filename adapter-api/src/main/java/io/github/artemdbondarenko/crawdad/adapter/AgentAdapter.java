package io.github.artemdbondarenko.crawdad.adapter;

import java.util.List;
import java.util.function.Consumer;

/**
 * How the service talks to an agent: its modes, sessions, started or resumed, texts and their answers, the owner's answers
 * to the agent's requests for approval, stopping an answer and ending a session. The service calls
 * {@link #answer}, {@link #stop} and {@link #endSession} from another thread while
 * {@link #sendMessage} of the same session is still running, and does not wait for it to return.
 */
public interface AgentAdapter {

    /**
     * The modes of the agent, in the order a client shows them ({@code ADAPTER-30}, {@code ADAPTER-31}). They are
     * the same for the whole life of the adapter. The default is for an adapter without modes: it has the one mode
     * {@link Mode#AS_SET_UP} ({@code ADAPTER-38}).
     */
    default List<Mode> modes() {
        return List.of();
    }

    /**
     * Whether the agent of an adapter that reports no modes cannot read the places of
     * {@link AdapterContext#protectedPaths()}, by a confinement of the agent itself ({@code ADAPTER-46}). An adapter
     * that reports modes says so for each of them in {@link Mode#hidesPaths()}, and this is not asked.
     */
    default boolean hidesPaths() {
        return false;
    }

    /**
     * Starts a session in the mode {@code modeId} and returns its id and, for an adapter that resumes sessions or
     * changes the records of its agent, the external id to do so by later ({@code ADAPTER-23}, {@code ADAPTER-35}).
     */
    SessionStart startSession(String modeId);

    /**
     * Resumes the session of {@code externalId}, an id {@link #startSession} gave, and returns the id of the live
     * session. The working folder is that of the current run and the mode is {@code modeId}, never ones kept with
     * the session ({@code ADAPTER-26}). A session in the archive of the agent is taken out of it first
     * ({@code ADAPTER-51}). The default is for an adapter that cannot resume sessions.
     *
     * @throws SessionBusyException when another writer holds the session
     * @throws SessionGoneException when the session cannot be found or resumed ({@code ADAPTER-27})
     */
    default String resumeSession(String externalId, String modeId) throws SessionBusyException, SessionGoneException {
        throw new SessionGoneException("This adapter does not resume sessions");
    }

    /**
     * Sends the user's text to the agent; the answer arrives in {@code listener} as {@link AgentEvent}s.
     * Returns when the answer has ended. The turn runs in the mode {@code modeId}; when the agent reports that it
     * is in another one, the text fails ({@code ADAPTER-35}).
     *
     * @throws IllegalArgumentException if the session is unknown or the text is empty
     */
    void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener);

    /**
     * Whether the agent gives pictures of the owner to its model in this session ({@code ADAPTER-52}). The service asks
     * before every turn with pictures, since it may depend on the model in use; the adapter answers without waiting for
     * its agent. The default is for an adapter without pictures.
     */
    default boolean takesPictures(String sessionId) {
        return false;
    }

    /**
     * As {@link #sendMessage(String, String, String, Consumer)}, for a message that may hold pictures
     * ({@code ADAPTER-53}). It holds some only after {@link #takesPictures} said yes, and the agent then gets all of
     * them, in their order, or the message fails. The default passes the text on.
     */
    default void sendMessage(String sessionId, OwnerMessage message, String modeId, Consumer<AgentEvent> listener) {
        sendMessage(sessionId, message.text(), modeId, listener);
    }

    /**
     * Makes the agent forget every answer of the owner that allowed something for the rest of the session, and
     * returns once that is done ({@code ADAPTER-36}). The default is for an adapter that cannot.
     *
     * @throws RuntimeException when the grants are not dropped; the service then starts no turn of the chat
     */
    default void dropSessionGrants(String sessionId) {
        throw new UnsupportedOperationException("This adapter cannot drop what the owner allowed for a session");
    }

    /**
     * The owner chose the option {@code optionId} of the open request {@code requestId}. The service
     * calls it at most once per request, only for an option of that request ({@code ADAPTER-17}).
     */
    void answer(String sessionId, String requestId, String optionId);

    /** Whether this adapter can stop an answer under way ({@code ADAPTER-18}). The service asks once. */
    boolean canStop();

    /**
     * Stops the answer under way in the session: open requests are declined, and the answer ends with
     * {@link AgentEvent.Stopped}. Called only when {@link #canStop()} is true; does nothing when no
     * answer is under way.
     */
    void stop(String sessionId);

    /**
     * Ends the live session ({@code ADAPTER-14}): declines its open requests, stops its answer if it can, and
     * frees what the session holds in memory; what the adapter keeps to resume it stays ({@code ADAPTER-24}).
     * Must not wait for the answer to end. Events reported after this reach no client.
     */
    void endSession(String sessionId);

    /**
     * Deletes the agent's record of the session of {@code externalId}, an id {@link #startSession} gave, and says what
     * became of it ({@code ADAPTER-49}). The service ends the live session before. The default is for an adapter that
     * does not support it; the chat is deleted from Crawdad all the same.
     *
     * <p>As for {@link #renameSession}, {@link #archiveSession} and {@link #unarchiveSession}, the adapter answers
     * within a limit of time of its own, and the cause of a failure stays in its log ({@code ADAPTER-48}).
     */
    default DeleteOutcome deleteSession(String externalId) {
        return DeleteOutcome.UNSUPPORTED;
    }

    /**
     * Gives the agent's record of the session the name {@code title}, which the owner gave the chat: one line, not
     * empty ({@code ADAPTER-50}). The session may be live, also with an answer under way. The default is for an
     * adapter that does not support it.
     */
    default ChangeOutcome renameSession(String externalId, String title) {
        return ChangeOutcome.UNSUPPORTED;
    }

    /**
     * Puts the agent's record of the session into the agent's archive, without deleting anything of it
     * ({@code ADAPTER-50}). The service ends the live session before. The default is for an adapter that does not
     * support it.
     */
    default ChangeOutcome archiveSession(String externalId) {
        return ChangeOutcome.UNSUPPORTED;
    }

    /**
     * Takes the agent's record of the session out of the agent's archive ({@code ADAPTER-50}). The default is for an
     * adapter that does not support it.
     */
    default ChangeOutcome unarchiveSession(String externalId) {
        return ChangeOutcome.UNSUPPORTED;
    }

    /**
     * Whether the agent executes configuration found in the repository it works in: hooks, MCP servers,
     * permission rules, environment variables in its settings ({@code ADAPTER-9}). The service asks once,
     * when it creates the adapter.
     */
    boolean executesRepositoryConfiguration();

    /**
     * Lists what the agent reads by itself from the repository when a session starts in the working folder
     * ({@code ADAPTER-41}–{@code ADAPTER-44}); empty when it reads nothing. The adapter only reads files for it, with
     * its own code, and starts nothing. The service asks before and after every turn, so it has to be quick. The
     * default is for an adapter that cannot tell: an empty list would promise the owner that there is nothing.
     *
     * @throws RepositoryConfigurationException when the list would not be whole; never a part of it
     */
    default List<ConfigurationItem> repositoryConfiguration() throws RepositoryConfigurationException {
        throw new RepositoryConfigurationException(
                "This adapter cannot list what its agent reads from the working folder");
    }
}
