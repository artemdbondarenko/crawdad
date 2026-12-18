package io.github.artemdbondarenko.crawdad.service.mode;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Bound;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Decider;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Unasked;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Which modes of the adapter the owner can choose in this run, and why not the others ({@code SES-31}). It looks only
 * at the properties of a mode; a property the adapter does not know counts as the worst one.
 */
public final class ModePolicy {

    /** Why a mode is not available. */
    public enum Reason {
        /** The agent could change the data directory of the service. */
        DATA_DIRECTORY,
        /** The agent could change the files of the OS user that run programs. */
        HOME_FOLDER,
        /** A device is paired without a confirmation from a paired one. */
        PAIRING_UNCONFIRMED
    }

    /** Pairing asks no paired device to confirm a new one yet; this is the one place that knows. */
    private static final boolean PAIRING_CONFIRMED = false;

    private final List<Mode> modes;
    private final boolean holdsData;
    private final boolean holdsHome;
    private final boolean pairingConfirmed;

    /**
     * {@code modes} as {@link Mode#checked} returns them; {@code home} is the home folder of the OS user.
     */
    public ModePolicy(List<Mode> modes, Path workingDirectory, Path dataDirectory, Path home) {
        this(modes, workingDirectory, dataDirectory, home, PAIRING_CONFIRMED);
    }

    ModePolicy(List<Mode> modes, Path workingDirectory, Path dataDirectory, Path home, boolean pairingConfirmed) {
        this.modes = List.copyOf(modes);
        Path folder = real(workingDirectory);
        this.holdsData = real(dataDirectory).startsWith(folder);
        this.holdsHome = real(home).startsWith(folder);
        this.pairingConfirmed = pairingConfirmed;
    }

    /** The modes of the adapter, in its order. */
    public List<Mode> modes() {
        return modes;
    }

    /** Why {@code mode} is not available; empty when it is. */
    public Optional<Reason> unavailable(Mode mode) {
        if (!mode.free() || asSetUp()) {
            return Optional.empty();
        }
        if (holdsData) {
            return Optional.of(Reason.DATA_DIRECTORY);
        }
        if (holdsHome) {
            return Optional.of(Reason.HOME_FOLDER);
        }
        return !pairingConfirmed && needsConfirmedPairing(mode) ? Optional.of(Reason.PAIRING_UNCONFIRMED)
                : Optional.empty();
    }

    /** The mode marked safe, or the only one of an adapter that reports none. */
    public Mode safe() {
        return asSetUp() ? Mode.AS_SET_UP : modes.stream().filter(Mode::safe).findFirst().orElseThrow();
    }

    /**
     * The mode to use where {@code modeId} is written: the safe one when it is null, not one of the adapter's, or
     * not available ({@code SES-32}).
     */
    public Mode inForce(String modeId) {
        return modes.stream()
                .filter(mode -> mode.id().equals(modeId) && unavailable(mode).isEmpty())
                .findFirst()
                .orElseGet(this::safe);
    }

    private boolean asSetUp() {
        return modes.equals(List.of(Mode.AS_SET_UP));
    }

    private static boolean needsConfirmedPairing(Mode mode) {
        if (goesUnasked(mode, Unasked.EDIT)) {
            return true;
        }
        return mode.boundedBy() != Bound.OS_SANDBOX
                && (goesUnasked(mode, Unasked.CHANGE_COMMAND) || mode.decides() == null
                        || mode.decides() == Decider.MODEL);
    }

    private static boolean goesUnasked(Mode mode, Unasked what) {
        return mode.unasked() == null || mode.unasked().contains(what);
    }

    /** The path without links; as it is when it does not exist, for then nothing leads through it. */
    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
