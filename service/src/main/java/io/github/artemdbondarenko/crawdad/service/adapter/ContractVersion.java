package io.github.artemdbondarenko.crawdad.service.adapter;

import io.github.artemdbondarenko.crawdad.adapter.AdapterApi;
import java.util.Comparator;

/** A version of the adapter contract ({@code specs/agent-adapters.md}, "Contract versions"). */
record ContractVersion(int major, int minor) implements Comparable<ContractVersion> {

    /** The version the service implements. */
    static final ContractVersion OWN = parse(AdapterApi.VERSION);

    private static final Comparator<ContractVersion> ORDER =
            Comparator.comparingInt(ContractVersion::major).thenComparingInt(ContractVersion::minor);

    /** Reads {@code MAJOR.MINOR}, a version {@link AdapterApi#isValidVersion} takes. */
    static ContractVersion parse(String version) {
        if (!AdapterApi.isValidVersion(version)) {
            throw new IllegalArgumentException("Not a version of the adapter contract: " + version);
        }
        int dot = version.indexOf('.');
        return new ContractVersion(Integer.parseInt(version.substring(0, dot)),
                Integer.parseInt(version.substring(dot + 1)));
    }

    /** Whether a service that implements this version runs an adapter built for {@code adapter} ({@code ADAPTER-7}). */
    boolean accepts(ContractVersion adapter) {
        return adapter.major == major && adapter.minor <= minor;
    }

    @Override
    public int compareTo(ContractVersion other) {
        return ORDER.compare(this, other);
    }

    @Override
    public String toString() {
        return major + "." + minor;
    }
}
