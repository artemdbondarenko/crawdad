package io.github.artemdbondarenko.crawdad.service.pairing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

/**
 * The one pairing code the service holds, in memory only: six digits from {@link SecureRandom}, valid
 * for five minutes and once. Five wrong attempts, counted from all sources together, burn it; a new
 * code replaces the previous one. A right code may open a wait for the confirmation of a paired device,
 * which ends with the first decision and at the latest with the term of the code. Each code's
 * {@link PairingOutcome} completes the future handed to the {@code crawdad pair} that asked for it.
 */
public final class PairingCodes {

    public static final Duration TERM = Duration.ofMinutes(5);
    public static final int ATTEMPTS = 5;

    private static final int BOUND = 1_000_000;
    private static final int REQUEST_ID_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Runs a task after a delay; the production timer is {@link CompletableFuture#delayedExecutor}. */
    @FunctionalInterface
    interface Timer {
        void schedule(Runnable task, Duration delay);
    }

    /**
     * A code just issued, for the {@code crawdad pair} that asked for it. {@code previousBurnedFrom}
     * holds the sources of the attempts that burned the previous code, if it burned.
     */
    public record Issued(
            String code, Duration expiresIn, Optional<List<String>> previousBurnedFrom,
            CompletableFuture<PairingOutcome> outcome, CompletableFuture<String> waitStarted) {

        /** Keeps the code out of logs and error messages. */
        @Override
        public String toString() {
            return "Issued[code=<hidden>, expiresIn=" + expiresIn + ", previousBurnedFrom=" + previousBurnedFrom + "]";
        }
    }

    /** What {@link #attempt} did with an entered code. */
    public sealed interface Attempt {

        /**
         * The code was right and is now used up. The caller adds the device and then reports it with
         * {@link #paired}, or reports with {@link #failed} that it could not; the first report tells the
         * waiting {@code crawdad pair}, later ones change nothing.
         */
        final class Accepted implements Attempt {

            private final Optional<String> requestedName;
            private final CompletableFuture<PairingOutcome> outcome;

            private Accepted(Optional<String> requestedName, CompletableFuture<PairingOutcome> outcome) {
                this.requestedName = requestedName;
                this.outcome = outcome;
            }

            /** The name given to {@code crawdad pair --name}, if any. */
            public Optional<String> requestedName() {
                return requestedName;
            }

            public void paired(String name, String address, String userAgent) {
                outcome.complete(new PairingOutcome.Paired(name, address, userAgent));
            }

            /** The device could not be added; the code is not given back. */
            public void failed() {
                outcome.complete(new PairingOutcome.Failed());
            }

            @Override
            public String toString() {
                return "Accepted[requestedName=" + requestedName + "]";
            }
        }

        /**
         * The code was right and is now used up; a wait for a confirmation is open. The caller asks the clients,
         * waits for {@link #decision}, and after {@link Decision.Confirmed} adds the device and reports it with
         * {@link #paired} or {@link #failed}. {@link #left} ends the wait when the new device goes away.
         */
        final class Waiting implements Attempt {

            private final PairingCodes codes;
            private final Pending pending;
            private final Wait wait;
            private final Duration expiresIn;

            private Waiting(PairingCodes codes, Pending pending, Wait wait, Duration expiresIn) {
                this.codes = codes;
                this.pending = pending;
                this.wait = wait;
                this.expiresIn = expiresIn;
            }

            /** Random, not guessable; an answer counts only with it. */
            public String requestId() {
                return wait.requestId;
            }

            /** The check value the new device sent. */
            public String check() {
                return wait.check;
            }

            /** The address the new device came from. */
            public String address() {
                return wait.address;
            }

            /** The name given to {@code crawdad pair --name}, if any. */
            public Optional<String> requestedName() {
                return pending.requestedName;
            }

            /** What was left of the term of the code when the wait opened. */
            public Duration expiresIn() {
                return expiresIn;
            }

            /** Completes once, with the first decision. */
            public CompletableFuture<Decision> decision() {
                return wait.decision.copy();
            }

            public void paired(String name, String address, String userAgent) {
                pending.outcome.complete(new PairingOutcome.Paired(name, address, userAgent));
            }

            /** The confirmed device could not be added; the code is not given back. */
            public void failed() {
                pending.outcome.complete(new PairingOutcome.Failed());
            }

            /** The new device went away; a wait that is decided already does not change. */
            public void left() {
                codes.decide(pending, new Decision.Left(), new PairingOutcome.Left());
            }

            @Override
            public String toString() {
                return "Waiting[requestId=" + wait.requestId + ", address=" + wait.address + "]";
            }
        }

        /** No code, or it is wrong, expired, used or burned; the caller cannot tell which. */
        record Rejected() implements Attempt {}
    }

    /** How a wait for a confirmation ended. */
    public sealed interface Decision {

        /** An active device, {@code deviceId} named {@code device}, confirmed the new one. */
        record Confirmed(String deviceId, String device) implements Decision {}

        /** The device named {@code device} declined the new one. */
        record Declined(String device) implements Decision {}

        /** The term of the code ended first. */
        record Unconfirmed() implements Decision {}

        /** The request of the new device broke. */
        record Left() implements Decision {}

        /** No active device was left to confirm. */
        record NoConfirmer() implements Decision {}
    }

    /** {@link #issue} while a wait is open: no new code is given ({@code PAIR-19}). */
    public static final class WaitOpenException extends IllegalStateException {

        private static final long serialVersionUID = 1L;

        WaitOpenException() {
            super("A confirmation of a new device is awaited");
        }
    }

    /** A wait for a confirmation, guarded by the monitor of its {@link PairingCodes}. */
    private static final class Wait {

        private final String requestId;
        private final String check;
        private final String address;
        private final CompletableFuture<Decision> decision = new CompletableFuture<>();

        private Wait(String requestId, String check, String address) {
            this.requestId = requestId;
            this.check = check;
            this.address = address;
        }
    }

    /** The current code. Not a record, so that no generated {@code toString} shows the code. */
    private static final class Pending {

        private final byte[] code;
        private final Instant expiresAt;
        private final Optional<String> requestedName;
        private final CompletableFuture<PairingOutcome> outcome = new CompletableFuture<>();
        private final CompletableFuture<String> waitStarted = new CompletableFuture<>();
        private final Set<String> wrongFrom = new LinkedHashSet<>();
        private int wrongAttempts;
        /** The wait the right code opened; null before. The code is current until the wait is decided. */
        private Wait wait;

        private Pending(String code, Instant expiresAt, Optional<String> requestedName) {
            this.code = code.getBytes(StandardCharsets.US_ASCII);
            this.expiresAt = expiresAt;
            this.requestedName = requestedName;
        }
    }

    private final Clock clock;
    private final Timer timer;
    /** Draws a number below {@link #BOUND} for the digits of a code. */
    private final IntSupplier draw;
    private Pending current;
    /** The last code that burned, until a waiter got it or the next code reported it. */
    private PairingOutcome.Burned lastBurned;

    /** Codes on the system clock, expired by a background timer. */
    public PairingCodes() {
        this(Clock.systemUTC(), (task, delay) ->
                CompletableFuture.delayedExecutor(delay.toMillis(), TimeUnit.MILLISECONDS).execute(task));
    }

    PairingCodes(Clock clock, Timer timer) {
        this(clock, timer, () -> RANDOM.nextInt(BOUND));
    }

    /** With the digits drawn by {@code draw}, so that a test can repeat a code. */
    PairingCodes(Clock clock, Timer timer, IntSupplier draw) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.timer = Objects.requireNonNull(timer, "timer");
        this.draw = Objects.requireNonNull(draw, "draw");
    }

