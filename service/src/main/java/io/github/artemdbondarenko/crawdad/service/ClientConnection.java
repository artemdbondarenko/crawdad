package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolCodec;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolException;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.service.changes.Changes;
import io.github.artemdbondarenko.crawdad.service.changes.ChangesClient;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.session.ChatClient;
import io.github.artemdbondarenko.crawdad.service.session.Chats;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import io.github.artemdbondarenko.crawdad.service.trust.TrustQuestion;
import io.github.artemdbondarenko.crawdad.service.trust.UnusableConfigurationException;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The service side of one WebSocket connection: reads the messages of the client and passes them to the
 * {@link Chats}, the settings, the trust in the folder and the {@link Changes} in it, and remembers which requests
 * for approval the client was sent ({@code SES-11}). A message it cannot accept gets an {@code error} reply; the
 * connection stays open.
 *
 * <p>The state is guarded by {@code this}; nothing but {@link #send} and registering with the chats is done while
 * holding it. Once {@link #end} has run, nothing more reaches the client.
 */
final class ClientConnection implements ChatClient, ChangesClient {

    /** The Markdown dialect of the one contract version there is ({@code MD-19}). */
    static final String MARKDOWN_VERSION = "1.0";

    private final Chats chats;
    private final NewChatMode newChats;
    private final Function<String, Optional<ProtocolMessage.Error>> setNewChatMode;
    private final FolderGate folder;
    private final Device device;
    private final Consumer<String> send;
    private final PairingAnswers pairingAnswers;
    private final Changes changes;
    /** The requests to confirm a new device this client was sent; guarded by {@code this}. */
    private final Set<String> pairingShown = new HashSet<>();
    /** Every request for approval this client was sent while it was open; guarded by {@code this}. */
    private final Set<Request> shown = new HashSet<>();
    /** What the owner was asked last; only the thread of the questions uses it. */
    private TrustQuestion question;
    /** The client has got {@code service.ready}. */
    private volatile boolean started;
    private volatile boolean ended;
    private volatile boolean revoked;

    private record Request(String sessionId, String requestId) {}

    /** Where the answers of a client to a request to confirm a new device go. */
    @FunctionalInterface
    interface PairingAnswers {

        /** Whether the answer of {@code device} counted: the wait is open and the device is active now. */
        boolean answer(Device device, String requestId, boolean confirm);
    }

    /**
     * {@code setNewChatMode} sets the mode of a new chat for the device of the connection and returns why it did
     * not, if so; {@code send} delivers one text frame to the client.
     */
    ClientConnection(Chats chats, NewChatMode newChats,
            Function<String, Optional<ProtocolMessage.Error>> setNewChatMode,
            FolderGate folder, Device device, Consumer<String> send) {
        this(chats, newChats, setNewChatMode, folder, device, send, (answering, requestId, confirm) -> false,
                Changes.none());
    }

    /**
     * As the other constructor, where nothing is counted; {@code pairingAnswers} takes the answers to requests to
     * confirm a new device.
     */
    ClientConnection(Chats chats, NewChatMode newChats,
            Function<String, Optional<ProtocolMessage.Error>> setNewChatMode,
            FolderGate folder, Device device, Consumer<String> send, PairingAnswers pairingAnswers,
            Changes changes) {
        this.changes = changes;
        this.pairingAnswers = pairingAnswers;
        this.chats = chats;
        this.newChats = newChats;
        this.setNewChatMode = setNewChatMode;
        this.folder = folder;
        this.device = device;
        this.send = send;
    }

    /**
     * Tells the client what the agent can do, its modes and whether the folder is trusted ({@code MSG-3}), then what
     * has changed in the folder ({@code CHG-11}).
     */
    void open() {
        folder.check();
        folder.greet(this::ready);
        if (started) {
            changes.connected(this);
            if (ended) {
                // The connection may have closed before the changes knew it.
                changes.disconnected(this);
            }
        }
    }

    private synchronized void ready(boolean folderTrusted) {
        if (ended) {
            return;
        }
        // Read and sent in one step with the start, so that every later change of it is told.
        send(new ProtocolMessage.ServiceReady(chats.canStop(), MARKDOWN_VERSION, ModeMessages.of(newChats.policy()),
                newChats.id(), newChats.resetId(), folderTrusted));
        started = true;
        chats.connected(this);
    }

    /** Tells the client that the folder became trusted or untrusted; before {@link #open} is done, that tells it. */
    synchronized void trustChanged(boolean now) {
        if (started) {
            send(new ProtocolMessage.FolderTrustChanged(now));
        }
    }

    /**
     * Tells the client the mode of a new chat and the last reset; one that has not been told any yet gets them from
     * {@link #open}.
     */
    synchronized void settingsChanged(String modeId, String resetId) {
        if (started) {
            send(new ProtocolMessage.SettingsChanged(modeId, resetId));
        }
    }

    /** Whether {@link #open} is done; before that, frames must wait for it. */
    boolean started() {
        return started;
    }

    /** The device was revoked: nothing this client asks for is done any more, also before the connection closes. */
    void revoke() {
        revoked = true;
    }

    /** The connection has closed: nothing more is sent to the client. Only the first call counts. */
    void end() {
        synchronized (this) {
            if (ended) {
                return;
            }
            ended = true;
        }
        chats.disconnected(this);
        changes.disconnected(this);
    }

    @Override
    public Device device() {
        return device;
    }

    @Override
    public boolean gone() {
        return ended || revoked;
    }

    /** Handles one text frame from the client, all of it on the calling thread. */
    void receive(String text) {
        receive(text, Runnable::run, Runnable::run);
    }

    /**
     * Handles one text frame from the client. An answer to a request and a stop are handled at once, on the calling
     * thread ({@code MSG-20}). What is about trust in the folder, which may wait for the adapter to list files, is
     * handed to {@code questions}, everything else to {@code work}; both run what they get in order. Call only once
     * {@link #started()}.
     */
    void receive(String text, Consumer<Runnable> work, Consumer<Runnable> questions) {
        ProtocolMessage message;
        try {
            message = ProtocolCodec.read(text);
        } catch (ProtocolException e) {
            send(ProtocolCodec.refusal(text, e.getMessage()));
            return;
        }
        switch (message) {
            case ProtocolMessage.ApprovalAnswer answer -> chats.answer(this, answer.sessionId(), answer.requestId(),
                    answer.optionId(), wasShown(answer));
            case ProtocolMessage.TurnStop stop -> chats.stop(this, stop.sessionId());
            case ProtocolMessage.SessionList list -> work.accept(() -> chats.list(this, list.cursor()));
            case ProtocolMessage.SessionOpen open -> work.accept(() -> chats.open(this, open.sessionId()));
            case ProtocolMessage.SessionClose close -> work.accept(() -> chats.close(this, close.sessionId()));
            case ProtocolMessage.SessionHistory history ->
                    work.accept(() -> chats.history(this, history.sessionId(), history.before()));
            case ProtocolMessage.UserMessage user -> work.accept(() -> {
                if (user.mainSessionId() != null) {
                    chats.createSubchat(this, user);
                } else if (user.draftId() != null) {
                    chats.create(this, user.draftId(), user.text(), user.pictures(), user.modeId());
                } else {
                    chats.text(this, user.sessionId(), user.text(), user.pictures(), user.modeId());
                }
            });
            case ProtocolMessage.SessionModeSet set ->
                    work.accept(() -> chats.setMode(this, set.sessionId(), set.modeId()));
            case ProtocolMessage.SessionRename rename ->
                    work.accept(() -> chats.rename(this, rename.sessionId(), rename.title()));
            case ProtocolMessage.SessionPinSet set ->
                    work.accept(() -> chats.pin(this, set.sessionId(), set.pinned()));
            case ProtocolMessage.SessionArchiveSet set ->
                    work.accept(() -> chats.archive(this, set.sessionId(), set.archived()));
            case ProtocolMessage.SessionDelete delete -> work.accept(() -> chats.delete(this, delete.sessionId(),
                    delete.state(), delete.lastTurnAt(), delete.subchats()));
            case ProtocolMessage.SettingsNewChatModeSet set ->
                    setNewChatMode.apply(set.modeId()).ifPresent(this::send);
            case ProtocolMessage.FolderTrustGet get -> questions.accept(() -> ask(get.cursor()));
            case ProtocolMessage.FolderTrustGive give -> questions.accept(
                    () -> folder.give(give, device).ifPresent(this::send));
            case ProtocolMessage.ChangesWatch watch -> work.accept(() -> changes.watch(this, watch.open()));
            case ProtocolMessage.ChangesList list -> work.accept(() -> changes.list(this, list));
            case ProtocolMessage.ChangesFile file -> work.accept(() -> changes.file(this, file));
            case ProtocolMessage.PairingAnswer answer -> {
                if (!wasShown(answer) || !pairingAnswers.answer(device, answer.requestId(), answer.confirm())) {
                    sendErrorOfNoChat(ErrorCode.PAIRING_REQUEST_CLOSED,
                            "The request to confirm a new device is closed");
                }
            }
            default -> send(ProtocolCodec.refusal(text, "Only the service sends this message"));
        }
    }

    private synchronized boolean wasShown(ProtocolMessage.PairingAnswer answer) {
        return pairingShown.contains(answer.requestId());
    }

    private synchronized boolean wasShown(ProtocolMessage.ApprovalAnswer answer) {
        return shown.contains(new Request(answer.sessionId(), answer.requestId()));
    }

    /** Sends a page of what the owner is asked to trust; without a cursor, of a new listing ({@code TRUST-6}). */
    private void ask(String cursor) {
        try {
            if (cursor == null) {
                question = null;
                question = folder.ask();
            }
            if (question == null) {
                sendErrorOfNoChat(ErrorCode.UNKNOWN_CURSOR, "Unknown cursor");
                return;
            }
            send(question.page(cursor));
        } catch (RepositoryConfigurationException e) {
            send(UnusableConfigurationException.errorOf(e));
        } catch (IllegalArgumentException e) {
            sendErrorOfNoChat(ErrorCode.UNKNOWN_CURSOR, e.getMessage());
        }
    }

    /** An error that is not about a chat, whose answer may be under way. */
    private void sendErrorOfNoChat(ErrorCode code, String text) {
        send(new ProtocolMessage.Error(null, code, text));
    }

    @Override
    public synchronized void send(ProtocolMessage message) {
        if (ended) {
            return;
        }
        if (message instanceof ProtocolMessage.PairingRequest request) {
            pairingShown.add(request.requestId());
        } else if (message instanceof ProtocolMessage.AgentApprovalRequest request) {
            shown.add(new Request(request.sessionId(), request.requestId()));
        } else if (message instanceof ProtocolMessage.SessionHistoryPage page) {
            page.entries().stream()
                    .filter(ProtocolMessage.TimelineEntry.Approval.class::isInstance)
                    .map(ProtocolMessage.TimelineEntry.Approval.class::cast)
                    .filter(request -> request.outcome() == null)
                    .forEach(request -> shown.add(new Request(page.sessionId(), request.requestId())));
        }
        send.accept(ProtocolCodec.write(message));
    }
}
