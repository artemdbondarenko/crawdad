package io.github.artemdbondarenko.crawdad.service.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Agent;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.AgentPicture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.AnswerPicture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Approval;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.End;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Mode;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.Picture;
import io.github.artemdbondarenko.crawdad.service.session.TimelineEntry.PictureProblem;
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

    private static AnswerPicture shown(int place, String source) {
        return new AnswerPicture(place, source, new Picture("id", "image/png", 40, 30), null, null);
    }

    private static AnswerPicture missing(int place, String source) {
        return new AnswerPicture(place, source, null, PictureProblem.MISSING, null);
    }

    @Test
    @Tag("PIC-27")
    void aPictureStandsInItsOwnSegmentHoweverLateItComes() {
        Answer answer = new Answer(null, START, null, null);
        List<Integer> places = new ArrayList<>();
        answer.onImage(image -> places.add(image.place()));
        answer.started("m");
        answer.add("![a](a.png) ![b](b.p");
        assertThat(places).containsExactly(1);
        answer.add("ng)");
        answer.add(RUNNING);
        answer.add("![c](c.png)");
        answer.add(shown(1, "a.png"));
        answer.add(shown(2, "b.png"));
        answer.add(missing(3, "c.png"));

        assertThat(places).containsExactly(1, 2, 3);
        assertThat(answer.entries(null, START)).containsExactly(
                new Agent("m", "![a](a.png) ![b](b.png)", null, START, List.of(shown(1, "a.png"), shown(2, "b.png"))),
                RUNNING, new Agent("m", "![c](c.png)", null, START, List.of(missing(1, "c.png"))));
    }

    @Test
    @Tag("PIC-26")
    @Tag("SES-10")
    void aPictureTheAgentHasMadeEndsASegmentAlsoInADraft() {
        AgentPicture made = new AgentPicture("m", new Picture("id", "image/png", 40, 30), null);
        Answer answer = new Answer(null, START, null, null);
        answer.started("m");
        answer.add("before");
        answer.add(made);
        answer.add(made);
        answer.add("after");
        Agent start = new Agent("m", "", null, START);

        assertThat(answer.entries(End.INTERRUPTED, FINISH)).containsExactly(
                new Agent("m", "before", End.INTERRUPTED, FINISH), made, made,
                new Agent("m", "after", End.INTERRUPTED, FINISH));
        assertThat(Answer.interrupted(List.of(start, start.withText("before"), made, made, start.withText("after")),
                FINISH)).isEqualTo(answer.entries(End.INTERRUPTED, FINISH));
    }

    @Test
    void anImageInsideWhatLookedLikeAnotherIsFoundWhenItsSegmentEnds() {
        Answer answer = new Answer(null, START, null, null);
        List<Integer> places = new ArrayList<>();
        answer.onImage(image -> places.add(image.place()));
        answer.started("m");
        answer.add("![open ![a](a.png)");
        assertThat(places).isEmpty();

        answer.add(RUNNING);
        assertThat(places).containsExactly(1);
        answer.add("![open ![b](b.png)");
        answer.endText();
        answer.endText();

        assertThat(places).containsExactly(1, 2);
    }

    @Test
    @Tag("SES-10")
    @Tag("PIC-27")
    void aDraftKeepsWhatWasToldOfPicturesAndTheOthersAreMissing() {
        Agent start = new Agent("m", "", null, START);
        String first = "![a](a.png) ![web](https://example.com/a.png) ![b](b.png)";
        var parts = List.<TimelineEntry>of(start, start.withText(first), RUNNING,
                start.withPictures(List.of(shown(1, "a.png"))), start.withText("![c](c.png)"));

        assertThat(Answer.interrupted(parts, FINISH)).containsExactly(
                new Agent("m", first, End.INTERRUPTED, FINISH, List.of(shown(1, "a.png"), missing(3, "b.png"))),
                RUNNING, new Agent("m", "![c](c.png)", End.INTERRUPTED, FINISH, List.of(missing(1, "c.png"))));
    }

    @Test
    @Tag("PIC-18")
    @Tag("SES-10")
    void aDraftGivesReasonsToAsManyImagesAsTheAnswerWouldHave() {
        Agent start = new Agent("m", "", null, START);

        var found = Answer.interrupted(List.of(start, start.withText("![a](a.png)".repeat(101))), FINISH);

        assertThat(((Agent) found.getFirst()).pictures()).hasSize(100).last().isEqualTo(missing(100, "a.png"));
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
