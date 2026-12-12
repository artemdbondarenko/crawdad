package io.github.artemdbondarenko.crawdad.service.session;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The state of a chat, as the registry keeps it and the summary of a chat shows it ({@code SES-8}). */
public enum SessionState {
    /** No answer is under way. */
    @JsonProperty("idle")
    IDLE,
    /** An answer is under way and no request of it is open. */
    @JsonProperty("answering")
    ANSWERING,
    /** A request for approval of the chat is open. */
    @JsonProperty("waiting")
    WAITING,
    /** An answer was under way when the service stopped, and no text has been sent since. */
    @JsonProperty("interrupted")
    INTERRUPTED
}
