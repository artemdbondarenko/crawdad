package io.github.artemdbondarenko.crawdad.service.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.artemdbondarenko.crawdad.service.speech.FakeRecognizer.Call;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException.Kind;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechQueue.Place;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class SpeechQueueTest {

    private final FakeRecognizer recognizer = new FakeRecognizer();
    private final Set<String> revoked = ConcurrentHashMap.newKeySet();

    /** What follows a recording runs at once, so the test sees it. */
    private final SpeechQueue queue = new SpeechQueue(recognizer, device -> !revoked.contains(device), Runnable::run);

    private Place take(String device) {
        return queue.take(device, "id of " + device).orElseThrow();
    }

    private static void assertCancelled(CompletableFuture<String> text) {
        assertThat(text).isDone();
        assertThatThrownBy(() -> text.get(1, TimeUnit.SECONDS)).isInstanceOf(CancellationException.class);
    }

    @Test
    @Tag("SPEECH-6")
    void aDeviceHasOneRecordingAndTheServiceFour() {
        Place first = take("a");
        assertThat(queue.hasPlaceFor("a")).isFalse();
        assertThat(queue.take("a", "another id")).isEmpty();
        take("b");
        take("c");
        assertThat(queue.hasPlaceFor("e")).isTrue();
        take("d");
        assertThat(queue.hasPlaceFor("e")).isFalse();
        assertThat(queue.take("e", "id")).isEmpty();

        queue.release(first);

        assertThat(queue.take("e", "id")).isPresent();
    }

    @Test
    @Tag("SPEECH-6")
    void recordingsAreRecognizedOneByOneInTheOrderTheirSoundCame() throws Exception {
        Place a = take("a");
        Place b = take("b");
        Place c = take("c");
        CompletableFuture<String> second = queue.recognize(b, new byte[] {2});
        CompletableFuture<String> third = queue.recognize(c, new byte[] {3});
        CompletableFuture<String> first = queue.recognize(a, new byte[] {1});

        assertThat(recognizer.calls).hasSize(1);
        Call call = recognizer.next();
        assertThat(call.sound()).containsExactly(2);
        call.text().complete("from b");
        assertThat(second).isCompletedWithValue("from b");
        // Its place is free, though others still wait.
        assertThat(queue.hasPlaceFor("b")).isTrue();

        assertThat(recognizer.calls).hasSize(1);
        call = recognizer.next();
        assertThat(call.sound()).containsExactly(3);
        call.text().complete("from c");
        recognizer.next().text().complete("from a");
        assertThat(third).isCompletedWithValue("from c");
        assertThat(first).isCompletedWithValue("from a");
    }

    @Test
    @Tag("SPEECH-13")
    void aFailureIsPassedOnAndTheNextRecordingIsRecognized() throws Exception {
        CompletableFuture<String> failing = queue.recognize(take("a"), new byte[2]);
        CompletableFuture<String> next = queue.recognize(take("b"), new byte[2]);

        recognizer.next().text().completeExceptionally(new RecognizerException(Kind.TIME_LIMIT));
        recognizer.next().text().complete("text");

        assertThatThrownBy(failing::get).hasCauseInstanceOf(RecognizerException.class);
        assertThat(next).isCompletedWithValue("text");
    }

    @Test
    @Tag("SPEECH-7")
    void aWaitingRecordingIsDroppedAtOnceAndNeverRecognized() throws Exception {
        CompletableFuture<String> working = queue.recognize(take("a"), new byte[] {1});
        CompletableFuture<String> waiting = queue.recognize(take("b"), new byte[] {2});

        queue.cancel("b", "id of b");

        assertCancelled(waiting);
        assertThat(queue.hasPlaceFor("b")).isTrue();
        recognizer.next().text().complete("text");
        assertThat(working).isCompletedWithValue("text");
        assertThat(recognizer.calls).isEmpty();
    }

    @Test
    @Tag("SPEECH-7")
    void cancellingTheOneInWorkCancelsItInTheRecognizerAndGoesOn() throws Exception {
        CompletableFuture<String> working = queue.recognize(take("a"), new byte[] {1});
        CompletableFuture<String> waiting = queue.recognize(take("b"), new byte[] {2});
        Call call = recognizer.next();

        queue.cancel("a", "id of a");

        assertThat(call.text()).isCancelled();
        assertCancelled(working);
        recognizer.next().text().complete("text");
        assertThat(waiting).isCompletedWithValue("text");
        // After its answer nothing is left to cancel.
        queue.cancel("b", "id of b");
        assertThat(waiting).isCompletedWithValue("text");
    }

    @Test
    @Tag("SPEECH-7")
    @Tag("SPEECH-6")
    void aRecordingCancelledWhileItsSoundComesKeepsItsPlaceUntilThen() {
        Place place = take("a");

        queue.cancel("a", "id of a");

        assertThat(queue.hasPlaceFor("a")).isFalse();
        assertCancelled(queue.recognize(place, new byte[2]));
        assertThat(queue.hasPlaceFor("a")).isTrue();
        assertThat(recognizer.calls).isEmpty();
    }

    @Test
    @Tag("SPEECH-3")
    void aDeviceCannotCancelTheRecordingOfAnother() throws Exception {
        CompletableFuture<String> text = queue.recognize(take("a"), new byte[2]);

        queue.cancel("b", "id of a");
        queue.cancel("a", "another id");

        recognizer.next().text().complete("text");
        assertThat(text).isCompletedWithValue("text");
    }

    @Test
    @Tag("SPEECH-8")
    void theRecordingsOfARevokedDeviceAreDropped() throws Exception {
        CompletableFuture<String> working = queue.recognize(take("a"), new byte[2]);
        CompletableFuture<String> waiting = queue.recognize(take("b"), new byte[2]);
        CompletableFuture<String> other = queue.recognize(take("c"), new byte[2]);
        recognizer.next();

        revoked.addAll(List.of("a", "b"));
        queue.dropRevoked();

        assertCancelled(working);
        assertCancelled(waiting);
        recognizer.next().text().complete("text");
        assertThat(other).isCompletedWithValue("text");
    }

    @Test
    @Tag("SPEECH-8")
    void theDeviceIsAskedAboutAgainBeforeItsRecordingIsRecognized() {
        Place place = take("a");
        revoked.add("a");

        assertCancelled(queue.recognize(place, new byte[2]));

        assertThat(recognizer.calls).isEmpty();
    }

    @Test
    @Tag("SPEECH-11")
    void closingDropsEverythingAndStopsTheRecognizer() {
        CompletableFuture<String> working = queue.recognize(take("a"), new byte[2]);
        Place coming = take("b");

        queue.close();

        assertCancelled(working);
        assertCancelled(queue.recognize(coming, new byte[2]));
        assertThat(recognizer.closed).isTrue();
        assertThat(queue.hasPlaceFor("c")).isFalse();
    }
}
