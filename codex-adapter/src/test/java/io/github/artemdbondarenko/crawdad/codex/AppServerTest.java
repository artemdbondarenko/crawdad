package io.github.artemdbondarenko.crawdad.codex;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.codex.AppServer.Reply;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/** Requests of the server answered later and from another thread, against {@link StandInCodex}. */
class AppServerTest {

    @TempDir
    Path workingDirectory;

    private final BlockingQueue<JsonNode> notifications = new LinkedBlockingQueue<>();
    private final BlockingQueue<JsonNode> requests = new LinkedBlockingQueue<>();
    private final CountDownLatch ended = new CountDownLatch(1);
    private AppServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
    }

    private void start(String mode, Function<JsonNode, CompletableFuture<Reply>> serverRequests) throws Exception {
        server = AppServer.start(CodexAdapterTest.standIn(mode), workingDirectory, request -> {
            requests.add(request);
            return serverRequests.apply(request);
        }, notifications::add, ended::countDown);
    }

    /** The next notification of {@code method}, skipping others. */
    private JsonNode next(String method) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            JsonNode notification = notifications.poll(100, TimeUnit.MILLISECONDS);
            if (notification != null && notification.path("method").asString().equals(method)) {
                return notification;
            }
        }
        throw new AssertionError("No " + method + " notification within 10 s");
    }

    @Test
    void aPendingRequestDoesNotHoldTheNotificationsAndIsAnsweredLaterFromAnotherThread() throws Exception {
        CompletableFuture<Reply> reply = new CompletableFuture<>();
        start("ask-first", request -> reply);

        JsonNode request = requests.poll(10, TimeUnit.SECONDS);
        assertThat(request.path("method").asString()).isEqualTo("item/commandExecution/requestApproval");
        // The reading thread has returned from the request: notifications keep coming while it is pending.
        next("tick");
        next("tick");
        next("tick");
        assertThat(notifications).noneMatch(n -> n.path("method").asString().equals("echo"));

        Thread answering = Thread.ofPlatform().start(() -> reply.complete(
                new Reply.Result(AppServer.JSON.createObjectNode().put("decision", "accept"))));
        answering.join();

        JsonNode echo = next("echo").path("params");
        assertThat(echo.path("id").asInt()).isEqualTo(7);
        assertThat(echo.path("result").path("decision").asString()).isEqualTo("accept");
        assertThat(echo.has("error")).isFalse();
    }

    @Test
    void aReplyThatFailsIsAnInternalError() throws Exception {
        start("ask-first", request -> CompletableFuture.failedFuture(new IllegalStateException("broken")));

        JsonNode echo = next("echo").path("params");

        assertThat(echo.path("id").asInt()).isEqualTo(7);
        assertThat(echo.path("error").path("code").asInt()).isEqualTo(AppServer.INTERNAL_ERROR);
        assertThat(echo.path("error").path("message").asString()).doesNotContain("broken");
    }

    @Test
    void aHandlerThatThrowsIsAnInternalErrorToo() throws Exception {
        start("ask-first", request -> {
            throw new IllegalStateException("broken");
        });

        JsonNode echo = next("echo").path("params");

        assertThat(echo.path("error").path("code").asInt()).isEqualTo(AppServer.INTERNAL_ERROR);
        next("tick");
    }

    @Test
    void aReplyReadyAfterTheProcessEndedIsDroppedQuietly() throws Exception {
        CompletableFuture<Reply> reply = new CompletableFuture<>();
        start("ask-and-exit", request -> reply);
        assertThat(requests.poll(10, TimeUnit.SECONDS)).isNotNull();
        assertThat(ended.await(10, TimeUnit.SECONDS)).isTrue();

        // Nothing is sent and nothing fails.
        reply.complete(new Reply.Result(AppServer.JSON.createObjectNode().put("decision", "accept")));

        assertThat(server.alive()).isFalse();
        assertThat(reply).isCompleted();
    }
}
