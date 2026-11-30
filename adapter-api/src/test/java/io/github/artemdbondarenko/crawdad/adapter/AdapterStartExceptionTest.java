package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("ADAPTER-13")
class AdapterStartExceptionTest {

    @Test
    void carriesTheLineForTheOwner() {
        AdapterStartException refusal = new AdapterStartException("Install the agent");

        assertThat(refusal).isInstanceOf(Exception.class).isNotInstanceOf(RuntimeException.class)
                .hasMessage("Install the agent").hasNoCause();
    }

    @Test
    void keepsItsCauseForTheAdapter() {
        IOException cause = new IOException("not found");

        assertThat(new AdapterStartException("Install the agent", cause)).hasMessage("Install the agent")
                .hasCause(cause);
    }
}
