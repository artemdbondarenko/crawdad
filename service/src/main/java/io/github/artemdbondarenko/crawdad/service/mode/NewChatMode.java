package io.github.artemdbondarenko.crawdad.service.mode;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The mode a new chat of this run starts in: what the owner set for the adapter and the working folder, or the safe
 * mode ({@code SES-27}, {@code SES-34}). Thread-safe.
 */
public final class NewChatMode {

    private static final Logger LOG = System.getLogger(NewChatMode.class.getName());

    private final ModePolicy policy;
    private final NewChatModeStore store;
    private final String adapter;
    private final Path workingDirectory;
    private final InstantSource clock;
    private volatile String resetId = newId();

    public NewChatMode(ModePolicy policy, NewChatModeStore store, String adapter, Path workingDirectory,
            InstantSource clock) {
        this.policy = policy;
        this.store = store;
        this.adapter = adapter;
        this.workingDirectory = workingDirectory;
        this.clock = clock;
    }

    public ModePolicy policy() {
        return policy;
    }

    /** The name of the adapter of this run. */
    public String adapter() {
        return adapter;
    }

    public Path workingDirectory() {
        return workingDirectory;
    }

    /** The id of the mode in force; a mode that is not available counts as the safe one ({@code SES-32}). */
    public String id() {
        return policy.inForce(store.find(adapter, workingDirectory).map(ChosenMode::id).orElse(null)).id();
    }

    /**
     * Names the last reset: another one after every {@link #reset} and in every run. A client that shows a free mode
     * under an older one has to ask the owner for it again ({@code SES-50}).
     */
    public String resetId() {
        return resetId;
    }

    /** The present id does not hold any more. */
    public synchronized void renewResetId() {
        resetId = newId();
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    /** The mode the owner set when {@link #id} is another one because it is not available ({@code SES-32}). */
    public Optional<String> notInForce() {
        return store.find(adapter, workingDirectory).map(ChosenMode::id).filter(set -> !set.equals(id()));
    }

    /**
     * Sets the mode, as the device with the id {@code device} asked; true when it is another one now. The caller has
     * checked that {@link #available} says so; when the mode cannot be saved, the old one stays.
     */
    public synchronized boolean set(String modeId, String device) throws IOException {
        if (modeId.equals(id())) {
            return false;
        }
        store.set(adapter, workingDirectory, new ChosenMode(modeId, device, clock.instant()));
        return true;
    }

    /** Whether the adapter has the mode and the owner may choose it now ({@code SES-31}). */
    public boolean available(String modeId) {
        return policy.inForce(modeId).id().equals(modeId);
    }

    /**
     * Puts every free mode set up to {@code revokedAt} back to the safe one, in every folder, and forgets those of
     * other adapters ({@code SES-35}). Returns how many; they are reset for this run also when that cannot be saved,
     * and the next start does it again.
     */
    public synchronized int reset(Instant revokedAt) {
        renewResetId();
        Set<String> confined = policy.modes().stream().filter(mode -> !mode.free()).map(Mode::id)
                .collect(Collectors.toSet());
        ChosenMode safe = new ChosenMode(policy.safe().id(), null, clock.instant());
        try {
            return store.reset(adapter, confined, safe, revokedAt);
        } catch (NewChatModeStore.UnsavedResetException e) {
            LOG.log(Level.WARNING, "The reset of free modes cannot be saved: " + LogText.cause(e.getCause()));
            return e.count();
        }
    }
}
