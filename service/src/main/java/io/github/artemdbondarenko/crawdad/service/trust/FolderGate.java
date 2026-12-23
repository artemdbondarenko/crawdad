package io.github.artemdbondarenko.crawdad.service.trust;

import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The trust in the working folder as the connections see it: every change is told to all of them, in order
 * ({@code TRUST-5}, {@code TRUST-8}). A listing that takes long holds up neither a new connection that waits for
 * nothing else nor a revocation.
 */
public final class FolderGate {

    private static final Logger LOG = System.getLogger(FolderGate.class.getName());

    private final FolderTrust trust;
    private final Predicate<String> paired;
    private final Consumer<Boolean> tellAll;
    /** Held while telling and while {@link #told} changes, never while listing. */
    private final Object telling = new Object();
    private volatile boolean told;

    /**
     * {@code paired} tells whether the device with an id is still paired; {@code tellAll} tells every connection that
     * the folder became trusted or untrusted. It must not wait, nor call this gate.
     */
    public FolderGate(FolderTrust trust, Predicate<String> paired, Consumer<Boolean> tellAll) {
        this.trust = trust;
        this.paired = paired;
        this.tellAll = tellAll;
        this.told = trust.trusted();
    }

    /** Looks whether the folder is still as the owner trusted it ({@code TRUST-3}); everyone knows on return. */
    public void check() {
        trust.check();
        tell();
    }

    /** What everyone was told last; waits for nothing. */
    public boolean trusted() {
        return told;
    }

    /** Gives {@code newcomer} what the others were told last; every later change reaches it as one of them. */
    public void greet(Consumer<Boolean> newcomer) {
        synchronized (telling) {
            newcomer.accept(told);
        }
    }

    /** What the owner is asked to trust, listed anew ({@code TRUST-6}). */
    public TrustQuestion ask() throws RepositoryConfigurationException {
        return trust.ask();
    }

    /**
     * The owner trusts what {@code device} showed ({@code TRUST-8}); returns the error that says why the
     * folder is not trusted, if so.
     */
    public Optional<ProtocolMessage.Error> give(FolderTrustGive shown, Device device) {
        try {
            return switch (trust.give(shown, device, paired)) {
                case TRUSTED, ALREADY_TRUSTED -> Optional.empty();
                case OUT_OF_DATE -> error(ErrorCode.FOLDER_CHANGED,
                        "What the agent reads in the folder has changed; look at it again");
                case UNPAIRED -> error(ErrorCode.DEVICE_UNPAIRED, "The device is not paired any more");
            };
        } catch (RepositoryConfigurationException e) {
            return Optional.of(UnusableConfigurationException.errorOf(e));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "The trust in the folder cannot be saved: " + LogText.cause(e));
            return error(ErrorCode.TRUST_NOT_SAVED, "The trust in the folder could not be saved");
        } finally {
            tell();
        }
    }

    private static Optional<ProtocolMessage.Error> error(ErrorCode code, String message) {
        return Optional.of(new ProtocolMessage.Error(null, code, message));
    }

    /** Takes back all trust, because a device was revoked ({@code TRUST-10}); waits for no listing. */
    public void takeBackAll() {
        trust.takeBackAll();
        tell();
    }

    private void tell() {
        synchronized (telling) {
            boolean trusted = trust.trusted();
            if (trusted != told) {
                told = trusted;
                tellAll.accept(trusted);
            }
        }
    }
}
