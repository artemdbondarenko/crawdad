package io.github.artemdbondarenko.crawdad.service.mode;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.mode.ChatMode.Outcome;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ChatModeTest {

    private static final List<Mode> MODES = new FakeAgentAdapter().modes();

    private Instant now = Instant.parse("2026-12-19T10:00:00Z");

    private ChatMode mode(String workdir) {
        return mode(workdir, "ask");
    }

    private ChatMode mode(String workdir, String start) {
        ModePolicy policy = new ModePolicy(MODES, Path.of(workdir), Path.of("/no/data"), Path.of("/no/home"));
        return new ChatMode(policy, start, () -> now);
    }

    @Test
    @Tag("SES-27")
    @Tag("SES-28")
    void startsSafeAndChangesOnlyToAModeThatIsThere() {
        ChatMode mode = mode("/no/work");
        assertThat(mode.id()).isEqualTo("ask");

        assertThat(mode.set("nothing")).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(mode.set("ask")).isEqualTo(Outcome.SAME);
        assertThat(mode.hasGrantsToDrop()).isFalse();
        assertThat(mode.set("sandbox")).isEqualTo(Outcome.CHANGED);
        assertThat(mode.id()).isEqualTo("sandbox");
    }

    @Test
    @Tag("SES-27")
    @Tag("SES-32")
    void startsInTheModeOfANewChatUnlessThatIsNotAvailable() {
        assertThat(mode("/no/work", "sandbox").id()).isEqualTo("sandbox");
        assertThat(mode("/no", "sandbox").id()).isEqualTo("ask");
    }

    @Test
    @Tag("SES-35")
    @Tag("SES-29")
    void aResetTakesAFreeModeBackPastTheLimitAndDropsTheGrants() {
        ChatMode mode = mode("/no/work");
        assertThat(mode.reset()).isFalse();
        assertThat(mode.hasGrantsToDrop()).isFalse();
        for (int change = 0; change < 5; change++) {
            mode.set(change % 2 == 0 ? "sandbox" : "ask");
        }
        mode.grantsDropped(mode.changes());

        assertThat(mode.reset()).isTrue();

        assertThat(mode.id()).isEqualTo("ask");
        assertThat(mode.hasGrantsToDrop()).isTrue();
        // The reset is not one of the owner's changes.
        assertThat(mode.set("sandbox")).isEqualTo(Outcome.CHANGED);
        assertThat(mode.reset()).isTrue();
    }

    @Test
    @Tag("SES-35")
    @Tag("ADAPTER-38")
    void theOneModeOfAnAdapterThatReportsNoneIsNotReset() {
        ModePolicy policy = new ModePolicy(List.of(Mode.AS_SET_UP), Path.of("/no/work"), Path.of("/no/data"),
                Path.of("/no/home"));
        ChatMode mode = new ChatMode(policy, null, () -> now);

        assertThat(mode.reset()).isFalse();
        assertThat(mode.id()).isEqualTo(Mode.AS_SET_UP.id());
    }

    @Test
    @Tag("SES-31")
    void refusesAFreeModeThatIsNotAvailableInTheFolder() {
        ChatMode mode = mode("/no");

        assertThat(mode.set("sandbox")).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(mode.id()).isEqualTo("ask");
    }

    @Test
    @Tag("SES-25")
    void refusesTheSeventhChangeWithinAMinute() {
        ChatMode mode = mode("/no/work");
        for (int change = 0; change < 6; change++) {
            assertThat(mode.set(change % 2 == 0 ? "sandbox" : "ask")).isEqualTo(Outcome.CHANGED);
        }

        now = now.plusSeconds(59);
        assertThat(mode.set("sandbox")).isEqualTo(Outcome.TOO_OFTEN);
        // Staying in the mode is not a change.
        assertThat(mode.set("ask")).isEqualTo(Outcome.SAME);

        now = now.plusSeconds(1);
        assertThat(mode.set("sandbox")).isEqualTo(Outcome.CHANGED);
    }

    @Test
    @Tag("SES-28")
    void aCheckChangesNothing() {
        ChatMode mode = mode("/no/work");

        assertThat(mode.check("sandbox")).isEqualTo(Outcome.CHANGED);
        assertThat(mode.id()).isEqualTo("ask");
        assertThat(mode.hasGrantsToDrop()).isFalse();
    }

    @Test
    @Tag("SES-29")
    void aChangeDuringTheDropLeavesGrantsToDrop() {
        ChatMode mode = mode("/no/work");
        mode.set("sandbox");
        int before = mode.changes();
        mode.set("ask");

        mode.grantsDropped(before);
        assertThat(mode.hasGrantsToDrop()).isTrue();

        mode.grantsDropped(mode.changes());
        assertThat(mode.hasGrantsToDrop()).isFalse();
    }
}
