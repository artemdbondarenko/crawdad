package io.github.artemdbondarenko.crawdad.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.AgentEvent;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.UserMessage;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Test;

/** The texts of a connection go to the agent one after another, off Jetty's thread, and stop with the connection. */
class ConversationThreadTest {

    /** An agent that holds its first answer until the test lets it go, and records every text it gets. */
    private static final class HeldAgent implements AgentAdapter {

        final List<String> texts = new CopyOnWriteArrayList<>();
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public String startSession() {
            return "s";
        }

        @Override
        public void sendMessage(String sessionId, String text, Consumer<AgentEvent> listener) {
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
    }

    private static Session session() {
        return (Session) Proxy.newProxyInstance(Session.class.getClassLoader(), new Class<?>[] {Session.class},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null);
    }

    @Test
    void textsQueuedWhenTheConnectionEndsAreNotSentToTheAgent() throws Exception {
        HeldAgent agent = new HeldAgent();
        CrawdadServer.Endpoint endpoint = new CrawdadServer.Endpoint(agent, new ConnectionRegistry(), "id",
                Schedulers.idle(), CrawdadServer.Heartbeat.DEFAULT);
        endpoint.onWebSocketOpen(session());

        // Jetty's thread is not held by the answer: both texts are taken at once.
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage("s", "first")));
        endpoint.onWebSocketText(ProtocolCodec.write(new UserMessage("s", "second")));
        assertThat(agent.firstStarted.await(5, TimeUnit.SECONDS)).isTrue();

        endpoint.onWebSocketClose(1001, "gone", org.eclipse.jetty.websocket.api.Callback.NOOP);
        agent.release.countDown();
        Thread.sleep(300);

        assertThat(agent.texts).containsExactly("first");
    }
}