    /**
     * Issues a new code, replacing the current one, whose waiter learns {@link PairingOutcome.Replaced}.
     * {@code requestedName} is the name from {@code crawdad pair --name}, or {@code null}.
     *
     * @throws WaitOpenException while a wait for a confirmation is open; nothing changes
     */
    public Issued issue(String requestedName) {
        Pending replaced;
        Pending issued;
        List<String> burnedFrom;
        Pending unconfirmed = null;
        synchronized (this) {
            if (current != null && current.wait != null) {
                // A wait whose term ended is over even when its timer has not fired yet.
                if (clock.instant().isBefore(current.expiresAt)) {
                    throw new WaitOpenException();
                }
                unconfirmed = current;
                current = null;
            }
            replaced = current;
            // The new code differs from the one it replaces, so the old digits stop working for sure.
            String code;
            do {
                code = "%06d".formatted(draw.getAsInt());
            } while (replaced != null && code.equals(new String(replaced.code, StandardCharsets.US_ASCII)));
            issued = new Pending(code, clock.instant().plus(TERM), Optional.ofNullable(requestedName));
            current = issued;
            burnedFrom = lastBurned == null ? null : lastBurned.addresses();
            lastBurned = null;
        }
        if (replaced != null) {
            replaced.outcome.complete(new PairingOutcome.Replaced());
        }
        scheduleExpiry(issued, TERM);
        String code = new String(issued.code, StandardCharsets.US_ASCII);
        // The waiter gets a copy, so it can wait on the outcome but cannot complete it.
        if (unconfirmed != null) {
            finish(unconfirmed, new Decision.Unconfirmed(), new PairingOutcome.Unconfirmed());
        }
        return new Issued(code, TERM, Optional.ofNullable(burnedFrom), issued.outcome.copy(), issued.waitStarted.copy());
    }

    /**
     * Checks an entered code from {@code address}. A right code is used up; a wrong one counts against
     * the current code, and the fifth wrong attempt burns it. While a wait is open every code is rejected,
     * and none counts.
     */
    public Attempt attempt(String entered, String address) {
        return check(entered, null, address);
    }

    /**
     * As {@link #attempt}, but a right code opens a wait for a confirmation instead of pairing at once
     * ({@code PAIR-17}); {@code check} is the check value the new device sent.
     */
    public Attempt attemptWithConfirmation(String entered, String check, String address) {
        return check(entered, Objects.requireNonNull(check, "check"), address);
    }

