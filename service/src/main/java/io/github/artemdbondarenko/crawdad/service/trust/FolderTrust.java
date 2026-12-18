package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.service.trust.TrustedFolder.Identity;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Whether the owner trusts the working folder of this run for its adapter ({@code specs/folder-trust.md}). Every
 * question lists the configuration anew. All methods hold the monitor, so they may wait for the adapter.
 */
public final class FolderTrust {

    /** What {@link #give} did. */
    public enum Given {
        /** The folder was not trusted and is now. */
        TRUSTED,
        /** The folder was trusted already; nothing changed. */
        ALREADY_TRUSTED,
        /** The adapter, the folder or the configuration is not what the owner was shown; nothing changed. */
        OUT_OF_DATE
    }

    /** The folder and its configuration, read together. */
    private record Current(Identity identity, Configuration configuration) {}

    private final String adapter;
    private final AgentAdapter agent;
    private final Path path;
    private final String folder;
    private final FolderTrustStore store;
    private final Clock clock;

    public FolderTrust(String adapter, AgentAdapter agent, Path workingDirectory, FolderTrustStore store, Clock clock) {
        this.adapter = adapter;
        this.agent = agent;
        this.path = workingDirectory;
        this.folder = workingDirectory.toString();
        this.store = store;
        this.clock = clock;
    }

    /**
     * Whether the folder is trusted and nothing changed since ({@code TRUST-3}). Once a check fails, the folder stays
     * untrusted until the owner trusts it again.
     */
    public synchronized boolean check() {
        TrustedFolder trusted = store.find(adapter, folder).orElse(null);
        if (trusted == null || !trusted.trusted()) {
            return false;
        }
        if (!isAsTrusted(trusted)) {
            store.distrust(trusted);
            return false;
        }
        // All trust may have been taken back while the adapter was listing.
        return store.find(adapter, folder).filter(trusted::equals).isPresent();
    }

    /**
     * What the owner is asked to trust now ({@code TRUST-6}).
     *
     * @throws RepositoryConfigurationException when the configuration cannot be listed or shown, with the reason
     */
    public synchronized TrustQuestion ask() throws RepositoryConfigurationException {
        Current current = read();
        // Of another folder at the same path the owner has trusted nothing.
        List<ConfigurationItem> before = store.find(adapter, folder)
                .filter(trusted -> trusted.identity().equals(current.identity()))
                .map(TrustedFolder::items)
                .orElse(List.of());
        return new TrustQuestion(adapter, folder, current.configuration().fingerprint(),
                ConfigurationDiff.between(new Configuration(before), current.configuration()));
    }

    /**
     * Trusts the folder when {@code shownAdapter}, {@code shownFolder} and {@code fingerprint}, which the owner was
     * shown, are the current ones ({@code TRUST-8}). {@code device} is the id of the device the answer came from.
     *
     * @throws RepositoryConfigurationException when the configuration cannot be listed; nothing is trusted
     * @throws IOException                      when the trust cannot be saved; nothing is trusted
     */
    public synchronized Given give(String shownAdapter, String shownFolder, String fingerprint, String device)
            throws RepositoryConfigurationException, IOException {
        int seen = store.takenBack();
        if (!adapter.equals(shownAdapter) || !folder.equals(shownFolder)) {
            return Given.OUT_OF_DATE;
        }
        Current current = read();
        if (!current.configuration().fingerprint().equals(fingerprint)) {
            return Given.OUT_OF_DATE;
        }
        Optional<TrustedFolder> before = store.find(adapter, folder);
        if (before.filter(trusted -> trusted.trusted() && isSame(trusted, current)).isPresent()) {
            return Given.ALREADY_TRUSTED;
        }
        TrustedFolder trusted = new TrustedFolder(adapter, folder, current.identity(), true,
                current.configuration().items(), device, Instant.now(clock));
        return store.trust(trusted, seen) ? Given.TRUSTED : Given.OUT_OF_DATE;
    }

    private boolean isAsTrusted(TrustedFolder trusted) {
        try {
            return isSame(trusted, read());
        } catch (RepositoryConfigurationException e) {
            // What cannot be listed cannot be compared.
            return false;
        }
    }

    private static boolean isSame(TrustedFolder trusted, Current current) {
        return trusted.identity().equals(current.identity())
                && ConfigurationDiff.between(new Configuration(trusted.items()), current.configuration()).isEmpty();
    }

    private Current read() throws RepositoryConfigurationException {
        try {
            Identity before = Identity.of(path);
            Configuration configuration = new Configuration(agent.repositoryConfiguration());
            if (!Identity.of(path).equals(before)) {
                throw new RepositoryConfigurationException("The working folder was replaced while it was read");
            }
            return new Current(before, configuration);
        } catch (IOException e) {
            throw new RepositoryConfigurationException("The working folder cannot be read", e);
        } catch (RuntimeException | LinkageError e) {
            throw new RepositoryConfigurationException("The agent adapter failed to list what its agent reads", e);
        }
    }
}
