package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Kind;
import io.github.artemdbondarenko.crawdad.adapter.ConfigurationItem.Link;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigurationItemTest {

    /** The SHA-256 of "abc", from FIPS 180-2. */
    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    @Tag("ADAPTER-42")
    void aFingerprintIsTheSha256OfTheContent() {
        assertThat(ConfigurationItem.fingerprintOf("abc".getBytes(StandardCharsets.US_ASCII))).isEqualTo(ABC);
        assertThat(item("a", Kind.HOOK, "lint", ABC, null).fingerprint()).isEqualTo(ABC);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "abc", "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad0"})
    @Tag("ADAPTER-42")
    void anItemNeedsAFingerprint(String fingerprint) {
        assertThatThrownBy(() -> item("a", Kind.HOOK, "lint", fingerprint, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An item needs a fingerprint: a SHA-256 in lower-case hex");
    }

    @Test
    @Tag("ADAPTER-41")
    void anItemNeedsAPathAndAKindAndMayBeAWholeFile() {
        assertThat(item("a", Kind.SETTINGS, null, ABC, null).name()).isNull();
        assertThatThrownBy(() -> item(null, Kind.HOOK, null, ABC, null)).hasMessage("An item needs a path");
        assertThatThrownBy(() -> item("", Kind.HOOK, null, ABC, null)).hasMessage("An item needs a path");
        assertThatThrownBy(() -> item("a", null, null, ABC, null)).hasMessage("An item needs a kind");
        assertThatThrownBy(() -> item("a", Kind.HOOK, "", ABC, null)).hasMessage("The name of an item cannot be empty");
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = "INSTRUCTIONS", mode = EnumSource.Mode.EXCLUDE)
    @Tag("ADAPTER-44")
    void onlyInstructionsCarryTheirText(Kind kind) {
        assertThat(item("a", Kind.INSTRUCTIONS, null, ABC, "Be brief.").text()).isEqualTo("Be brief.");
        assertThatThrownBy(() -> item("a", kind, null, ABC, "Be brief."))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only instructions carry their text");
    }

    @Test
    @Tag("ADAPTER-44")
    @Tag("TRUST-11")
    void theTextFormSaysNothingOfWhatIsInTheRepository() {
        ConfigurationItem item =
                new ConfigurationItem("AGENTS.md", Kind.INSTRUCTIONS, "main", ABC, Link.OUTSIDE, true, "Be brief.");

        assertThat(item).hasToString("ConfigurationItem[kind=INSTRUCTIONS, link=OUTSIDE, checked=true]");
    }

    @Test
    @Tag("ADAPTER-43")
    void theReasonForNoListKeepsItsCause() {
        IllegalStateException cause = new IllegalStateException("io");

        assertThat(new RepositoryConfigurationException("a cannot be read", cause))
                .hasMessage("a cannot be read").hasCause(cause);
    }

    private static ConfigurationItem item(String path, Kind kind, String name, String fingerprint, String text) {
        return new ConfigurationItem(path, kind, name, fingerprint, null, true, text);
    }
}
