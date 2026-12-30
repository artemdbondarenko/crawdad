package io.github.artemdbondarenko.crawdad.service.mode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NewChatModeTest {

    private static final Path WORK = Path.of("/no/work");
    private static final Instant AT = Instant.parse("2026-12-19T10:00:00Z");

    @TempDir
    Path temp;

    private DataDirectory directory;
    private Instant now = AT;

    @BeforeEach
    void makeDirectory() {
        directory = new DataDirectory(temp.resolve("data"), temp.resolve("run"));
    }

    private NewChatMode in(Path workdir, NewChatModeStore store) {
        ModePolicy policy = new ModePolicy(new FakeAgentAdapter().modes(), workdir, Path.of("/no/data"),
                Path.of("/no/home"));
        return new NewChatMode(policy, store, "fake", workdir, () -> now);
    }

    @Test
    @Tag("SES-27")
    @Tag("SES-34")
    void isTheSafeOneUntilTheOwnerSetsAnotherForThisFolder() throws IOException {
        NewChatMode mode = in(WORK, NewChatModeStore.in(directory));
        assertThat(mode.id()).isEqualTo("ask");
        assertThat(mode.set("ask", "d1")).isFalse();

        assertThat(mode.set("sandbox", "d1")).isTrue();

        NewChatModeStore read = NewChatModeStore.in(directory);
        assertThat(read.find("fake", WORK)).contains(new ChosenMode("sandbox", "d1", AT));
        assertThat(in(WORK, read).id()).isEqualTo("sandbox");
        assertThat(in(WORK, read).notInForce()).isEmpty();
        assertThat(in(Path.of("/no/other"), read).id()).isEqualTo("ask");
    }

    @Test
    @Tag("SES-31")
    @Tag("SES-32")
    void aModeThatIsNotAvailableIsTakenAsTheSafeOne() throws IOException {
        NewChatModeStore store = NewChatModeStore.inMemory();
        Path holdsHome = Path.of("/no");
        store.set("fake", holdsHome, new ChosenMode("sandbox", "d1", AT));

        NewChatMode mode = in(holdsHome, store);

        assertThat(mode.id()).isEqualTo("ask");
        assertThat(mode.notInForce()).contains("sandbox");
        assertThat(mode.available("sandbox")).isFalse();
        assertThat(mode.available("nothing")).isFalse();
        assertThat(mode.available("ask")).isTrue();
    }

    @Test
    @Tag("SES-35")
    void aResetTakesBackFreeModesOfEveryFolderAndAllModesOfOtherAdapters() throws IOException {
        NewChatModeStore store = NewChatModeStore.in(directory);
        Path other = Path.of("/no/other");
        Path gone = Path.of("/no/gone");
        Path safe = Path.of("/no/safe");
        store.set("fake", WORK, new ChosenMode("sandbox", "d1", AT));
        store.set("fake", other, new ChosenMode("sandbox", "d1", AT.minusSeconds(1)));
        store.set("fake", gone, new ChosenMode("a-mode-of-old", "d1", AT));
        store.set("fake", safe, new ChosenMode("ask", "d1", AT));
        store.set("codex", WORK, new ChosenMode("ask", "d1", AT));
        now = AT.plusSeconds(5);

        assertThat(in(WORK, store).reset(AT)).isEqualTo(4);

        ChosenMode reset = new ChosenMode("ask", null, now);
        NewChatModeStore read = NewChatModeStore.in(directory);
        assertThat(read.find("fake", WORK)).contains(reset);
        assertThat(read.find("fake", other)).contains(reset);
        assertThat(read.find("fake", gone)).contains(reset);
        assertThat(read.find("fake", safe)).contains(new ChosenMode("ask", "d1", AT));
        assertThat(read.find("codex", WORK)).isEmpty();
        assertThat(in(WORK, read).reset(AT)).isZero();
    }

    @Test
    @Tag("SES-50")
    void everyResetAndEveryRunHasAnIdOfItsOwn() throws IOException {
        NewChatModeStore store = NewChatModeStore.inMemory();
        NewChatMode mode = in(WORK, store);
        String first = mode.resetId();
        mode.set("sandbox", "d1");
        assertThat(mode.resetId()).isEqualTo(first);

        mode.reset(AT);
        String second = mode.resetId();
        // Also with nothing left to reset.
        mode.reset(AT);

        assertThat(List.of(first, second, mode.resetId(), in(WORK, store).resetId())).doesNotHaveDuplicates();
    }

    @Test
    @Tag("SES-35")
    void aModeSetAfterTheRevocationStays() throws IOException {
        NewChatModeStore store = NewChatModeStore.inMemory();
        store.set("fake", WORK, new ChosenMode("sandbox", "d1", AT.plusSeconds(1)));
        store.set("codex", WORK, new ChosenMode("auto", "d1", AT.plusSeconds(1)));

        assertThat(in(WORK, store).reset(AT)).isZero();

        assertThat(in(WORK, store).id()).isEqualTo("sandbox");
        assertThat(store.find("codex", WORK)).isPresent();
    }

    @Test
    @Tag("SES-34")
    @Tag("SES-35")
    void aResetThatCannotBeSavedHoldsInThisRunAndIsDoneAtTheNextStart() throws IOException {
        NewChatMode mode = in(WORK, NewChatModeStore.in(directory));
        mode.set("sandbox", "d1");
        Path moved = temp.resolve("moved");
        Files.move(directory.data(), moved);

        assertThat(mode.reset(AT)).isEqualTo(1);
        assertThat(mode.id()).isEqualTo("ask");
        assertThatThrownBy(() -> mode.set("sandbox", "d1")).isInstanceOf(IOException.class);
        assertThat(mode.id()).isEqualTo("ask");

        Files.move(moved, directory.data());
        NewChatMode next = in(WORK, NewChatModeStore.in(directory));
        assertThat(next.id()).isEqualTo("sandbox");
        assertThat(next.reset(AT)).isEqualTo(1);
        assertThat(in(WORK, NewChatModeStore.in(directory)).id()).isEqualTo("ask");
    }

    @Test
    @Tag("SES-35")
    @Tag("ADAPTER-38")
    void theOneModeOfAnAdapterThatReportsNoneStays() {
        ModePolicy policy = new ModePolicy(List.of(Mode.AS_SET_UP), WORK, Path.of("/no/data"), Path.of("/no/home"));
        NewChatMode mode = new NewChatMode(policy, NewChatModeStore.inMemory(), "codex", WORK, () -> now);

        assertThat(mode.reset(AT)).isZero();
        assertThat(mode.id()).isEqualTo(Mode.AS_SET_UP.id());
    }
}
