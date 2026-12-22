package io.github.artemdbondarenko.crawdad.service.mode;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Which modes of the adapter the owner can choose in this run, and why not the others ({@code SES-31}): a free mode is
 * closed only where it could reach the data of the service or the home folder.
 */
public final class ModePolicy {

    /** Why a mode is not available. */
    public enum Reason {
        /** The agent could change the data directory of the service. */
        DATA_DIRECTORY,
        /** The agent could change the files of the OS user that run programs. */
        HOME_FOLDER
    }

    private final List<Mode> modes;
    private final boolean holdsData;
    private final boolean holdsHome;

    /**
     * {@code modes} as {@link Mode#checked} returns them; {@code home} is the home folder of the OS user.
     */
    public ModePolicy(List<Mode> modes, Path workingDirectory, Path dataDirectory, Path home) {
        this.modes = List.copyOf(modes);
        Path folder = real(workingDirectory);
        this.holdsData = real(dataDirectory).startsWith(folder);
        this.holdsHome = real(home).startsWith(folder);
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
        return holdsHome ? Optional.of(Reason.HOME_FOLDER) : Optional.empty();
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

    /** The path without links; as it is when it does not exist, for then nothing leads through it. */
    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
