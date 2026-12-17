package io.github.artemdbondarenko.crawdad.adapter;

import java.util.function.Consumer;

/**
 * How the service talks to an agent: sessions, started or resumed, texts and their answers, the owner's answers
 * to the agent's requests for approval, stopping an answer and ending a session. The service calls
 * {@link #answer}, {@link #stop} and {@link #endSession} from another thread while
 * {@link #sendMessage} of the same session is still running, and does not wait for it to return.
 */
public interface AgentAdapter {

    /**
     * Starts a session and returns its id and, for an adapter that resumes sessions, the external id to resume it
     * by later ({@code ADAPTER-23}).
     */
    SessionStart startSession();

    /**
     * Resumes the session of {@code externalId}, an id {@link #startSession()} gave, and returns the id of the live
     * session. The working folder, the sandbox and the approval policy are those of the current run, never ones kept
     * with the session ({@code ADAPTER-26}). The default is for an adapter that cannot resume sessions.
     *
     * @throws SessionBusyException when another writer holds the session
     * @throws SessionGoneException when the session cannot be found or resumed ({@code ADAPTER-27})
     */
    default String resumeSession(String externalId) throws SessionBusyException, SessionGoneException {
        throw new SessionGoneException("This adapter does not resume sessions");
    }

    /**
     * Sends the user's text to the agent; the answer arrives in {@code listener} as {@link AgentEvent}s.
     * Returns when the answer has ended.
     *
     * @throws IllegalArgumentException if the session is unknown or the text is empty
     */
    void sendMessage(String sessionId, String text, Consumer<AgentEvent> listener);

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
     * Whether the agent executes configuration found in the repository it works in: hooks, MCP servers,
     * permission rules, environment variables in its settings ({@code ADAPTER-9}). The service asks once,
     * when it creates the adapter.
     */
    boolean executesRepositoryConfiguration();
}
