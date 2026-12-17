package io.github.artemdbondarenko.crawdad.service.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.AdapterApi;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("ADAPTER-7")
class ContractVersionTest {

    @ParameterizedTest
    @CsvSource({
            "1.0, 1.0, true",
            "1.1, 1.0, true",
            "1.10, 1.9, true",
            "1.0, 1.1, false",
            "1.9, 1.10, false",
            "1.0, 0.3, false",
            "1.0, 2.0, false",
            "2.0, 1.0, false",
            "2.1, 1.0, false"})
    void theServiceTakesItsOwnMajorAndNoLaterMinor(String service, String adapter, boolean accepted) {
        assertThat(ContractVersion.parse(service).accepts(ContractVersion.parse(adapter))).isEqualTo(accepted);
    }

    @Test
    void versionsAreOrderedAsNumbers() {
        assertThat(ContractVersion.parse("1.9")).isLessThan(ContractVersion.parse("1.10"));
        assertThat(ContractVersion.parse("1.10")).isLessThan(ContractVersion.parse("2.0"));
        assertThat(ContractVersion.parse("1.0")).isEqualByComparingTo(ContractVersion.parse("1.0"));
    }

    @Test
    void theServiceImplementsTheVersionOfTheAdapterApi() {
        assertThat(ContractVersion.OWN).hasToString(AdapterApi.VERSION);
    }

    @Test
    void anotherFormIsRefused() {
        assertThatThrownBy(() -> ContractVersion.parse("1")).isInstanceOf(IllegalArgumentException.class);
    }
}
