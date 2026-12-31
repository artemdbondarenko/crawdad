package io.github.artemdbondarenko.crawdad.service.session;

import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The deletion of one chat that is under way, or waits for those of its group before it ({@code SES-42}). That of a
 * subchat may be a part of the deletion of its main chat, and then goes on for those who asked for that one too
 * ({@code SES-53}). Who asks changes under the monitor of the chat asked for, and is read without it.
 */
final class Deletion {

    /** Why a chat stays: {@code code} and {@code text} for those who asked, {@code why} for the log. */
    record Failure(ErrorCode code, String text, String why) {}

    /** Every device that asked was revoked: nobody is left to be told ({@code SES-43}). */
    static final Failure REVOKED = new Failure(null, null, "the device was revoked");
    /** A turn has started in a subchat while the deletion of the group was given up. */
    static final Failure CHANGED = new Failure(ErrorCode.CHAT_CHANGED,
            "A turn has started in a subchat; look at it and delete the chat again", "a turn has started in a subchat");
    /** The service stops, which is no failure of the deletion. */
    static final Failure STOPPED = new Failure(null, null, null);

    private final Consumer<Deletion> erase;
    private final List<ChatClient> askers = new CopyOnWriteArrayList<>();
    /** The names of the devices that asked, also of one revoked since. */
    private final List<String> devices = new CopyOnWriteArrayList<>();
    private final AtomicBoolean started = new AtomicBoolean();
    private final CompletableFuture<Failure> over = new CompletableFuture<>();
    /** The deletion of the main chat, null when the chat is deleted alone. */
    private volatile Deletion ofGroup;

    /** {@code erase} deletes the chat of this deletion on a thread of its own and calls {@link #end}. */
    Deletion(Consumer<Deletion> erase) {
        this.erase = erase;
    }

    void askedBy(ChatClient client) {
        askers.add(client);
        devices.add(client.device().name());
    }

    void revoked(Predicate<Device> revoked) {
        askers.removeIf(client -> revoked.test(client.device()));
    }

    /** Those who asked for this very chat. */
    List<ChatClient> askers() {
        return askers;
    }

    void partOf(Deletion main) {
        ofGroup = main;
    }

    boolean isPart() {
        return ofGroup != null;
    }

    boolean isWanted() {
        Deletion main = ofGroup;
        return !askers.isEmpty() || main != null && main.isWanted();
    }

    /** The devices that asked, for the log. */
    String askedOn() {
        Deletion main = ofGroup;
        return Stream.concat(main == null ? Stream.empty() : main.devices.stream(), devices.stream())
                .distinct().map(LogText::safe).collect(Collectors.joining(", "));
    }

    boolean hasStarted() {
        return started.get();
    }

    /** Begins to delete the chat, unless that has begun; completes with null when it is gone, or with why it stays. */
    CompletableFuture<Failure> start() {
        if (started.compareAndSet(false, true)) {
            erase.accept(this);
        }
        return over;
    }

    /** Not to be called with the monitor of a chat: the deletion of the group goes on from here. */
    void end(Failure failure) {
        over.complete(failure);
    }
}
