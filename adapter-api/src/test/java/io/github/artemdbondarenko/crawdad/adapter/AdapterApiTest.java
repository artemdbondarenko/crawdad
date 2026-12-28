package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("ADAPTER-8")
class AdapterApiTest {

    @Test
    void belongsToContractOneZero() {
        assertThat(AdapterApi.VERSION).isEqualTo("1.0");
        assertThat(AdapterApi.isValidVersion(AdapterApi.VERSION)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"fake", "echo", "a", "my-agent-2", "abcdefghijklmnopqrstuvwxyz012345"})
    void takesValidNames(String name) {
        assertThat(AdapterApi.isValidName(name)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Echo", "2echo", "-echo", "echo_1", "echo agent", "abcdefghijklmnopqrstuvwxyz0123456", "écho"})
    void refusesInvalidNames(String name) {
        assertThat(AdapterApi.isValidName(name)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.3", "1.0", "1.10", "42.0", "999999999.999999999"})
    void takesMajorAndMinor(String version) {
        assertThat(AdapterApi.isValidVersion(version)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "1", "1.", ".0", "1.0.0", "01.0", "1.00", "-1.0", " 1.0", "1.0\n", "1,0", "v1.0",
            "1234567890.0", "1.1234567890", "١.٠"})
    void refusesOtherVersions(String version) {
        assertThat(AdapterApi.isValidVersion(version)).isFalse();
    }

    @Test
    @Tag("ADAPTER-45")
    void aContextGivesNoPlacesOfDeviceKeysByDefault() {
        AdapterContext context = () -> Path.of("/work");

        assertThat(context.protectedPaths()).isEmpty();
    }

    @Test
    @Tag("ADAPTER-55")
    void aContextOfATestGivesNoRuntimeDirectory() {
        AdapterContext context = () -> Path.of("/work");

        assertThatThrownBy(context::runtimeDirectory).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void eventsKeepTheirMessageId() {
        assertThat(new AgentEvent.Start("m").messageId()).isEqualTo("m");
        assertThat(new AgentEvent.Delta("m", "text").text()).isEqualTo("text");
        assertThat(new AgentEvent.End("m").messageId()).isEqualTo("m");
    }
}
