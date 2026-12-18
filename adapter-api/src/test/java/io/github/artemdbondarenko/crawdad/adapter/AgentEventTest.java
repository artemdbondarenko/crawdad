package io.github.artemdbondarenko.crawdad.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ApprovalClosed;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ApprovalRequest;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ModeChanged;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.Option;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.Stopped;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolCall;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The events an adapter reports check what the service relies on: ids, a kind from the list, at least one option. */
class AgentEventTest {

    private static final Option ALLOW = new Option("allow", "Allow", OptionKind.ALLOW_ONCE);
    private static final Option DECLINE = new Option("decline", "Decline", OptionKind.REJECT_ONCE);

    @Test
    @Tag("MSG-15")
    void kindsAndStatusesHaveTheNamesOfTheProtocol() {
        assertThat(ToolKind.values()).extracting(ToolKind::wireName)
                .containsExactly("read", "edit", "delete", "move", "search", "execute", "think", "fetch", "other");
        assertThat(ToolStatus.values()).extracting(ToolStatus::wireName)
                .containsExactly("running", "done", "failed", "declined");
        assertThat(OptionKind.values()).extracting(OptionKind::wireName)
                .containsExactly("allow_once", "allow_always", "reject_once", "reject_always");
    }

    @Test
    @Tag("MSG-15")
    void aToolCallNeedsItsIdsKindAndStatus() {
        assertThatThrownBy(() -> new ToolCall("m1", "", ToolKind.EXECUTE, "ls", ToolStatus.RUNNING))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty toolId");
        assertThatThrownBy(() -> new ToolCall("", "t1", ToolKind.EXECUTE, "ls", ToolStatus.RUNNING))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty messageId");
        assertThatThrownBy(() -> new ToolCall("m1", "t1", null, "ls", ToolStatus.RUNNING))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing kind");
        assertThatThrownBy(() -> new ToolCall("m1", "t1", ToolKind.EXECUTE, null, ToolStatus.RUNNING))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing title");
        assertThatThrownBy(() -> new ToolCall("m1", "t1", ToolKind.EXECUTE, "ls", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing status");
    }

    @Test
    @Tag("MSG-15")
    void aToolCallMayHaveAnEmptyTitle() {
        assertThatCode(() -> new ToolCall("m1", "t1", ToolKind.EDIT, "", ToolStatus.DONE)).doesNotThrowAnyException();
    }

    @Test
    @Tag("ADAPTER-37")
    void anOptionMayMoveTheAgentToAMode() {
        assertThat(ALLOW.modeId()).isNull();
        assertThat(new Option("plan", "Go", OptionKind.ALLOW_ONCE, "sandbox").modeId()).isEqualTo("sandbox");
        assertThatThrownBy(() -> new Option("plan", "Go", OptionKind.ALLOW_ONCE, ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty modeId");
    }

    @Test
    @Tag("ADAPTER-37")
    void aChangeOfTheModeNamesItsRequestAndTheMode() {
        assertThat(new ModeChanged("m1", "r1", "sandbox").modeId()).isEqualTo("sandbox");
        assertThatThrownBy(() -> new ModeChanged("", "r1", "sandbox"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty messageId");
        assertThatThrownBy(() -> new ModeChanged("m1", null, "sandbox"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing requestId");
        assertThatThrownBy(() -> new ModeChanged("m1", "r1", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty modeId");
    }

    @Test
    @Tag("MSG-16")
    void aRequestNeedsAtLeastOneOption() {
        assertThatThrownBy(() -> request(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing options");
        assertThatThrownBy(() -> request(List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("No options");
    }

    @Test
    @Tag("MSG-16")
    void aRequestRefusesAMissingOptionAndTwoOptionsWithOneId() {
        List<Option> withNull = new ArrayList<>();
        withNull.add(ALLOW);
        withNull.add(null);

        assertThatThrownBy(() -> request(withNull))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing options");
        // The owner's answer names an option by its id, so two options with one id could not be told apart.
        assertThatThrownBy(() -> request(List.of(ALLOW, new Option("allow", "Allow again", OptionKind.ALLOW_ALWAYS))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Two options with the id allow");
    }

    @Test
    @Tag("MSG-16")
    void aRequestKeepsItsOptionsInOrderAndUnchangeable() {
        List<Option> options = new ArrayList<>(List.of(DECLINE, ALLOW));
        ApprovalRequest request = request(options);
        options.clear();

        assertThat(request.options()).containsExactly(DECLINE, ALLOW);
        assertThatThrownBy(() -> request.options().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @Tag("MSG-16")
    void aRequestNeedsItsIdsAndMayHaveNoTool() {
        assertThatThrownBy(() -> new ApprovalRequest("m1", "", "t1", ToolKind.EXECUTE, "Run", "", List.of(ALLOW)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty requestId");
        assertThatThrownBy(() -> new ApprovalRequest("m1", "r1", "", ToolKind.EXECUTE, "Run", "", List.of(ALLOW)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty toolId");
        assertThatThrownBy(() -> new ApprovalRequest("m1", "r1", null, ToolKind.OTHER, "Run", null, List.of(ALLOW)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing details");
        assertThatCode(() -> new ApprovalRequest("m1", "r1", null, ToolKind.OTHER, "", "", List.of(ALLOW)))
                .doesNotThrowAnyException();
    }

    @Test
    @Tag("MSG-16")
    void anOptionNeedsAnIdALabelAndAKind() {
        assertThatThrownBy(() -> new Option("", "Allow", OptionKind.ALLOW_ONCE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty id");
        assertThatThrownBy(() -> new Option("allow", "", OptionKind.ALLOW_ONCE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty label");
        assertThatThrownBy(() -> new Option("allow", "Allow", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing kind");
    }

    @Test
    @Tag("MSG-18")
    void stoppedAndClosedNeedTheirIds() {
        assertThatThrownBy(() -> new Stopped(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing messageId");
        assertThatThrownBy(() -> new ApprovalClosed("m1", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty requestId");
        assertThat(new Stopped("m1").messageId()).isEqualTo("m1");
        assertThat(new ApprovalClosed("m1", "r1").requestId()).isEqualTo("r1");
    }

    private static ApprovalRequest request(List<Option> options) {
        return new ApprovalRequest("m1", "r1", "t1", ToolKind.EXECUTE, "Run ls", "ls -la", options);
    }
}
