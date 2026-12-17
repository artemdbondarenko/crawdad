package io.github.artemdbondarenko.crawdad.adapter;

import java.util.regex.Pattern;

/**
 * The version of the adapter contract and the attributes an adapter jar names itself with in its manifest
 * ({@code specs/agent-adapters.md}, "Adapter jar").
 */
public final class AdapterApi {

    /**
     * The version of the adapter contract this module belongs to, {@code MAJOR.MINOR}
     * ({@code specs/agent-adapters.md}, "Contract versions"). The service takes an adapter built for the same major
     * version and for a minor version no greater than its own ({@code ADAPTER-7}).
     */
    public static final String VERSION = "1.0";

    /** The manifest attribute with the name of the adapter, the value of {@code --agent}. */
    public static final String NAME_ATTRIBUTE = "Crawdad-Adapter-Name";

    /** The manifest attribute with the version of the adapter contract the adapter is built for. */
    public static final String VERSION_ATTRIBUTE = "Crawdad-Adapter-API-Version";

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,31}");

    private static final Pattern MAJOR_MINOR =
            Pattern.compile("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");

    private AdapterApi() {}

    /** Whether {@code name} is a valid adapter name: 1 to 32 lower-case ASCII letters, digits and {@code -}, a letter first. */
    public static boolean isValidName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    /** Whether {@code version} is {@code MAJOR.MINOR}, each a whole number in decimal without leading zeros. */
    public static boolean isValidVersion(String version) {
        return version != null && MAJOR_MINOR.matcher(version).matches();
    }
}
