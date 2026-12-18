package io.github.artemdbondarenko.crawdad.service.mode;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Bound;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Decider;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Unasked;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy.Reason;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ModePolicyTest {

    private static final Mode SAFE = mode("ask", Set.of(Unasked.READ_COMMAND), Decider.OWNER, Bound.OS_SANDBOX, true);
    private static final Mode SANDBOX =
            mode("sandbox", Set.of(Unasked.CHANGE_COMMAND), Decider.OWNER, Bound.OS_SANDBOX, false);

    @TempDir
    Path temp;

    private Path home;
    private Path data;
    private Path project;

    @BeforeEach
    void makeFolders() throws IOException {
        home = Files.createDirectories(temp.resolve("home/owner"));
        data = Files.createDirectories(home.resolve(".local/share/crawdad"));
        project = Files.createDirectories(home.resolve("src/project"));
    }

    @Test
    @Tag("SES-31")
    void aProjectOfTheOwnerLeavesAModeInASandboxAvailable() {
        ModePolicy policy = policy(project, SAFE, SANDBOX);

        assertThat(policy.unavailable(SAFE)).isEmpty();
        assertThat(policy.unavailable(SANDBOX)).isEmpty();
    }

    @Test
    @Tag("SES-31")
    void theModesOfTheFakeAgentAreAvailableInAProject() {
        List<Mode> modes = Mode.checked(new FakeAgentAdapter().modes());
        ModePolicy policy = new ModePolicy(modes, project, data, home);

        assertThat(modes).allMatch(mode -> policy.unavailable(mode).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"home/owner/.local/share/crawdad, DATA_DIRECTORY", "home/owner/.local, DATA_DIRECTORY",
        "home/owner, DATA_DIRECTORY", "home, DATA_DIRECTORY"})
    @Tag("SES-31")
    void aFolderThatHoldsTheDataDirectoryLeavesOnlyTheSafeMode(String folder, Reason reason) {
        ModePolicy policy = policy(temp.resolve(folder), SAFE, SANDBOX);

        assertThat(policy.unavailable(SAFE)).isEmpty();
        assertThat(policy.unavailable(SANDBOX)).contains(reason);
    }

    @Test
    @Tag("SES-31")
    void theHomeFolderAndWhatHoldsItLeaveOnlyTheSafeMode() throws IOException {
        Path elsewhere = Files.createDirectory(temp.resolve("data"));
        for (Path folder : List.of(home, home.getParent())) {
            ModePolicy policy = new ModePolicy(List.of(SAFE, SANDBOX), folder, elsewhere, home);

            assertThat(policy.unavailable(SAFE)).isEmpty();
            assertThat(policy.unavailable(SANDBOX)).contains(Reason.HOME_FOLDER);
        }
    }

    @Test
    @Tag("SES-31")
    void linksToTheFoldersAreFollowed() throws IOException {
        Path link = Files.createSymbolicLink(temp.resolve("link"), home);
        Path elsewhere = Files.createDirectory(temp.resolve("data"));

        assertThat(new ModePolicy(List.of(SAFE, SANDBOX), home, elsewhere, link).unavailable(SANDBOX))
                .contains(Reason.HOME_FOLDER);
        assertThat(new ModePolicy(List.of(SAFE, SANDBOX), home.resolve("src"),
                Files.createSymbolicLink(temp.resolve("data-link"), project), home).unavailable(SANDBOX))
                .contains(Reason.DATA_DIRECTORY);
    }

    @Test
    @Tag("SES-31")
    void aFolderThatDoesNotExistIsComparedByItsName() {
        Path missing = temp.resolve("missing");

        assertThat(new ModePolicy(List.of(SAFE, SANDBOX), project, missing.resolve("../home/owner/src/project/data"),
                missing).unavailable(SANDBOX)).contains(Reason.DATA_DIRECTORY);
    }

    @Test
    @Tag("SES-31")
    void whileAPairingIsNotConfirmedOnlyTheseFreeModesAreAvailable() {
        for (Set<Unasked> unasked : List.of(Set.<Unasked>of(), EnumSet.of(Unasked.READ_COMMAND),
                EnumSet.of(Unasked.EDIT),
                EnumSet.of(Unasked.CHANGE_COMMAND), EnumSet.of(Unasked.OUTSIDE), EnumSet.allOf(Unasked.class))) {
            for (Decider decides : Decider.values()) {
                for (Bound bound : Bound.values()) {
                    Mode mode = mode("free", unasked, decides, bound, false);
                    boolean refused = mode.free() && (unasked.contains(Unasked.EDIT) || bound != Bound.OS_SANDBOX
                            && (unasked.contains(Unasked.CHANGE_COMMAND) || decides == Decider.MODEL));

                    assertThat(policy(project, SAFE, mode).unavailable(mode).orElse(null)).as(mode.toString())
                            .isEqualTo(refused ? Reason.PAIRING_UNCONFIRMED : null);
                    assertThat(new ModePolicy(List.of(SAFE, mode), project, data, home, true).unavailable(mode))
                            .isEmpty();
                }
            }
        }
    }

    @Test
    @Tag("SES-31")
    void aPropertyThatIsNotKnownCountsAsTheWorst() {
        Set<Unasked> reads = Set.of(Unasked.READ_COMMAND);
        Mode unasked = mode("free", null, Decider.OWNER, Bound.OS_SANDBOX, false);
        Mode decides = mode("free", reads, null, Bound.AGENT_RULES, false);
        Mode bound = mode("free", Set.of(Unasked.CHANGE_COMMAND), Decider.OWNER, null, false);

        for (Mode mode : List.of(unasked, decides, bound)) {
            assertThat(policy(project, SAFE, mode).unavailable(mode)).contains(Reason.PAIRING_UNCONFIRMED);
        }
    }

    @Test
    @Tag("SES-31")
    @Tag("ADAPTER-38")
    void theOneModeOfAnAdapterThatReportsNoneIsAlwaysAvailable() {
        ModePolicy policy = policy(home, Mode.checked(List.of()).toArray(Mode[]::new));

        assertThat(policy.unavailable(Mode.AS_SET_UP)).isEmpty();
        assertThat(policy.safe()).isEqualTo(Mode.AS_SET_UP);
        assertThat(policy.inForce(null)).isEqualTo(Mode.AS_SET_UP);
        assertThat(policy.inForce("default")).isEqualTo(Mode.AS_SET_UP);
    }

    @Test
    @Tag("SES-32")
    void aModeThatIsUnknownOrNotAvailableIsTakenAsTheSafeOne() {
        ModePolicy inProject = policy(project, SANDBOX, SAFE);
        assertThat(inProject.safe()).isEqualTo(SAFE);
        assertThat(inProject.inForce("sandbox")).isEqualTo(SANDBOX);
        assertThat(inProject.inForce("ask")).isEqualTo(SAFE);
        assertThat(inProject.inForce("gone")).isEqualTo(SAFE);
        assertThat(inProject.inForce(null)).isEqualTo(SAFE);

        assertThat(policy(home, SANDBOX, SAFE).inForce("sandbox")).isEqualTo(SAFE);
    }

    private ModePolicy policy(Path folder, Mode... modes) {
        return new ModePolicy(List.of(modes), folder, data, home);
    }

    private static Mode mode(String id, Set<Unasked> unasked, Decider decides, Bound bound, boolean safe) {
        return new Mode(id, id, "A mode.", unasked, decides, bound, safe);
    }
}
