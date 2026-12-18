package io.github.artemdbondarenko.crawdad.service.mode;

import java.time.Instant;
import java.util.Objects;

/**
 * A mode the owner chose for a chat or for new chats: its id, the id of the paired device the choice came from, and
 * when ({@code SES-28}, {@code SES-34}). {@code device} is null when the service set the mode back to the safe one.
 */
public record ChosenMode(String id, String device, Instant at) {

    public ChosenMode {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(at, "at");
    }
}
