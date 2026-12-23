package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.trust.TrustedFolder.Identity;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Whether the owner trusts the working folder of this run for its adapter ({@code specs/folder-trust.md}). Every
 * question lists the configuration anew. What lists holds the monitor, so it may wait for the adapter;
 * {@link #trusted} and {@link #takeBackAll} never do. The log gets no path, name or text of an item ({@code TRUST-11}).
 */
public final class FolderTrust {

    private static final Logger LOG = System.getLogger(FolderTrust.class.getName());

    /** What {@link #give} did. */
    public enum Given {
        /** The folder was not trusted and is now. */
        TRUSTED,
        /** The folder was trusted already; nothing changed. */
        ALREADY_TRUSTED,
        /** The adapter, the folder or the configuration is not what the owner was shown; nothing changed. */
        OUT_OF_DATE,
        /** The device was revoked; nothing changed. */
        UNPAIRED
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
        Optional<String> lost = whyLost(trusted);
        if (lost.isPresent()) {
            store.distrust(trusted);
            logLost(lost.get());
            return false;
        }
        // All trust may have been taken back while the adapter was listing.
        return store.find(adapter, folder).filter(trusted::equals).isPresent();
    }

    /** Whether the folder was trusted when last checked; lists nothing. */
    public boolean trusted() {
        return store.find(adapter, folder).filter(TrustedFolder::trusted).isPresent();
    }

    /** Takes back the trust in every folder, because a device was revoked ({@code TRUST-10}). */
    public void takeBackAll() {
        boolean was = trusted();
        int count = store.takeBackAll();
        if (was) {
            logLost("a device was revoked");
        }
        if (count > 0) {
            LOG.log(Level.INFO, "Trust was taken back after a device was revoked: {0} folders", String.valueOf(count));
        }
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
     * Trusts the folder when what the owner was {@code shown} is current ({@code TRUST-8}). {@code device} is the one
     * the answer came from; {@code paired} tells by its id whether it still is.
     *
     * @throws RepositoryConfigurationException when the configuration cannot be listed; nothing is trusted
     * @throws IOException                      when the trust cannot be saved; nothing is trusted
     */
    public synchronized Given give(FolderTrustGive shown, Device device, Predicate<String> paired)
            throws RepositoryConfigurationException, IOException {
        // Asked for after the count is read: a revocation from here on changes the count, and nothing is kept.
        int seen = store.takenBack();
        if (!paired.test(device.id())) {
            return Given.UNPAIRED;
        }
        if (!adapter.equals(shown.adapter()) || !folder.equals(shown.folder())) {
            return Given.OUT_OF_DATE;
        }
        Current current = read();
        String fingerprint = current.configuration().fingerprint();
        if (!fingerprint.equals(shown.fingerprint())) {
            return Given.OUT_OF_DATE;
        }
        Optional<TrustedFolder> before = store.find(adapter, folder);
        if (before.filter(trusted -> trusted.trusted() && isSame(trusted, current)).isPresent()) {
            return Given.ALREADY_TRUSTED;
        }
        TrustedFolder trusted = new TrustedFolder(adapter, folder, current.identity(), true,
                current.configuration().items(), device.id(), Instant.now(clock));
        if (!store.trust(trusted, seen)) {
            return Given.OUT_OF_DATE;
        }
        LOG.log(Level.INFO, "The owner trusts the folder {0} with the adapter {1} on {2}: {3}", LogText.safe(folder),
                LogText.safe(adapter), LogText.safe(device.name()), summary(current.configuration()));
        return Given.TRUSTED;
    }

    /** Why the folder is not the one the owner trusted any more, if so. */
    private Optional<String> whyLost(TrustedFolder trusted) {
        Current current;
        try {
            current = read();
        } catch (RepositoryConfigurationException e) {
            // What cannot be listed cannot be compared. The reason may name a file, so it is not told here.
            return Optional.of("what the agent reads there cannot be listed");
        }
        if (isSame(trusted, current)) {
            return Optional.empty();
        }
        return Optional.of((trusted.identity().equals(current.identity()) ? "what the agent reads there has changed, "
                : "it is another folder, ") + summary(current.configuration()));
    }

    private void logLost(String why) {
        LOG.log(Level.INFO, "The folder {0} is no longer trusted with the adapter {1}: {2}", LogText.safe(folder),
                LogText.safe(adapter), why);
    }

    private static String summary(Configuration configuration) {
        return configuration.items().size() + " items, fingerprint " + configuration.fingerprint();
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
                throw new UnusableConfigurationException(ErrorCode.FOLDER_REPLACED,
                        "The working folder was replaced while it was read", null);
            }
            return new Current(before, configuration);
        } catch (IOException e) {
            throw new UnusableConfigurationException(ErrorCode.FOLDER_UNREADABLE,
                    "The working folder cannot be read", e);
        } catch (RuntimeException | LinkageError e) {
            throw new UnusableConfigurationException(ErrorCode.CONFIGURATION_UNLISTED,
                    UnusableConfigurationException.UNLISTED, e);
        }
    }
}
