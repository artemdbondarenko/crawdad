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
import java.util.ArrayList;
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
        List<Mode> modes = Mode.checked(new FakeAgentAdapter().modes(), false);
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
    @Tag("ADAPTER-46")
    void aFreeModeThatDoesNotHideThePlacesOfDeviceKeysIsNotAvailable() {
        Mode open = SANDBOX.withHidesPaths(false);
        Mode openSafe = SAFE.withHidesPaths(false);

        ModePolicy policy = policy(project, openSafe, open);

        assertThat(policy.unavailable(open)).contains(Reason.KEYS_UNPROTECTED);
        assertThat(policy.unavailable(openSafe)).isEmpty();
        assertThat(policy.inForce("sandbox")).isEqualTo(openSafe);
        assertThat(policy(home, openSafe, open).unavailable(open)).contains(Reason.DATA_DIRECTORY);
    }

    @Test
    @Tag("SES-31")
    void outsideTheDataDirectoryAndTheHomeFolderEveryFreeModeIsAvailable() {
        List<Set<Unasked>> unaskedSets = new ArrayList<>(List.of(Set.<Unasked>of(), EnumSet.of(Unasked.READ_COMMAND),
                EnumSet.of(Unasked.EDIT), EnumSet.of(Unasked.CHANGE_COMMAND), EnumSet.of(Unasked.OUTSIDE),
                EnumSet.allOf(Unasked.class)));
        unaskedSets.add(null);
        List<Decider> deciders = new ArrayList<>(List.of(Decider.values()));
        deciders.add(null);
        List<Bound> bounds = new ArrayList<>(List.of(Bound.values()));
        bounds.add(null);
        for (Set<Unasked> unasked : unaskedSets) {
            for (Decider decides : deciders) {
                for (Bound bound : bounds) {
                    Mode mode = mode("free", unasked, decides, bound, false);

                    assertThat(policy(project, SAFE, mode).unavailable(mode)).as(String.valueOf(mode)).isEmpty();
                    assertThat(policy(project, SAFE, mode).inForce("free")).isEqualTo(mode);
                }
            }
        }
    }

    @Test
    @Tag("SES-31")
    void aModeThatEditsUnaskedIsStillClosedByTheDataDirectoryAndTheHomeFolder() {
        Mode edits = mode("free", EnumSet.allOf(Unasked.class), Decider.MODEL, Bound.AGENT_RULES, false);

        assertThat(new ModePolicy(List.of(SAFE, edits), project, project.resolve("data"), home).unavailable(edits))
                .contains(Reason.DATA_DIRECTORY);
        assertThat(new ModePolicy(List.of(SAFE, edits), home, temp.resolve("elsewhere"), home).unavailable(edits))
                .contains(Reason.HOME_FOLDER);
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
    @Tag("ADAPTER-46")
    void theOneModeOfAnAdapterThatHidesThePlacesHidesThem() {
        ModePolicy policy = policy(project, Mode.checked(List.of(), true).toArray(Mode[]::new));

        assertThat(policy.safe().hidesPaths()).isTrue();
        assertThat(policy.inForce("default").hidesPaths()).isTrue();
        assertThat(policy.unavailable(policy.safe())).isEmpty();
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

    /** A mode that hides the places of device keys, so that only the other reasons are left. */
    private static Mode mode(String id, Set<Unasked> unasked, Decider decides, Bound bound, boolean safe) {
        return new Mode(id, id, "A mode.", unasked, decides, bound, safe, true);
    }
}
