package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.Mode.Bound;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Decider;
import io.github.artemdbondarenko.crawdad.adapter.Mode.Unasked;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What a mode is, and which lists of modes the service takes. */
class ModeTest {

    private static final Mode SAFE = mode("ask", true);

    @Test
    @Tag("ADAPTER-31")
    void aModeThatOnlyReadsAndAsksTheOwnerIsNotFree() {
        for (Bound bound : Bound.values()) {
            assertThat(mode(Set.of(), Decider.OWNER, bound).free()).isFalse();
            assertThat(mode(Set.of(Unasked.READ_COMMAND), Decider.OWNER, bound).free()).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(value = Unasked.class, names = "READ_COMMAND", mode = EnumSource.Mode.EXCLUDE)
    @Tag("ADAPTER-31")
    void anythingElseWithoutAskingMakesAModeFree(Unasked unasked) {
        assertThat(mode(Set.of(unasked), Decider.OWNER, Bound.OS_SANDBOX).free()).isTrue();
        assertThat(mode(EnumSet.of(Unasked.READ_COMMAND, unasked), Decider.OWNER, Bound.OS_SANDBOX).free()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = Decider.class, names = "OWNER", mode = EnumSource.Mode.EXCLUDE)
    @Tag("ADAPTER-31")
    void aModeInWhichTheOwnerDoesNotDecideIsFree(Decider decides) {
        assertThat(mode(Set.of(), decides, Bound.OS_SANDBOX).free()).isTrue();
    }

    @Test
    @Tag("ADAPTER-31")
    void aModeWithAPropertyThatIsNotKnownIsFree() {
        assertThat(mode(null, Decider.OWNER, Bound.OS_SANDBOX).free()).isTrue();
        assertThat(mode(Set.of(), Decider.OWNER, null).free()).isTrue();
    }

    @Test
    @Tag("ADAPTER-38")
    void anAdapterWithoutModesHasOneThatIsFreeAndNotKnown() {
        assertThat(Mode.checked(List.of())).containsExactly(Mode.AS_SET_UP);
        assertThat(Mode.AS_SET_UP.id()).isEqualTo("default");
        assertThat(Mode.AS_SET_UP.label()).isEqualTo("As the agent is set up");
        assertThat(Mode.AS_SET_UP.unasked()).isNull();
        assertThat(Mode.AS_SET_UP.decides()).isNull();
        assertThat(Mode.AS_SET_UP.boundedBy()).isNull();
        assertThat(Mode.AS_SET_UP.free()).isTrue();
        assertThat(Mode.AS_SET_UP.safe()).isFalse();
        assertThat(Mode.AS_SET_UP.hidesPaths()).isFalse();
    }

    @Test
    @Tag("ADAPTER-46")
    void aModeHidesThePlacesOnlyWhenItsAdapterSaysSo() {
        assertThat(mode("ask", true).hidesPaths()).isFalse();
        assertThat(mode("ask", true).withHidesPaths(true).hidesPaths()).isTrue();
        assertThat(Mode.checked(List.of(SAFE), true)).containsExactly(SAFE);
    }

    @Test
    @Tag("ADAPTER-46")
    void theOneModeOfAnAdapterWithoutModesHidesThePlacesWhenTheAdapterDoes() {
        List<Mode> hiding = Mode.checked(List.of(), true);

        assertThat(hiding).singleElement().satisfies(mode -> {
            assertThat(mode.hidesPaths()).isTrue();
            assertThat(mode.asSetUp()).isTrue();
        });
        assertThat(Mode.checked(List.of(), false)).containsExactly(Mode.AS_SET_UP);
        assertThat(SAFE.asSetUp()).isFalse();
    }

    @Test
    @Tag("ADAPTER-30")
    void aListKeepsItsOrderAndCannotChange() {
        List<Mode> reported = new ArrayList<>(List.of(mode("free", false), SAFE));
        List<Mode> checked = Mode.checked(reported);
        reported.clear();

        assertThat(checked).extracting(Mode::id).containsExactly("free", "ask");
        Set<Unasked> unasked = new HashSet<>(Set.of(Unasked.READ_COMMAND));
        Mode mode = mode(unasked, Decider.OWNER, Bound.NONE);
        unasked.add(Unasked.EDIT);
        assertThat(mode.unasked()).containsExactly(Unasked.READ_COMMAND);
        assertThatThrownBy(() -> mode.unasked().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @Tag("ADAPTER-30")
    void thereAreAtMostEightModes() {
        assertThat(Mode.checked(modes(8))).hasSize(8);
        assertRefused(modes(9), "there are 9 modes, more than 8");
        assertRefused(null, "there is no list of modes");
        assertRefused(Arrays.asList(SAFE, null), "a mode is missing");
    }

    @Test
    @Tag("ADAPTER-30")
    void anIdIsThereOnce() {
        assertRefused(List.of(SAFE, mode("ask", false)), "two modes have the id ask");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Ask", "1ask", "-ask", "a_b", "abcdefghijabcdefghijabcdefghijabc"})
    @Tag("ADAPTER-30")
    void anIdIsShortLowerCaseAscii(String id) {
        assertRefused(List.of(mode(id, true)), "the id of a mode is not valid: " + id);
        assertThat(Mode.checked(List.of(mode("a-2bcdefghijabcdefghijabcdefghij", true)))).hasSize(1);
    }

    @Test
    @Tag("ADAPTER-30")
    void theTextsHaveLimitsInCodePoints() {
        String astral = new String(Character.toChars(0x1F980));

        assertThat(Mode.checked(List.of(texts(astral.repeat(40), astral.repeat(1000))))).hasSize(1);
        assertRefused(List.of(texts("x".repeat(41), "d")), "the label of the mode ask has 41 characters, not 1 to 40");
        assertRefused(List.of(texts("", "d")), "the label of the mode ask has 0 characters, not 1 to 40");
        assertRefused(List.of(texts(null, "d")), "the label of the mode ask has 0 characters, not 1 to 40");
        assertRefused(List.of(texts("l", "x".repeat(1001))),
                "the description of the mode ask has 1001 characters, not 1 to 1000");
        assertRefused(List.of(texts("l", "")), "the description of the mode ask has 0 characters, not 1 to 1000");
    }

    @Test
    @Tag("ADAPTER-31")
    void exactlyOneModeIsSafeAndItIsNotFree() {
        assertRefused(List.of(mode("ask", false)), "0 modes are marked safe, not one");
        assertRefused(List.of(SAFE, mode("read", true)), "2 modes are marked safe, not one");
        assertRefused(List.of(new Mode("auto", "Auto", "d", Set.of(Unasked.EDIT), Decider.OWNER, Bound.NONE, true)),
                "the mode auto is marked safe, but it is free");
    }

    @Test
    @Tag("ADAPTER-30")
    void whatGoesUnaskedHasNoMissingValue() {
        Set<Unasked> withNull = new HashSet<>();
        withNull.add(null);

        assertRefused(List.of(SAFE, new Mode("odd", "Odd", "d", withNull, Decider.OWNER, Bound.NONE, false)),
                "what goes without asking in the mode odd has a missing value");
    }

    private static void assertRefused(List<Mode> modes, String why) {
        assertThatThrownBy(() -> Mode.checked(modes)).isInstanceOf(IllegalArgumentException.class).hasMessage(why);
    }

    /** {@code count} modes, the first of them safe. */
    private static List<Mode> modes(int count) {
        return IntStream.range(0, count).mapToObj(i -> mode("m" + i, i == 0)).toList();
    }

    private static Mode mode(String id, boolean safe) {
        return new Mode(id, "Label", "Description.", Set.of(Unasked.READ_COMMAND), Decider.OWNER, Bound.OS_SANDBOX, safe);
    }

    private static Mode mode(Set<Unasked> unasked, Decider decides, Bound boundedBy) {
        return new Mode("ask", "Label", "Description.", unasked, decides, boundedBy, false);
    }

    private static Mode texts(String label, String description) {
        return new Mode("ask", label, description, Set.of(), Decider.OWNER, Bound.OS_SANDBOX, true);
    }
}
