package io.github.artemdbondarenko.crawdad.adapter;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * How much an agent may do without asking the owner ({@code specs/agent-adapters.md}, "Modes"). {@code unasked},
 * {@code decides} and {@code boundedBy} are null when they are not known; such a mode is free. A mode may hold
 * anything: {@link #checked} tells what is wrong with the list an adapter reports. {@code hidesPaths} says that the
 * agent cannot read the places of device keys in this mode ({@code ADAPTER-46}).
 */
public record Mode(
        String id, String label, String description, Set<Unasked> unasked, Decider decides, Bound boundedBy,
        boolean safe, boolean hidesPaths) {

    /** What the agent does without asking. */
    public enum Unasked {
        /** Changes files in the working folder. */
        EDIT,
        /** Runs commands that only read. */
        READ_COMMAND,
        /** Runs commands that change something. */
        CHANGE_COMMAND,
        /** Reaches outside the working folder or the network. */
        OUTSIDE
    }

    /** Who decides about the rest. */
    public enum Decider {
        /** The owner answers a request. */
        OWNER,
        /** A model of the agent decides. */
        MODEL,
        /** Nothing else is done. */
        NOBODY
    }

    /** What keeps the agent to the mode. */
    public enum Bound {
        /** A sandbox of the operating system. */
        OS_SANDBOX,
        /** Only the agent's own checks. */
        AGENT_RULES,
        NONE
    }

    /** The one mode of an adapter that reports none ({@code ADAPTER-38}). */
    public static final Mode AS_SET_UP = new Mode("default", "As the agent is set up",
            "Crawdad does not know what the agent does without asking.", null, null, null, false);

    private static final int MOST_MODES = 8;
    private static final int LONGEST_LABEL = 40;
    private static final int LONGEST_DESCRIPTION = 1000;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{0,31}");

    public Mode {
        // Not Set.copyOf: a missing element is for checked() to tell about.
        unasked = unasked == null ? null : Collections.unmodifiableSet(new LinkedHashSet<>(unasked));
    }

    /** A mode that does not hide the places of device keys. */
    public Mode(String id, String label, String description, Set<Unasked> unasked, Decider decides, Bound boundedBy,
            boolean safe) {
        this(id, label, description, unasked, decides, boundedBy, safe, false);
    }

    /** The same mode, hiding the places of device keys or not. */
    public Mode withHidesPaths(boolean hides) {
        return new Mode(id, label, description, unasked, decides, boundedBy, safe, hides);
    }

    /** Whether this is the one mode of an adapter that reports none, {@link #AS_SET_UP}, whatever it hides. */
    public boolean asSetUp() {
        return withHidesPaths(false).equals(AS_SET_UP);
    }

    /**
     * Whether something goes without the owner that could change anything: anything but reading commands goes
     * unasked, somebody else than the owner decides, or it is not known ({@code ADAPTER-31}).
     */
    public boolean free() {
        return unasked == null || boundedBy == null || decides != Decider.OWNER
                || !Set.of(Unasked.READ_COMMAND).containsAll(unasked);
    }

    /**
     * The modes of an adapter that reports {@code reported}: the same list, or {@link #AS_SET_UP} alone when it is
     * empty ({@code ADAPTER-38}).
     *
     * @throws IllegalArgumentException when the list breaks {@code ADAPTER-30} or {@code ADAPTER-31}, with what is wrong
     */
    public static List<Mode> checked(List<Mode> reported) {
        return checked(reported, false);
    }

    /**
     * As {@link #checked(List)}; {@link #AS_SET_UP} of an adapter that reports no modes hides the places of device keys
     * when {@code adapterHidesPaths} says so ({@code ADAPTER-46}).
     */
    public static List<Mode> checked(List<Mode> reported, boolean adapterHidesPaths) {
        require(reported != null, "there is no list of modes");
        if (reported.isEmpty()) {
            return List.of(AS_SET_UP.withHidesPaths(adapterHidesPaths));
        }
        require(reported.size() <= MOST_MODES, "there are " + reported.size() + " modes, more than " + MOST_MODES);
        Set<String> ids = new HashSet<>();
        int safe = 0;
        for (Mode mode : reported) {
            require(mode != null, "a mode is missing");
            require(mode.id != null && ID.matcher(mode.id).matches(), "the id of a mode is not valid: " + mode.id);
            require(ids.add(mode.id), "two modes have the id " + mode.id);
            requireLength(mode.label, LONGEST_LABEL, "label", mode.id);
            requireLength(mode.description, LONGEST_DESCRIPTION, "description", mode.id);
            require(mode.unasked == null || !mode.unasked.contains(null),
                    "what goes without asking in the mode " + mode.id + " has a missing value");
            if (mode.safe) {
                require(!mode.free(), "the mode " + mode.id + " is marked safe, but it is free");
                safe++;
            }
        }
        require(safe == 1, safe + " modes are marked safe, not one");
        return List.copyOf(reported);
    }

    private static void requireLength(String value, int longest, String what, String id) {
        int length = value == null ? 0 : value.codePointCount(0, value.length());
        require(length >= 1 && length <= longest, "the " + what + " of the mode " + id + " has " + length
                + " characters, not 1 to " + longest);
    }

    private static void require(boolean holds, String wrong) {
        if (!holds) {
            throw new IllegalArgumentException(wrong);
        }
    }
}
