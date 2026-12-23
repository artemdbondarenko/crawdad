package io.github.artemdbondarenko.crawdad.service.trust;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TrustItem;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrust.Given;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Trust in a real folder, as the fake agent reads it. */
class FolderTrustTest {

    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");

    /** What happens in the middle of a listing, or instead of it. */
    private interface Interruption {
        void run() throws RepositoryConfigurationException, IOException;
    }

    @TempDir
    Path temp;

    private Path folder;
    private DataDirectory directory;
    private FolderTrustStore store;
    private FolderTrust trust;
    private Interruption interruption = () -> {};
    private final List<String> revoked = new ArrayList<>();

    @BeforeEach
    void makeFolder() throws IOException {
        folder = Files.createDirectory(temp.resolve("project"));
        directory = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
        store = FolderTrustStore.in(directory, Optional.empty());
        trust = trustOf("fake", folder);
    }

    @Test
    @Tag("TRUST-1")
    void aFolderIsNotTrustedUntilTheOwnerSaysSoAlsoWhenItHasNothingToList() throws Exception {
        assertThat(trust.check()).isFalse();
        assertThat(trust.ask().page(null).items()).isEmpty();

        assertThat(give()).isEqualTo(Given.TRUSTED);

        assertThat(trust.check()).isTrue();
        assertThat(trustOf("codex", folder).check()).isFalse();
        assertThat(trustOf("fake", temp).check()).isFalse();
    }

    @Test
    @Tag("TRUST-9")
    void trustSurvivesARestart() throws Exception {
        write("FAKE.md", "Be brief.");
        give();

        store = FolderTrustStore.in(directory, Optional.empty());

        assertThat(trustOf("fake", folder).check()).isTrue();
    }

    @Test
    @Tag("TRUST-3")
    void aNewAChangedAndAMissingItemTakeTheTrustBackForGood() throws Exception {
        write("fake-hooks.txt", "lint: ./lint.sh");
        for (String changed : List.of("lint: ./lint.sh\nformat: ./format.sh", "lint: ./other.sh", "")) {
            assertThat(give()).isEqualTo(Given.TRUSTED);
            assertThat(trust.check()).isTrue();

            write("fake-hooks.txt", changed);
            assertThat(trust.check()).isFalse();

            // The change is undone: the folder stays untrusted, also after a restart.
            write("fake-hooks.txt", "lint: ./lint.sh");
            assertThat(trust.check()).isFalse();
            store = FolderTrustStore.in(directory, Optional.empty());
            trust = trustOf("fake", folder);
            assertThat(trust.check()).isFalse();
        }
    }

    @Test
    @Tag("TRUST-3")
    @Tag("TRUST-7")
    void anotherFolderAtTheSamePathIsNotTrustedAndEverythingInItIsNew() throws Exception {
        write("FAKE.md", "Be brief.");
        give();
        Path old = Files.move(folder, temp.resolve("old"));
        Files.createDirectory(folder);
        write("FAKE.md", "Be brief.");

        assertThat(trust.check()).isFalse();
        FolderTrustPage page = trust.ask().page(null);
        assertThat(page.items()).extracting(TrustItem::change).containsExactly("new");
        assertThat(page.unchanged()).isZero();
        assertThat(give()).isEqualTo(Given.TRUSTED);
        assertThat(old).exists();
        assertThat(trust.check()).isTrue();
    }

    @Test
    @Tag("TRUST-3")
    @Tag("TRUST-6")
    void aConfigurationThatCannotBeListedTakesTheTrustBackAndSaysWhy() throws Exception {
        give();
        interruption = () -> {
            throw new RepositoryConfigurationException("FAKE.md cannot be read");
        };

        assertThat(trust.check()).isFalse();
        assertThatThrownBy(trust::ask).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("FAKE.md cannot be read");
        assertThatThrownBy(() -> give("fake", folder.toString(), "f", "d1"))
                .isInstanceOf(RepositoryConfigurationException.class);

        interruption = () -> {};
        assertThat(trust.check()).isFalse();
    }

