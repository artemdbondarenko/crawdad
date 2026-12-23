package io.github.artemdbondarenko.crawdad.service.trust;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Which error a client gets when the configuration cannot be listed or shown. */
class UnusableConfigurationExceptionTest {

    @Test
    @Tag("MSG-10")
    @Tag("LANG-13")
    void theWordsOfTheAdapterHaveACodeOfTheirOwn() {
        assertThat(errorOf(new RepositoryConfigurationException("FAKE.md cannot be read")))
                .isEqualTo(new ProtocolMessage.Error(null, ErrorCode.ADAPTER_MESSAGE, "FAKE.md cannot be read"));
    }

    @Test
    @Tag("MSG-10")
    void anAdapterThatGivesNoReasonHasNoWordsToShow() {
        for (String nothing : new String[] {null, "", " "}) {
            assertThat(errorOf(new RepositoryConfigurationException(nothing)).code())
                    .isEqualTo(ErrorCode.CONFIGURATION_UNLISTED);
        }
    }

    @Test
    @Tag("MSG-10")
    void whatTheServiceFoundKeepsItsCode() {
        assertThat(errorOf(new UnusableConfigurationException(ErrorCode.FOLDER_REPLACED, "Replaced", null)))
                .isEqualTo(new ProtocolMessage.Error(null, ErrorCode.FOLDER_REPLACED, "Replaced"));
        assertThat(errorOf(UnusableConfigurationException.itemTooLong("hook")).itemKind()).isEqualTo("hook");
    }

    private static ProtocolMessage.Error errorOf(RepositoryConfigurationException e) {
        return UnusableConfigurationException.errorOf(e);
    }
}
