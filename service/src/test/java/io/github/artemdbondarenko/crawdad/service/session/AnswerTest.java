package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Agent;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Approval;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.End;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Mode;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Tool;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("SES-16")
class AnswerTest {
    private static final Instant START = Instant.EPOCH;
    private static final Instant FINISH = START.plusSeconds(5);
    private static final Tool RUNNING = new Tool("m", "t", "read", "read", "running");
    private static final Tool DONE = new Tool("m", "t", "read", "read", "done");
    private static final Approval ASK = new Approval("m", "r", "t", "read", "read", "file", List.of(), null);
    private static final Mode MODE = new Mode("ask", TimelineEntry.ChangedBy.OWNER, "phone", START);

    @ParameterizedTest
    @EnumSource(End.class)
    @Tag("SES-17")
    void snapshotsKeepSegmentsAndUpdateActionsInPlace(End end) {
        Answer answer = new Answer(null, START, null, null);
        answer.started("m");
        answer.add("same");
        answer.add(RUNNING);
        answer.add("sa");
        var live = answer.entries(null, FINISH);
        answer.add(DONE);
        answer.add("me");
        answer.add(ASK, new Answer.OpenRequest("read", Map.of(), Map.of()));
        answer.add("a");
        answer.close("r", "yes");
        answer.add("b");
        answer.add(MODE);
        answer.add("last");

        assertThat(live).containsExactly(new Agent("m", "same", null, START), RUNNING,
                new Agent("m", "sa", null, START));
        Agent same = new Agent("m", "same", end, FINISH);
        assertThat(answer.entries(end, FINISH)).containsExactly(same, DONE, same, ASK.withOutcome("yes"),
                new Agent("m", "ab", end, FINISH), MODE, new Agent("m", "last", end, FINISH));
    }

    @Test
    @Tag("SES-10")
    void aDraftKeepsTheLastActionAfterTheText() {
        Agent start = new Agent("m", "", null, START);
        var parts = List.<TimelineEntry>of(start, start.withText("before"), RUNNING, start.withText("after"),
                DONE, start.withText("wards"), ASK);

        assertThat(Answer.interrupted(parts, FINISH)).containsExactly(
                new Agent("m", "before", End.INTERRUPTED, FINISH), DONE,
                new Agent("m", "afterwards", End.INTERRUPTED, FINISH), ASK.withOutcome("closed"));
    }

    @Test
    @Tag("SES-10")
    void replayingTheRecordedDraftMatchesTheLastSnapshot() throws Exception {
        List<TimelineEntry> parts = new ArrayList<>();
        Agent start = new Agent("m", "", null, START);
        TimelineStore.Draft draft = new TimelineStore.Draft() {
            @Override
            public void keep(TimelineEntry entry) {
                parts.add(entry);
            }

            @Override
            public void keep(String text) {
                parts.add(start.withText(text));
            }

            @Override
            public void delete() {
                parts.clear();
            }
        };
        Answer answer = new Answer(null, START, draft, error -> { throw new AssertionError(error); });
        answer.started("m");
        answer.add("before");
        answer.add(RUNNING);
        answer.add(ASK, new Answer.OpenRequest("read", Map.of(), Map.of()));
        answer.add("a");
        answer.closeAll("declined");
        answer.add(DONE);
        answer.add("b");
        answer.add(MODE);

        assertThat(answer.messageId()).isEqualTo("m");
        assertThat(parts).containsExactly(start, start.withText("before"), RUNNING, ASK, start.withText("a"),
                ASK.withOutcome("declined"), DONE, start.withText("b"), MODE);
        assertThat(Answer.interrupted(parts, FINISH)).isEqualTo(answer.entries(End.INTERRUPTED, FINISH));
        answer.deleteDraft();
        assertThat(parts).isEmpty();
    }

    @Test
    void onlyAnAnswerWithoutTextNeedsAnEmptyEntry() {
        Answer answer = new Answer(null, START, null, null);
        assertThat(answer.entries(null, START)).isEmpty();
        answer.add(MODE);
        assertThat(answer.entries(null, START)).containsExactly(MODE);
        answer.started("m");
        answer.add(DONE);
        assertThat(answer.entries(End.END, FINISH)).containsExactly(MODE, DONE, new Agent("m", "", End.END, FINISH));
    }
}
