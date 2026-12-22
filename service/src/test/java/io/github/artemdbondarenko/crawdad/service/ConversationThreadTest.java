package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.adapter.SessionStart;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.OptionKind;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent.ToolKind;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentApprovalRequest;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageEnd;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.AgentMessageStopped;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.ApprovalAnswer;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.SessionOpened;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.TurnStop;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The texts of a connection go to the agent one after another, off Jetty's thread, and stop with the connection;
 * answers to requests and stops reach the agent while it answers, and a closed connection ends the session at once.
 */
class ConversationThreadTest {

    /** An agent that holds its first answer until the test lets it go, and records every text it gets. */
    private static final class HeldAgent implements AgentAdapter {

        final List<String> texts = new CopyOnWriteArrayList<>();
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public SessionStart startSession(String modeId) {
            return SessionStart.withoutExternalId("s");
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            texts.add(text);
            firstStarted.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {}

        @Override
        public boolean canStop() {
            return false;
        }

        @Override
        public void stop(String sessionId) {}

        @Override
        public void endSession(String sessionId) {}
    }

    private static Session session() {
        return (Session) Proxy.newProxyInstance(Session.class.getClassLoader(), new Class<?>[] {Session.class},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null);
    }

    @Test
    void textsQueuedWhenTheConnectionEndsAreNotSentToTheAgent() throws Exception {
        HeldAgent agent = new HeldAgent();
        CrawdadServer.Endpoint endpoint = endpoint(agent);
        open(endpoint, session());

        // Jetty's thread is not held by the answer: both texts are taken at once.
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "first", "default")));
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "second", "default")));
        assertThat(agent.firstStarted.await(5, TimeUnit.SECONDS)).isTrue();

        endpoint.onWebSocketClose(1001, "gone", org.eclipse.jetty.websocket.api.Callback.NOOP);
        agent.release.countDown();
        Thread.sleep(300);

        assertThat(agent.texts).containsExactly("first");
    }

    /**
     * An agent whose answer asks for approval and then waits until the owner answers, the answer is stopped or
     * the session ends; then it reports one event more and ends. Records what the service calls.
     */
    private static final class WaitingAgent implements AgentAdapter {

        final List<String> texts = new CopyOnWriteArrayList<>();
        final List<String> calls = new CopyOnWriteArrayList<>();
        final BlockingQueue<String> wakeUps = new LinkedBlockingQueue<>();
        final CountDownLatch answerEnded = new CountDownLatch(1);
        volatile Runnable whileStarting = () -> {};

        @Override
        public SessionStart startSession(String modeId) {
            whileStarting.run();
            return SessionStart.withoutExternalId("s");
        }

        @Override
        public void sendMessage(String sessionId, String text, String modeId, Consumer<AgentEvent> listener) {
            texts.add(text);
            String id = "m" + texts.size();
            listener.accept(new AgentEvent.Start(id));
            if (text.startsWith("approve")) {
                listener.accept(new AgentEvent.ApprovalRequest(id, "r" + texts.size(), null, ToolKind.EXECUTE,
                        "Run it", "details", List.of(new AgentEvent.Option("allow", "Allow", OptionKind.ALLOW_ONCE))));
                String why;
                try {
                    why = wakeUps.poll(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                listener.accept(new AgentEvent.Delta(id, "after " + why));
                if ("stop".equals(why)) {
                    listener.accept(new AgentEvent.Stopped(id));
                    answerEnded.countDown();
                    return;
                }
            }
            listener.accept(new AgentEvent.End(id));
            answerEnded.countDown();
        }

        @Override
        public void answer(String sessionId, String requestId, String optionId) {
            calls.add("answer " + requestId + " " + optionId);
            wakeUps.add("answer");
        }

        @Override
        public boolean canStop() {
            return true;
        }

        @Override
        public void stop(String sessionId) {
            calls.add("stop");
            wakeUps.add("stop");
        }

        @Override
        public void endSession(String sessionId) {
            calls.add("end " + sessionId);
            wakeUps.add("end");
        }

        @Override
        public boolean executesRepositoryConfiguration() {
            return false;
        }
    }

    /** A session that records the text frames sent to the client. */
    private static Session recording(List<ProtocolMessage> sent) {
        return (Session) Proxy.newProxyInstance(Session.class.getClassLoader(), new Class<?>[] {Session.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("sendText")) {
                        sent.add(ProtocolCodec.read((String) args[0]));
                    }
                    return method.getReturnType() == boolean.class ? false : null;
                });
    }

    private static CrawdadServer.Endpoint endpoint(AgentAdapter agent) {
        return Endpoints.of(agent, new ConnectionRegistry(), "id", Schedulers.idle(),
                CrawdadServer.Heartbeat.DEFAULT);
    }

    private static void open(CrawdadServer.Endpoint endpoint, Session session) {
        endpoint.onWebSocketOpen(session);
        endpoint.onWebSocketText(ProtocolCodec.write(new ProtocolMessage.SessionOpen(Endpoints.CHAT)));
    }

    private static void awaitCall(WaitingAgent agent, String... calls) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!agent.calls.equals(List.of(calls))) {
            assertThat(System.nanoTime()).as("waiting for " + List.of(calls)).isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private static void await(List<ProtocolMessage> sent, Class<? extends ProtocolMessage> type) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (sent.stream().noneMatch(type::isInstance)) {
            assertThat(System.nanoTime()).as("waiting for " + type.getSimpleName()).isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private static void awaitWaiting(List<ProtocolMessage> sent) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (sent.stream().noneMatch(message -> message instanceof ProtocolMessage.SessionChanged changed
                && changed.summary().state().equals("waiting"))) {
            assertThat(System.nanoTime()).as("waiting for the state waiting").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private static long count(List<ProtocolMessage> sent, Class<? extends ProtocolMessage> type) {
        return sent.stream().filter(type::isInstance).count();
    }

    @Test
    @Tag("MSG-17")
    @Tag("MSG-20")
    @Tag("ADAPTER-17")
    void theOwnersAnswerReachesTheAgentWhileItAnswersAndANewTextWaits() throws Exception {
        WaitingAgent agent = new WaitingAgent();
        List<ProtocolMessage> sent = new CopyOnWriteArrayList<>();
        CrawdadServer.Endpoint endpoint = endpoint(agent);
        open(endpoint, recording(sent));
        await(sent, SessionOpened.class);

        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "approve: hello", "default")));
        await(sent, AgentApprovalRequest.class);
        // A text sent while the answer is under way waits for its end (MSG-20).
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "next", "default")));
        Thread.sleep(100);
        assertThat(agent.texts).containsExactly("approve: hello");

        // The answer does not queue behind the turn it unblocks: no deadlock.
        endpoint.onWebSocketText(ProtocolCodec.write(new ApprovalAnswer(Endpoints.CHAT, "r1", "allow")));

        assertThat(agent.answerEnded.await(5, TimeUnit.SECONDS)).isTrue();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (count(sent, AgentMessageEnd.class) < 2) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(5);
        }
        assertThat(agent.calls).containsExactly("answer r1 allow");
        assertThat(agent.texts).containsExactly("approve: hello", "next");
        endpoint.onWebSocketClose(1000, "", org.eclipse.jetty.websocket.api.Callback.NOOP);
    }

    @Test
    @Tag("MSG-18")
    @Tag("MSG-20")
    void aStopReachesTheAgentWhileItAnswers() throws Exception {
        WaitingAgent agent = new WaitingAgent();
        List<ProtocolMessage> sent = new CopyOnWriteArrayList<>();
        CrawdadServer.Endpoint endpoint = endpoint(agent);
        open(endpoint, recording(sent));
        await(sent, SessionOpened.class);
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "approve: hello", "default")));
        await(sent, AgentApprovalRequest.class);

        endpoint.onWebSocketText(ProtocolCodec.write(new TurnStop(Endpoints.CHAT)));

        await(sent, AgentMessageStopped.class);
        assertThat(agent.calls).containsExactly("stop");
        endpoint.onWebSocketClose(1000, "", org.eclipse.jetty.websocket.api.Callback.NOOP);
    }

    @Test
    @Tag("ADAPTER-14")
    @Tag("SES-13")
    void closingTheConnectionEndsTheSessionAtOnceAndSendsNothingMore() throws Exception {
        WaitingAgent agent = new WaitingAgent();
        List<ProtocolMessage> sent = new CopyOnWriteArrayList<>();
        CrawdadServer.Endpoint endpoint = endpoint(agent);
        open(endpoint, recording(sent));
        await(sent, SessionOpened.class);
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "approve: hello", "default")));
        await(sent, AgentApprovalRequest.class);
        // The last message before the agent waits: the summary that says that the chat waits for the owner.
        awaitWaiting(sent);
        int before = sent.size();

        // Jetty's thread is not held: the session ends while the answer still waits for the owner.
        endpoint.onWebSocketClose(1001, "gone", org.eclipse.jetty.websocket.api.Callback.NOOP);
        endpoint.onWebSocketError(new java.io.IOException("gone"));

        awaitCall(agent, "end s");
        // The answer ends, and what the agent reports after the end reaches no client.
        assertThat(agent.answerEnded.await(5, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(100);
        assertThat(sent).hasSize(before);

        // A late answer from the client does not reach the agent either.
        endpoint.onWebSocketText(ProtocolCodec.write(new ApprovalAnswer(Endpoints.CHAT, "r1", "allow")));
        assertThat(agent.calls).containsExactly("end s");
    }

    @Test
    @Tag("ADAPTER-14")
    @Tag("SES-13")
    void aSessionThatStartsAfterTheLastConnectionClosedIsEndedAtOnce() throws Exception {
        WaitingAgent agent = new WaitingAgent();
        List<ProtocolMessage> sent = new CopyOnWriteArrayList<>();
        CrawdadServer.Endpoint endpoint = endpoint(agent);
        agent.whileStarting = () -> endpoint.onWebSocketClose(1001, "gone",
                org.eclipse.jetty.websocket.api.Callback.NOOP);
        open(endpoint, recording(sent));

        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage(Endpoints.CHAT, "hello", "default")));

        awaitCall(agent, "end s");
        assertThat(agent.texts).isEmpty();
    }
}