    @Test
    @Tag("TRUST-3")
    void anAdapterThatFailsAndAFolderThatIsGoneCannotBeListed() throws Exception {
        give();
        interruption = () -> {
            throw new IllegalStateException("broken");
        };
        assertThat(trust.check()).isFalse();
        assertThatThrownBy(trust::ask).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("The agent adapter failed to list what its agent reads")
                .satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.CONFIGURATION_UNLISTED));

        interruption = () -> {};
        Files.delete(folder);
        assertThatThrownBy(trust::ask).isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("The working folder cannot be read")
                .satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.FOLDER_UNREADABLE));
    }

    @Test
    @Tag("TRUST-3")
    void aFolderReplacedWhileItIsReadIsNotTrusted() throws Exception {
        String fingerprint = trust.ask().page(null).fingerprint();
        interruption = () -> {
            Files.move(folder, temp.resolve("old"));
            Files.createDirectory(folder);
        };

        assertThatThrownBy(() -> give("fake", folder.toString(), fingerprint, "d1"))
                .isInstanceOf(RepositoryConfigurationException.class)
                .hasMessage("The working folder was replaced while it was read")
                .satisfies(e -> assertThat(codeOf(e)).isEqualTo(ErrorCode.FOLDER_REPLACED));
        interruption = () -> {};
        assertThat(trust.check()).isFalse();
    }

    @Test
    @Tag("TRUST-7")
    void theQuestionShowsWhatChangedSinceTheOwnerTrustedTheFolder() throws Exception {
        write("fake-hooks.txt", "lint: ./lint.sh");
        write("FAKE.md", "Be brief.\n");
        give();
        write("fake-hooks.txt", "lint: ./lint.sh\nformat: ./format.sh");
        write("FAKE.md", "Be brief.\nBe kind.\n");
        trust.check();

        FolderTrustPage page = trust.ask().page(null);

        assertThat(page.adapter()).isEqualTo("fake");
        assertThat(page.folder()).isEqualTo(folder.toString());
        assertThat(page.unchanged()).isEqualTo(1);
        assertThat(page.items()).containsExactly(
                new TrustItem("fake-hooks.txt", "hook", "format", "new", null, true, null),
                new TrustItem("FAKE.md", "instructions", null, "changed", null, true, "+Be kind."));
    }

    @Test
    @Tag("TRUST-8")
    void onlyWhatTheOwnerWasShownIsTrusted() throws Exception {
        String shown = trust.ask().page(null).fingerprint();

        assertThat(give("codex", folder.toString(), shown, "d1")).isEqualTo(Given.OUT_OF_DATE);
        assertThat(give("fake", temp.toString(), shown, "d1")).isEqualTo(Given.OUT_OF_DATE);
        assertThat(give("fake", folder.toString(), "0000", "d1")).isEqualTo(Given.OUT_OF_DATE);
        write("FAKE.md", "Be brief.");
        assertThat(give("fake", folder.toString(), shown, "d1")).isEqualTo(Given.OUT_OF_DATE);

        assertThat(trust.check()).isFalse();
        assertThat(store.find("fake", folder.toString())).isEmpty();
    }

    @Test
    @Tag("TRUST-8")
    void trustingATrustedFolderChangesNothing() throws Exception {
        give();

        assertThat(give("fake", folder.toString(), trust.ask().page(null).fingerprint(), "d2"))
                .isEqualTo(Given.ALREADY_TRUSTED);

        TrustedFolder kept = store.find("fake", folder.toString()).orElseThrow();
        assertThat(kept.device()).isEqualTo("d1");
        assertThat(kept.at()).isEqualTo(AT);
    }

    @Test
    @Tag("TRUST-8")
    void aChangeThatNoCheckHasSeenYetCanBeTrustedAtOnce() throws Exception {
        give();
        write("FAKE.md", "Be brief.");

        assertThat(give()).isEqualTo(Given.TRUSTED);
        assertThat(trust.check()).isTrue();
    }

    @Test
    @Tag("TRUST-10")
    void trustTakenBackDuringAListingStaysTakenBack() throws Exception {
        String fingerprint = trust.ask().page(null).fingerprint();
        interruption = store::takeBackAll;

        assertThat(give("fake", folder.toString(), fingerprint, "d1")).isEqualTo(Given.OUT_OF_DATE);
        interruption = () -> {};
        assertThat(trust.check()).isFalse();

        give();
        interruption = store::takeBackAll;
        assertThat(trust.check()).isFalse();
        interruption = () -> {};
        assertThat(trust.check()).isFalse();
    }

    @Test
    @Tag("TRUST-8")
    @Tag("TRUST-10")
    void aRevokedDeviceCannotTrustTheFolder() throws Exception {
        revoked.add("d1");

        assertThat(give()).isEqualTo(Given.UNPAIRED);

        assertThat(trust.check()).isFalse();
        assertThat(store.find("fake", folder.toString())).isEmpty();
    }

    @Test
    @Tag("TRUST-11")
    @Tag("LOG-2")
    void theLogSaysWhatBecameOfTheTrustWithoutNamingAnItem() throws Exception {
        write("fake-hooks.txt", "secret-hook: ./secret.sh");
        Logger log = Logger.getLogger(FolderTrust.class.getName());
        List<String> lines = new ArrayList<>();
        Handler collect = new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(record.getLevel() + " " + new SimpleFormatter().formatMessage(record));
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        log.addHandler(collect);
        try {
            give();
            String first = trust.ask().page(null).fingerprint();
            write("FAKE.md", "secret text");
            trust.check();
            trust.check();
            String second = trust.ask().page(null).fingerprint();
            give();
            Files.move(folder, temp.resolve("old"));
            Files.createDirectory(folder);
            trust.check();
            String empty = trust.ask().page(null).fingerprint();
            give();
            interruption = () -> {
                throw new RepositoryConfigurationException("secret.txt cannot be read");
            };
            trust.check();
            interruption = () -> {};
            give();
            trust.takeBackAll();
            trust.takeBackAll();

            String given = "INFO The owner trusts the folder " + folder + " with the adapter fake on laptop: ";
            String lost = "INFO The folder " + folder + " is no longer trusted with the adapter fake: ";
            assertThat(lines).containsExactly(
                    given + "1 items, fingerprint " + first,
                    lost + "what the agent reads there has changed, 2 items, fingerprint " + second,
                    given + "2 items, fingerprint " + second,
                    lost + "it is another folder, 0 items, fingerprint " + empty,
                    given + "0 items, fingerprint " + empty,
                    lost + "what the agent reads there cannot be listed",
                    given + "0 items, fingerprint " + empty,
                    lost + "a device was revoked",
                    "INFO Trust was taken back after a device was revoked: 1 folders");
        } finally {
            log.removeHandler(collect);
        }
    }

    private Given give() throws RepositoryConfigurationException, IOException {
        FolderTrustPage page = trust.ask().page(null);
        return give(page.adapter(), page.folder(), page.fingerprint(), "d1");
    }

    private Given give(String adapter, String shownFolder, String fingerprint, String device)
            throws RepositoryConfigurationException, IOException {
        return trust.give(new FolderTrustGive(adapter, shownFolder, fingerprint), new Device(device, "laptop", "hash",
                Listener.LOOPBACK, AT, null, null, null, null), id -> !revoked.contains(id));
    }

    private void write(String file, String text) throws IOException {
        Files.writeString(folder.resolve(file), text);
    }

    private FolderTrust trustOf(String adapter, Path workingDirectory) {
        AgentAdapter agent = new Interrupted(new FakeAgentAdapter(workingDirectory));
        return new FolderTrust(adapter, agent, workingDirectory, store, Clock.fixed(AT, ZoneOffset.UTC));
    }

    /** Lists what the fake agent does, after the interruption. */
    private final class Interrupted implements AgentAdapter {
        private final AgentAdapter agent;

        private Interrupted(AgentAdapter agent) {
            this.agent = agent;
        }

        @Override
        public List<ConfigurationItem> repositoryConfiguration() throws RepositoryConfigurationException {
            try {
                interruption.run();
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return agent.repositoryConfiguration();
        }

        @Override
        public SessionStart startSession(String modeId) {
            return agent.startSession(modeId);
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            agent.sendMessage(sessionId, text, modeId, listener);
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            agent.answer(sessionId, requestId, optionId);
        }

        @Override
        public boolean canStop() {
            return agent.canStop();
        }

        @Override
        public void stop(String sessionId) {
            agent.stop(sessionId);
        }

        @Override
        public void endSession(String sessionId) {
            agent.endSession(sessionId);
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return agent.executesRepositoryConfiguration();
        }
    }

    private static ErrorCode codeOf(Throwable e) {
        return UnusableConfigurationException.errorOf((RepositoryConfigurationException) e).code();
    }
}