    /** {@code check} is null for a code that pairs at once. */
    private Attempt check(String entered, String check, String address) {
        Objects.requireNonNull(entered, "entered");
        Objects.requireNonNull(address, "address");
        PairingOutcome ended = null;
        Pending pending;
        Wait opened = null;
        Duration left = null;
        boolean right;
        synchronized (this) {
            pending = current;
            if (pending == null || pending.wait != null) {
                return new Attempt.Rejected();
            }
            Instant now = clock.instant();
            if (!now.isBefore(pending.expiresAt)) {
                current = null;
                ended = new PairingOutcome.Expired();
                right = false;
            } else {
                // Constant-time comparison, so timing does not tell how many digits are right.
                right = MessageDigest.isEqual(pending.code, entered.getBytes(StandardCharsets.US_ASCII));
                if (right && check == null) {
                    current = null;
                } else if (right) {
                    opened = new Wait(requestId(), check, address);
                    pending.wait = opened;
                    left = Duration.between(now, pending.expiresAt);
                } else {
                    pending.wrongAttempts++;
                    pending.wrongFrom.add(address);
                    if (pending.wrongAttempts >= ATTEMPTS) {
                        current = null;
                        lastBurned = new PairingOutcome.Burned(List.copyOf(pending.wrongFrom));
                        ended = lastBurned;
                    }
                }
            }
        }
        if (ended != null) {
            pending.outcome.complete(ended);
        }
        if (opened != null) {
            pending.waitStarted.complete(address);
            return new Attempt.Waiting(this, pending, opened, left);
        }
        return right ? new Attempt.Accepted(pending.requestedName, pending.outcome) : new Attempt.Rejected();
    }

    /**
     * The answer of the active device {@code deviceId}, named {@code device}, to the wait {@code requestId}. It counts,
     * and returns true, only when that wait is open and undecided: the first answer decides.
     */
    public boolean answer(String requestId, boolean confirm, String deviceId, String device) {
        Objects.requireNonNull(requestId, "requestId");
        Pending pending;
        synchronized (this) {
            pending = current;
            if (pending == null || pending.wait == null || !pending.wait.requestId.equals(requestId)) {
                return false;
            }
            current = null;
        }
        if (confirm) {
            finish(pending, new Decision.Confirmed(deviceId, device), null);
        } else {
            finish(pending, new Decision.Declined(device), new PairingOutcome.Declined(device));
        }
        return true;
    }

    /** No active device is left: an open wait ends at once. */
    public void noConfirmer() {
        Pending pending;
        synchronized (this) {
            pending = current;
        }
        if (pending != null) {
            decide(pending, new Decision.NoConfirmer(), new PairingOutcome.NoConfirmer());
        }
    }

    /**
     * Ends the open wait of {@code pending} with {@code decision}, unless it is decided or gone; {@code outcome}, when
     * not null, goes to the waiting {@code crawdad pair}. The code is used up either way.
     */
    private void decide(Pending pending, Decision decision, PairingOutcome outcome) {
        synchronized (this) {
            if (current != pending || pending.wait == null) {
                return;
            }
            current = null;
        }
        finish(pending, decision, outcome);
    }

    /** Completes the wait of {@code pending}, which the caller has just taken out of {@link #current}. */
    private static void finish(Pending pending, Decision decision, PairingOutcome outcome) {
        pending.wait.decision.complete(decision);
        if (outcome != null) {
            pending.outcome.complete(outcome);
        }
    }

    private static String requestId() {
        byte[] bytes = new byte[REQUEST_ID_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Tells that {@code burned}, as completed by this object, reached the waiting {@code crawdad pair}, so the
     * next code does not report it again. A later burn, which nobody has seen yet, stays remembered.
     */
    public void burnReported(PairingOutcome.Burned burned) {
        synchronized (this) {
            // Identity, not equality: an equal list of sources may belong to a newer code.
            if (lastBurned == burned) {
                lastBurned = null;
            }
        }
    }

    /**
     * Undoes {@link #burnReported} when {@code burned} did not reach the waiter after all, so the next code reports
     * it. A later burn, remembered since, is the one the next code reports.
     */
    public void burnNotReported(PairingOutcome.Burned burned) {
        synchronized (this) {
            if (lastBurned == null) {
                lastBurned = burned;
            }
        }
    }

    private void scheduleExpiry(Pending pending, Duration delay) {
        timer.schedule(() -> expire(pending), delay);
    }

    private void expire(Pending pending) {
        Duration left;
        boolean waiting;
        synchronized (this) {
            if (current != pending) {
                return;
            }
            left = Duration.between(clock.instant(), pending.expiresAt);
            waiting = pending.wait != null;
            if (!left.isPositive() && !waiting) {
                current = null;
            }
        }
        if (left.isPositive()) {
            scheduleExpiry(pending, left);
        } else if (waiting) {
            decide(pending, new Decision.Unconfirmed(), new PairingOutcome.Unconfirmed());
        } else {
            pending.outcome.complete(new PairingOutcome.Expired());
        }
    }
}
