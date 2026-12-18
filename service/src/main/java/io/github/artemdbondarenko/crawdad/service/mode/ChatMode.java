package io.github.artemdbondarenko.crawdad.service.mode;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The mode one chat is in, and whether it may change ({@code SES-28}, {@code SES-29}): only to a mode that is
 * available, and only so often ({@code SES-25}). It starts in the safe mode. Not thread-safe: the chat guards it.
 */
public final class ChatMode {

    /** How often the mode of one chat may change in a minute ({@code SES-25}). */
    static final int CHANGES_IN_A_MINUTE = 6;

    private static final Duration MINUTE = Duration.ofMinutes(1);

    /** What came of a wish to change the mode. */
    public enum Outcome {
        CHANGED,
        /** The chat is in that mode already. */
        SAME,
        /** The adapter has no such mode, or it is not available now. */
        UNAVAILABLE,
        TOO_OFTEN
    }

    private final ModePolicy policy;
    private final InstantSource clock;
    private final Deque<Instant> recent = new ArrayDeque<>();
    private String id;
    private int changes;
    private int dropped;

    public ChatMode(ModePolicy policy, InstantSource clock) {
        this.policy = policy;
        this.clock = clock;
        this.id = policy.safe().id();
    }

    public String id() {
        return id;
    }

    public Outcome set(String modeId) {
        Outcome outcome = check(modeId);
        if (outcome == Outcome.CHANGED) {
            recent.addLast(clock.instant());
            id = modeId;
            changes++;
        }
        return outcome;
    }

    /** What {@link #set} would return now; nothing changes. */
    public Outcome check(String modeId) {
        if (!policy.inForce(modeId).id().equals(modeId)) {
            return Outcome.UNAVAILABLE;
        }
        if (modeId.equals(id)) {
            return Outcome.SAME;
        }
        Instant minuteAgo = clock.instant().minus(MINUTE);
        while (!recent.isEmpty() && !recent.getFirst().isAfter(minuteAgo)) {
            recent.removeFirst();
        }
        return recent.size() < CHANGES_IN_A_MINUTE ? Outcome.CHANGED : Outcome.TOO_OFTEN;
    }

    /** How many times the mode has changed; given back to {@link #grantsDropped} once the grants are dropped. */
    public int changes() {
        return changes;
    }

    /** Whether the mode changed since the grants of the session were last dropped ({@code SES-29}). */
    public boolean hasGrantsToDrop() {
        return dropped != changes;
    }

    /** The agent forgot every grant given before the change number {@code upTo}. */
    public void grantsDropped(int upTo) {
        dropped = upTo;
    }
}
