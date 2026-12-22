package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Predicate;

/**
 * The recordings the service holds: one of a device and four in all, recognized one at a time in the order their
 * sound came ({@code SPEECH-6}). A place is taken before the sound is read, so that what is held stays limited.
 *
 * <p>A revocation reaches it under the monitor of the device registry, and it asks that registry about devices, so it
 * never asks while it holds its own monitor.
 */
final class SpeechQueue implements AutoCloseable {

    static final int MAX_RECORDINGS = 4;

    /** The place of one recording; everything that changes is guarded by the queue. */
    static final class Place {

        private final String device;
        private final String id;
        private final CompletableFuture<String> text = new CompletableFuture<>();
        /** Null before the sound came, and once the recognizer has it (SPEECH-9). */
        private byte[] sound;
        private CompletableFuture<String> work;
        private boolean cancelled;

        private Place(String device, String id) {
            this.device = device;
            this.id = id;
        }
    }

    private final Recognizer recognizer;
    private final Predicate<String> isActive;
    private final Executor threads;

    private final List<Place> places = new ArrayList<>();
    private final Queue<Place> waiting = new ArrayDeque<>();
    private Place working;
    private boolean closed;

    /**
     * {@code isActive} tells whether a device is still paired; {@code threads} runs what follows a recording, so that
     * neither the recognizer nor whoever cancels waits for it.
     */
    SpeechQueue(Recognizer recognizer, Predicate<String> isActive, Executor threads) {
        this.recognizer = Objects.requireNonNull(recognizer, "recognizer");
        this.isActive = Objects.requireNonNull(isActive, "isActive");
        this.threads = Objects.requireNonNull(threads, "threads");
    }

    /** Whether a recording of the device would get a place now. */
    synchronized boolean hasPlaceFor(String device) {
        return !closed && places.size() < MAX_RECORDINGS
                && places.stream().noneMatch(place -> place.device.equals(device));
    }

    /** Loads the recognizer for a recording that is expected soon; returns at once. */
    void prepare() {
        recognizer.prepare();
    }

    /** Takes a place for a recording whose sound is about to be read; empty when a limit is reached. */
    synchronized Optional<Place> take(String device, String id) {
        if (!hasPlaceFor(device)) {
            return Optional.empty();
        }
        Place place = new Place(device, id);
        places.add(place);
        return Optional.of(place);
    }

    /** Gives the place back when its sound did not come. */
    synchronized void release(Place place) {
        places.remove(place);
    }

    /**
     * Recognizes the sound once its turn comes, and gives the place back.
     *
     * @return the text, empty when there was no speech; fails with {@link CancellationException} or
     *     {@link RecognizerException}, and completes on one of the threads of the queue
     */
    CompletableFuture<String> recognize(Place place, byte[] sound) {
        synchronized (this) {
            if (closed) {
                place.cancelled = true;
            }
            if (!place.cancelled) {
                place.sound = sound;
                waiting.add(place);
            }
        }
        if (isCancelled(place)) {
            finish(place, null, new CancellationException());
        }
        threads.execute(this::startNext);
        return place.text;
    }

    private synchronized boolean isCancelled(Place place) {
        return place.cancelled;
    }

    /** Gives the recognizer the next recording, unless it has one. */
    private void startNext() {
        while (true) {
            Place next;
            synchronized (this) {
                if (working != null || waiting.isEmpty()) {
                    return;
                }
                next = waiting.remove();
                working = next;
            }
            // Again, since the key was checked before the sound came (SPEECH-8).
            boolean active = isActive.test(next.device);
            CompletableFuture<String> work = null;
            synchronized (this) {
                if (active && !next.cancelled) {
                    work = recognizer.recognize(next.sound);
                    next.work = work;
                }
                next.sound = null;
            }
            if (work != null) {
                work.whenCompleteAsync((text, failure) -> {
                    finish(next, text, failure);
                    startNext();
                }, threads);
                return;
            }
            finish(next, null, new CancellationException());
        }
    }

    private void finish(Place place, String text, Throwable failure) {
        boolean cancelled;
        synchronized (this) {
            places.remove(place);
            if (working == place) {
                working = null;
            }
            cancelled = place.cancelled;
        }
        if (cancelled) {
            // Also when the text was ready.
            place.text.completeExceptionally(new CancellationException());
        } else if (failure != null) {
            place.text.completeExceptionally(failure instanceof CompletionException ? failure.getCause() : failure);
        } else {
            place.text.complete(text);
        }
    }

    /** Drops the recording of the device with that id, if there is one ({@code SPEECH-7}). */
    void cancel(String device, String id) {
        cancel(place -> place.device.equals(device) && place.id.equals(id));
    }

    /** Drops the recordings of devices that are not paired any more ({@code SPEECH-8}); never waits and never throws. */
    void dropRevoked() {
        List<String> devices;
        synchronized (this) {
            devices = places.stream().map(place -> place.device).toList();
        }
        List<String> revoked = devices.stream().filter(isActive.negate()).toList();
        cancel(place -> revoked.contains(place.device));
    }

    /**
     * A recording whose sound is still coming keeps its place until it came: otherwise a device could send and cancel
     * without an end, and the service would hold all of it.
     */
    private void cancel(Predicate<Place> which) {
        List<Place> dropped = new ArrayList<>();
        List<CompletableFuture<String>> stopped = new ArrayList<>();
        synchronized (this) {
            for (Place place : places) {
                if (!which.test(place) || place.cancelled) {
                    continue;
                }
                place.cancelled = true;
                if (waiting.remove(place)) {
                    place.sound = null;
                    dropped.add(place);
                } else if (place.work != null) {
                    stopped.add(place.work);
                }
            }
        }
        dropped.forEach(place -> threads.execute(() -> finish(place, null, new CancellationException())));
        stopped.forEach(work -> work.cancel(false));
    }

    /** Drops everything and stops the recognizer. */
    @Override
    public void close() {
        synchronized (this) {
            closed = true;
        }
        cancel(place -> true);
        recognizer.close();
    }
}
