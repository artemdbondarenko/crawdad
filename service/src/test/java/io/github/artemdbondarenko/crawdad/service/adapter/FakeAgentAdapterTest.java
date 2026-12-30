package io.github.artemdbondarenko.crawdad.service.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.ChangeOutcome;
import io.github.artemdbondarenko.crawdad.adapter.DeleteOutcome;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.Picture;
import io.github.artemdbondarenko.crawdad.adapter.PicturesOutcome;
import io.github.artemdbondarenko.crawdad.adapter.SessionForkException;
import io.github.artemdbondarenko.crawdad.adapter.SessionGoneException;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.Delta;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.End;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ApprovalClosed;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ApprovalRequest;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ModeChanged;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.Start;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.Stopped;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolCall;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolStatus;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureHeader;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FakeAgentAdapterTest {

    @Test
    @Tag("FAKE-3")
    void theFakeAgentStartsNoProcessUsesNoKeyAndMakesNoNetworkCalls() throws Exception {
        // Read from its bytecode: every class it refers to, none of processes, the network or a key.
        byte[] bytes;
        try (var in = FakeAgentAdapter.class.getResourceAsStream("FakeAgentAdapter.class")) {
            bytes = in.readAllBytes();
        }
        List<String> referenced = new ArrayList<>();
        for (PoolEntry entry : ClassFile.of().parse(bytes).constantPool()) {
            if (entry instanceof ClassEntry type) {
                referenced.add(type.asInternalName());
            }
        }

        assertThat(referenced).isNotEmpty().noneMatch(name -> name.equals("java/lang/ProcessBuilder")
                || name.equals("java/lang/Process") || name.equals("java/lang/Runtime")
                || name.startsWith("java/net/") || name.startsWith("java/nio/channels/")
                || name.startsWith("java/security/") || name.startsWith("javax/crypto/")
                || name.startsWith("javax/net/"));
    }

    private final FakeAgentAdapter adapter = new FakeAgentAdapter();

    @Test
    @Tag("FAKE-4")
    void theFakeAgentIsNamedFakeAndExecutesNoRepositoryConfiguration() {
        assertThat(FakeAgentAdapter.NAME).isEqualTo("fake");
        assertThat(adapter.executesRepositoryConfiguration()).isFalse();
    }

    @Test
    @Tag("MSG-3")
    void givesEverySessionItsOwnId() {
        String first = adapter.startSession("default").id();
        String second = adapter.startSession("default").id();

        assertThat(first).isNotBlank();
        assertThat(second).isNotBlank().isNotEqualTo(first);
    }

    @Test
    @Tag("ADAPTER-23")
    @Tag("ADAPTER-27")
    void theFakeAgentKeepsNothingToResume() {
        String externalId = adapter.startSession("default").externalId().orElseThrow();

        assertThatThrownBy(() -> adapter.resumeSession(externalId, "default")).isInstanceOf(SessionGoneException.class);
    }

    @Test
    @Tag("FAKE-12")
    void theRecordOfASessionIsChangedAndDeletedOnce() {
        String externalId = adapter.startSession("default").externalId().orElseThrow();

        assertThat(adapter.renameSession(externalId, "Release notes")).isEqualTo(ChangeOutcome.DONE);
        assertThat(adapter.archiveSession(externalId)).isEqualTo(ChangeOutcome.DONE);
        assertThat(adapter.unarchiveSession(externalId)).isEqualTo(ChangeOutcome.DONE);
        assertThat(adapter.deleteSession(externalId)).isEqualTo(DeleteOutcome.DELETED);
        assertThat(adapter.deleteSession(externalId)).isEqualTo(DeleteOutcome.GONE);
        assertThat(adapter.renameSession(externalId, "Release notes")).isEqualTo(ChangeOutcome.FAILED);
    }

    @ParameterizedTest
    @CsvSource({"deleted, DELETED, DONE", "gone, GONE, FAILED", "unsupported, UNSUPPORTED, UNSUPPORTED",
            "busy, BUSY, FAILED", "failed, FAILED, FAILED", "unknown, UNKNOWN, FAILED"})
    @Tag("FAKE-12")
    void aTextSaysHowTheRecordOfItsSessionAnswers(String word, DeleteOutcome deletion, ChangeOutcome change) {
        SessionStart start = adapter.startSession("default");
        String externalId = start.externalId().orElseThrow();
        String other = adapter.startSession("default").externalId().orElseThrow();

        assertThat(answer(send(start.id(), "record: " + word))).isEqualTo("You said: record: " + word);
        adapter.endSession(start.id());

        assertThat(adapter.renameSession(externalId, "Release notes")).isEqualTo(change);
        assertThat(adapter.archiveSession(externalId)).isEqualTo(change);
        assertThat(adapter.unarchiveSession(externalId)).isEqualTo(change);
        assertThat(adapter.deleteSession(externalId)).isEqualTo(deletion);
        assertThat(adapter.deleteSession(other)).isEqualTo(DeleteOutcome.DELETED);
    }

    @Test
    @Tag("FAKE-12")
    void anotherWordChangesNothing() {
        SessionStart start = adapter.startSession("default");

        send(start.id(), "record: busy");
        send(start.id(), "record: whatever");

        assertThat(adapter.deleteSession(start.externalId().orElseThrow())).isEqualTo(DeleteOutcome.BUSY);
    }

    @Test
    @Tag("FAKE-15")
    @Tag("ADAPTER-58")
    void aForkRemembersTheSessionUpToItsBeginningAndBothGoOnApart() throws Exception {
        SessionStart main = adapter.startSession("ask");
        send(main.id(), "one");
        send(main.id(), "two");

        assertThat(adapter.canForkSessions()).isTrue();
        SessionStart fork = adapter.forkSession(main.externalId().orElseThrow(), "sandbox");
        send(main.id(), "main only");
        send(fork.id(), "fork only");

        assertThat(fork.id()).isNotEqualTo(main.id());
        assertThat(fork.externalId()).isPresent().isNotEqualTo(main.externalId());
        assertThat(answer(send(fork.id(), "recall: all"))).isEqualTo("I remember: one, two, fork only");
        assertThat(answer(send(main.id(), "recall: all"))).isEqualTo("I remember: one, two, main only");
    }

    @Test
    @Tag("FAKE-15")
    @Tag("ADAPTER-58")
    void aForkKnowsNothingOfTheAnswerUnderWayAndLeavesItAlone() throws Exception {
        SessionStart main = adapter.startSession("ask");
        send(main.id(), "one");
        Turn turn = start(main.id(), "approve: two");
        turn.next(ToolCall.class);
        ApprovalRequest request = turn.next(ApprovalRequest.class);

        SessionStart fork = adapter.forkSession(main.externalId().orElseThrow(), "ask");

        assertThat(answer(send(fork.id(), "recall: all"))).isEqualTo("I remember: one");
        adapter.answer(main.id(), request.requestId(), "allow");
        turn.done.get(5, TimeUnit.SECONDS);
        assertThat(turn.all.getLast()).isInstanceOf(End.class);
    }

    @Test
    @Tag("FAKE-15")
    @Tag("ADAPTER-58")
    void aStoppedAnswerHasEndedToo() throws Exception {
        SessionStart main = adapter.startSession("ask");
        Turn turn = start(main.id(), "approve: one");
        turn.next(ToolCall.class);
        turn.next(ApprovalRequest.class);
        adapter.stop(main.id());
        turn.done.get(5, TimeUnit.SECONDS);
        adapter.endSession(main.id());

        SessionStart fork = adapter.forkSession(main.externalId().orElseThrow(), "ask");

        assertThat(answer(send(fork.id(), "recall: all"))).isEqualTo("I remember: approve: one");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The service ends a session and may fork it at once, before the answer has noticed. */
    @Test
    @Tag("FAKE-15")
    @Tag("ADAPTER-58")
    void anAnswerCutOffWithItsSessionHasEndedAtOnce() throws Exception {
        SessionStart main = adapter.startSession("ask");
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> turn = CompletableFuture.runAsync(() ->
                adapter.sendMessage(main.id(), "approve: one", "ask", event -> {
                    if (event instanceof ApprovalRequest) {
                        asked.countDown();
                    } else if (event instanceof ApprovalClosed) {
                        awaitQuietly(release);
                    }
                }));
        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();

        adapter.endSession(main.id());
        SessionStart fork = adapter.forkSession(main.externalId().orElseThrow(), "ask");
        release.countDown();
        turn.get(5, TimeUnit.SECONDS);

        assertThat(answer(send(fork.id(), "recall: all"))).isEqualTo("I remember: approve: one");
        // Remembered once, though the answer ended twice.
        SessionStart later = adapter.forkSession(main.externalId().orElseThrow(), "ask");
        assertThat(answer(send(later.id(), "recall: all"))).isEqualTo("I remember: approve: one");
    }

    @Test
    @Tag("FAKE-15")
    @Tag("ADAPTER-58")
    void anAnswerThatBreaksOffHasEndedToo() throws Exception {
        SessionStart main = adapter.startSession("ask");

        assertThatThrownBy(() -> adapter.sendMessage(main.id(), "one", "ask", event -> {
            throw new IllegalStateException("no");
        })).hasMessage("no");

        SessionStart fork = adapter.forkSession(main.externalId().orElseThrow(), "ask");
        assertThat(answer(send(fork.id(), "recall: all"))).isEqualTo("I remember: one");
    }

    @Test
    @Tag("FAKE-15")
    @Tag("ADAPTER-59")
    void thereIsNoForkWithoutAnEndedAnswerOrARecord() throws Exception {
        SessionStart fresh = adapter.startSession("ask");
        SessionStart deleted = adapter.startSession("ask");
        send(deleted.id(), "one");
        adapter.deleteSession(deleted.externalId().orElseThrow());
        SessionStart gone = adapter.startSession("ask");
        send(gone.id(), "record: gone");

        for (SessionStart main : List.of(fresh, deleted, gone)) {
            String externalId = main.externalId().orElseThrow();
            assertThatThrownBy(() -> adapter.forkSession(externalId, "ask")).isInstanceOf(SessionForkException.class)
                    .hasMessageNotContaining(externalId);
        }
    }

    @Test
    @Tag("FAKE-15")
    void aTextMakesTheForksOfItsSessionFailFromThenOn() throws Exception {
        SessionStart main = adapter.startSession("ask");
        send(main.id(), "one");
        SessionStart before = adapter.forkSession(main.externalId().orElseThrow(), "ask");

        assertThat(answer(send(main.id(), "fork: fails"))).isEqualTo("You said: fork: fails");
        send(main.id(), "two");

        assertThatThrownBy(() -> adapter.forkSession(main.externalId().orElseThrow(), "ask"))
                .isInstanceOf(SessionForkException.class);
        assertThat(adapter.forkSession(before.externalId().orElseThrow(), "ask").externalId()).isPresent();
    }

    @Test
    @Tag("MSG-4")
    @Tag("FAKE-2")
    void answersWithAStreamOfStartPartsAndEnd() {
        List<AgentEvent> events = send(adapter.startSession("default").id(), "hello world");

        assertThat(events.getFirst()).isInstanceOf(Start.class);
        assertThat(events.getLast()).isInstanceOf(End.class);
        assertThat(events.subList(1, events.size() - 1)).hasSizeGreaterThanOrEqualTo(2).allMatch(Delta.class::isInstance);
        assertThat(events).extracting(AgentEvent::messageId).containsOnly(events.getFirst().messageId());
    }

    @Test
    @Tag("FAKE-1")
    void theAssembledAnswerRepeatsTheUserText() {
        assertThat(answer(send(adapter.startSession("default").id(), "hello world"))).isEqualTo("You said: hello world");
    }

    @ParameterizedTest
    @ValueSource(strings = {"hi", "  two  spaces  ", "line\nbreak", "tab\there"})
    @Tag("FAKE-1")
    @Tag("FAKE-2")
    void keepsTheUserTextExactlyAndSplitsEvenOneWord(String text) {
        List<AgentEvent> events = send(adapter.startSession("default").id(), text);

        assertThat(answer(events)).isEqualTo("You said: " + text);
        assertThat(events).filteredOn(Delta.class::isInstance).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    @Tag("MSG-4")
    void everyAnswerHasItsOwnMessageId() {
        String session = adapter.startSession("default").id();

        String first = send(session, "one").getFirst().messageId();
        String second = send(session, "two").getFirst().messageId();

        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void rejectsAnUnknownSession() {
        assertThatThrownBy(() -> adapter.sendMessage("no-such-session", "hello", "default", event -> {}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no-such-session");
    }

    @Test
    void rejectsAnEmptyMessage() {
        String session = adapter.startSession("default").id();

        assertThatThrownBy(() -> adapter.sendMessage(session, "", "default", event -> {}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"look", "approve: x", "refuse: x", "plan: x", "record: busy", ""})
    @Tag("FAKE-13")
    @Tag("ADAPTER-52")
    void namesThePicturesOfAMessageInTheirOrderWhateverItsText(String text) {
        String session = adapter.startSession("default").id();
        List<AgentEvent> events = new ArrayList<>();

        assertThat(adapter.givePictures(session, List.of(new Picture("image/png", new byte[3]),
                new Picture("image/webp", new byte[5])))).isEqualTo(PicturesOutcome.TAKEN);
        adapter.sendMessage(session, text, "default", events::add);

        assertThat(answer(events)).isEqualTo(
                "You said: " + text + "\nPictures: image/png 3 bytes, image/webp 5 bytes");
        assertThat(events).first().isInstanceOf(Start.class);
        assertThat(events).last().isInstanceOf(End.class);
        assertThat(events).filteredOn(event -> !(event instanceof Delta)).hasSize(2);
    }

    @Test
    @Tag("FAKE-13")
    void picturesGoWithOneTextOnlyAndCanBeDropped() {
        String session = adapter.startSession("default").id();
        List<Picture> pictures = List.of(new Picture("image/png", new byte[3]));
        adapter.givePictures(session, pictures);
        send(session, "look");

        assertThat(answer(send(session, "refuse: x"))).isEqualTo("Declined: x");
        adapter.givePictures(session, pictures);
        adapter.givePictures(session, List.of());
        assertThat(answer(send(session, "hello"))).isEqualTo("You said: hello");
    }

    @Test
    @Tag("FAKE-13")
    void rejectsPicturesForAnUnknownSession() {
        List<Picture> pictures = List.of(new Picture("image/png", new byte[3]));

        assertThatThrownBy(() -> adapter.givePictures("no-such-session", pictures))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no-such-session");
    }

    @Test
    @Tag("FAKE-14")
    void reportsAPictureItHasMadeAndThenAnswers() {
        String session = adapter.startSession("default").id();

        List<AgentEvent> good = send(session, "draw: a disc");
        List<AgentEvent> bad = send(session, "draw badly: a disc");

        for (List<AgentEvent> events : List.of(good, bad)) {
            assertThat(answer(events)).isEqualTo("You said: a disc");
            assertThat(events.get(1)).isInstanceOfSatisfying(AgentEvent.PictureMade.class,
                    made -> assertThat(made.path()).isEqualTo("/fake/picture.png"));
        }
        assertThat(PictureHeader.read(((AgentEvent.PictureMade) good.get(1)).content()).orElseThrow())
                .returns(48, PictureHeader::width).returns(36, PictureHeader::height);
        assertThat(PictureHeader.read(((AgentEvent.PictureMade) bad.get(1)).content())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve:hello", "refuse:x", "Approve: hello", " approve: hello", "plan:x", "Plan: x"})
    @Tag("FAKE-1")
    void repeatsATextThatOnlyLooksLikeAPrefix(String text) {
        assertThat(answer(send(adapter.startSession("default").id(), text))).isEqualTo("You said: " + text);
    }

    @Test
    @Tag("FAKE-5")
    @Tag("FAKE-6")
    void asksBeforeRunningAndGoesOnWhenAllowed() throws Exception {
        String session = adapter.startSession("default").id();
        Turn turn = start(session, "approve: hello world");

        ToolCall running = turn.next(ToolCall.class);
        assertThat(running.kind()).isEqualTo(ToolKind.EXECUTE);
        assertThat(running.title()).isEqualTo("echo hello world");
        assertThat(running.status()).isEqualTo(ToolStatus.RUNNING);
        ApprovalRequest request = turn.next(ApprovalRequest.class);
        assertThat(request.toolId()).isEqualTo(running.toolId());
        assertThat(request.kind()).isEqualTo(ToolKind.EXECUTE);
        assertThat(request.title()).isEqualTo("Run echo hello world");
        assertThat(request.details()).isEqualTo("The fake agent asks to run: echo hello world");
        assertThat(request.options()).containsExactly(
                new AgentEvent.Option("allow", "Allow", OptionKind.ALLOW_ONCE),
                new AgentEvent.Option("decline", "Decline", OptionKind.REJECT_ONCE));
        // It waits for the owner: nothing more comes, and the answer does not end.
        assertThat(turn.events.poll(200, TimeUnit.MILLISECONDS)).isNull();
        assertThat(turn.done).isNotDone();

        adapter.answer(session, request.requestId(), "allow");
        turn.done.get(5, TimeUnit.SECONDS);

        ToolCall done = turn.next(ToolCall.class);
        assertThat(done.toolId()).isEqualTo(running.toolId());
        assertThat(done.status()).isEqualTo(ToolStatus.DONE);
        List<AgentEvent> rest = turn.rest();
        assertThat(answer(rest)).isEqualTo("You said: hello world");
        assertThat(rest).filteredOn(Delta.class::isInstance).hasSizeGreaterThanOrEqualTo(2);
        assertThat(rest.getLast()).isInstanceOf(End.class);
        assertThat(turn.all).extracting(AgentEvent::messageId).containsOnly(turn.all.getFirst().messageId());
    }

    @Test
    @Tag("FAKE-6")
    void declinesWhenTheOwnerDeclines() throws Exception {
        String session = adapter.startSession("default").id();
        Turn turn = start(session, "approve: rm -rf build");
        turn.next(ToolCall.class);
        ApprovalRequest request = turn.next(ApprovalRequest.class);

        adapter.answer(session, request.requestId(), "decline");
        turn.done.get(5, TimeUnit.SECONDS);

        assertThat(turn.next(ToolCall.class).status()).isEqualTo(ToolStatus.DECLINED);
        List<AgentEvent> rest = turn.rest();
        assertThat(answer(rest)).isEqualTo("Declined: rm -rf build");
        assertThat(rest.getLast()).isInstanceOf(End.class);
    }

    @Test
    @Tag("FAKE-5")
    void ignoresAnAnswerForAnotherRequestOrOption() throws Exception {
        String session = adapter.startSession("default").id();
        Turn turn = start(session, "approve: hello");
        turn.next(ToolCall.class);
        ApprovalRequest request = turn.next(ApprovalRequest.class);

        adapter.answer(session, "other-request", "allow");
        adapter.answer(session, request.requestId(), "maybe");
        adapter.answer("other-session", request.requestId(), "allow");
        assertThat(turn.events.poll(200, TimeUnit.MILLISECONDS)).isNull();

        adapter.answer(session, request.requestId(), "allow");
        turn.done.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Tag("FAKE-7")
    void canStopAndStopsTheWaitForTheOwner() throws Exception {
        assertThat(adapter.canStop()).isTrue();
        String session = adapter.startSession("default").id();
        Turn turn = start(session, "approve: hello");
        ToolCall running = turn.next(ToolCall.class);
        ApprovalRequest request = turn.next(ApprovalRequest.class);

        adapter.stop(session);
        turn.done.get(5, TimeUnit.SECONDS);

        assertThat(turn.next(ApprovalClosed.class).requestId()).isEqualTo(request.requestId());
        ToolCall declined = turn.next(ToolCall.class);
        assertThat(declined.toolId()).isEqualTo(running.toolId());
        assertThat(declined.status()).isEqualTo(ToolStatus.DECLINED);
        assertThat(turn.rest()).singleElement().isInstanceOf(Stopped.class);

        // The session goes on: the next text gets its answer, and a late answer changes nothing.
        adapter.answer(session, request.requestId(), "allow");
        assertThat(answer(send(session, "again"))).isEqualTo("You said: again");
    }

    @Test
    @Tag("FAKE-7")
    void aStopWithoutAWaitDoesNothing() {
        String session = adapter.startSession("default").id();
        adapter.stop(session);
        adapter.stop("no-such-session");

        assertThat(answer(send(session, "hello"))).isEqualTo("You said: hello");
    }

    @Test
    @Tag("ADAPTER-14")
    void endingTheSessionEndsTheWaitAndForgetsTheSession() throws Exception {
        String session = adapter.startSession("default").id();
        Turn turn = start(session, "approve: hello");
        turn.next(ToolCall.class);
        turn.next(ApprovalRequest.class);

        adapter.endSession(session);
        turn.done.get(5, TimeUnit.SECONDS);

        assertThat(turn.all.getLast()).isInstanceOf(Stopped.class);
        assertThatThrownBy(() -> send(session, "hello")).isInstanceOf(IllegalArgumentException.class);
        adapter.endSession(session);
        adapter.answer(session, "r", "allow");
    }

    @Test
    @Tag("FAKE-8")
    void declinesARefusedCallWithoutAsking() {
        List<AgentEvent> events = send(adapter.startSession("default").id(), "refuse: curl example.com");

        assertThat(events.getFirst()).isInstanceOf(Start.class);
        ToolCall call = (ToolCall) events.get(1);
        assertThat(call.kind()).isEqualTo(ToolKind.EXECUTE);
        assertThat(call.title()).isEqualTo("curl example.com");
        assertThat(call.status()).isEqualTo(ToolStatus.DECLINED);
        assertThat(events).noneMatch(ApprovalRequest.class::isInstance);
        assertThat(answer(events)).isEqualTo("Declined: curl example.com");
        assertThat(events.getLast()).isInstanceOf(End.class);
    }

    @Test
    @Tag("FAKE-9")
    void hasASafeModeAndAFreeOne() {
        List<Mode> modes = Mode.checked(adapter.modes());

        assertThat(modes).extracting(Mode::id).containsExactly("ask", "sandbox");
        assertThat(modes).extracting(Mode::label).containsExactly("Ask", "Sandbox");
        assertThat(modes).extracting(Mode::safe).containsExactly(true, false);
        assertThat(modes).extracting(Mode::free).containsExactly(false, true);
        assertThat(modes).extracting(Mode::decides).containsOnly(Mode.Decider.OWNER);
        assertThat(modes).extracting(Mode::boundedBy).containsOnly(Mode.Bound.OS_SANDBOX);
        assertThat(modes.getFirst().unasked()).containsExactly(Mode.Unasked.READ_COMMAND);
        assertThat(modes.getLast().unasked())
                .containsExactlyInAnyOrder(Mode.Unasked.READ_COMMAND, Mode.Unasked.CHANGE_COMMAND);
    }

    @Test
    @Tag("ADAPTER-36")
    void hasNoGrantsToDrop() {
        String session = adapter.startSession("ask").id();

        adapter.dropSessionGrants(session);

        assertThat(answer(send(session, "hello"))).isEqualTo("You said: hello");
    }

    @Test
    @Tag("FAKE-10")
    @Tag("ADAPTER-37")
    void goesOnInTheOtherModeOnceTheOwnerAgrees() throws Exception {
        String session = adapter.startSession("ask").id();
        Turn turn = start(session, "plan: hello world");
        ApprovalRequest request = turn.next(ApprovalRequest.class);
        assertThat(request.title()).isEqualTo("Go on in Sandbox");
        assertThat(request.details()).isEmpty();
        assertThat(request.toolId()).isNull();
        assertThat(request.options()).containsExactly(
                new AgentEvent.Option("sandbox", "Go on in Sandbox", OptionKind.ALLOW_ONCE, "sandbox"),
                new AgentEvent.Option("keep", "Keep the mode", OptionKind.REJECT_ONCE));

        // An option of another request is none of this one.
        adapter.answer(session, request.requestId(), "allow");
        assertThat(turn.events.poll(200, TimeUnit.MILLISECONDS)).isNull();
        adapter.answer(session, request.requestId(), "sandbox");
        turn.done.get(5, TimeUnit.SECONDS);

        ModeChanged changed = turn.next(ModeChanged.class);
        assertThat(changed.requestId()).isEqualTo(request.requestId());
        assertThat(changed.modeId()).isEqualTo("sandbox");
        List<AgentEvent> rest = turn.rest();
        assertThat(answer(rest)).isEqualTo("You said: hello world");
        assertThat(rest.getLast()).isInstanceOf(End.class);
    }

    @Test
    @Tag("FAKE-10")
    void keepsItsModeWhenTheOwnerSaysSo() throws Exception {
        String session = adapter.startSession("ask").id();
        Turn turn = start(session, "plan: hello");
        adapter.answer(session, turn.next(ApprovalRequest.class).requestId(), "keep");
        turn.done.get(5, TimeUnit.SECONDS);

        List<AgentEvent> rest = turn.rest();
        assertThat(rest).noneMatch(ModeChanged.class::isInstance);
        assertThat(answer(rest)).isEqualTo("You said: hello");
    }

    @Test
    @Tag("FAKE-7")
    @Tag("FAKE-10")
    @Tag("ADAPTER-14")
    void aPlanIsStoppedAndEndedLikeAnyWait() throws Exception {
        for (boolean end : new boolean[] {false, true}) {
            String session = adapter.startSession("ask").id();
            Turn turn = start(session, "plan: hello");
            ApprovalRequest request = turn.next(ApprovalRequest.class);

            if (end) {
                adapter.endSession(session);
            } else {
                adapter.stop(session);
            }
            turn.done.get(5, TimeUnit.SECONDS);

            assertThat(turn.next(ApprovalClosed.class).requestId()).isEqualTo(request.requestId());
            assertThat(turn.rest()).singleElement().isInstanceOf(Stopped.class);
        }
    }

    /** An answer running on another thread; its events arrive in {@link #events}, and all of them in {@link #all}. */
    private static final class Turn {
        final BlockingQueue<AgentEvent> events = new LinkedBlockingQueue<>();
        final List<AgentEvent> all = new java.util.concurrent.CopyOnWriteArrayList<>();
        CompletableFuture<Void> done;

        <T extends AgentEvent> T next(Class<T> type) throws InterruptedException {
            AgentEvent event = events.poll(5, TimeUnit.SECONDS);
            assertThat(event).isInstanceOf(type);
            return type.cast(event);
        }

        List<AgentEvent> rest() {
            List<AgentEvent> rest = new ArrayList<>();
            events.drainTo(rest);
            return rest;
        }
    }

    /** Starts an answer on another thread; skips its start. */
    private Turn start(String session, String text) throws InterruptedException {
        Turn turn = new Turn();
        turn.done = CompletableFuture.runAsync(() -> adapter.sendMessage(session, text, "default", event -> {
            turn.all.add(event);
            turn.events.add(event);
        }));
        turn.next(Start.class);
        return turn;
    }

    private List<AgentEvent> send(String session, String text) {
        List<AgentEvent> events = new ArrayList<>();
        adapter.sendMessage(session, text, "default", events::add);
        return events;
    }

    private static String answer(List<AgentEvent> events) {
        return events.stream()
                .filter(Delta.class::isInstance)
                .map(event -> ((Delta) event).text())
                .collect(Collectors.joining());
    }
}
