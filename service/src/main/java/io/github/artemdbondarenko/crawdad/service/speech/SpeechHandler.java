package io.github.artemdbondarenko.crawdad.service.speech;

import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler.KeyedDevice;
import io.github.artemdbondarenko.crawdad.service.pairing.Site;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException;
import io.github.artemdbondarenko.crawdad.service.speech.Recognizer.RecognizerException.Kind;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechQueue.Place;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.Promise;
import tools.jackson.databind.json.JsonMapper;

/**
 * The requests with sound ({@code SPEECH-1}): {@code POST /speech} asks whether a recording can be recognized,
 * {@code PUT /speech/<id>} recognizes one, {@code DELETE /speech/<id>} cancels it. Everything that can refuse a
 * request is checked before its body is read ({@code SPEECH-4}). Every other path goes to the wrapped handler.
 *
 * <p>Sound, text and the id of a recording never get into the log ({@code LOG-9}).
 */
public final class SpeechHandler extends Handler.Wrapper implements AutoCloseable {

    public static final String PATH = "/speech";

    private static final Logger LOG = System.getLogger(SpeechHandler.class.getName());
    private static final Pattern ID = Pattern.compile("[0-9a-f]{16,64}");
    private static final String SOUND_TYPE = "application/octet-stream";
    private static final int BYTES_PER_SECOND = Pieces.RATE * 2;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BooleanSupplier installed;
    private final DeviceRegistry devices;
    private final Function<Connector, Site> sites;
    private final SpeechQueue queue;
    private final WarningAggregator warnings = new WarningAggregator(LOG);

    /**
     * {@code sites} gives the site of the connector a request arrived on. The recognizer of {@code speech} is closed with
     * the handler.
     */
    public SpeechHandler(Handler next, Speech speech, DeviceRegistry devices, Function<Connector, Site> sites) {
        super(next);
        this.installed = speech.installed();
        this.devices = Objects.requireNonNull(devices, "devices");
        this.sites = Objects.requireNonNull(sites, "sites");
        this.queue = new SpeechQueue(speech.recognizer(), devices::isActive,
                task -> Thread.ofVirtual().name("crawdad-speech").start(task));
    }

    /** The registry may be writing its file while a key is checked, so Jetty must not call this on a selector thread. */
    @Override
    public InvocationType getInvocationType() {
        return InvocationType.BLOCKING;
    }

    /** Drops the recordings of revoked devices ({@code SPEECH-8}); called under the monitor of the registry. */
    public void dropRevoked() {
        queue.dropRevoked();
    }

    /** Drops every recording and stops the recognizer. */
    @Override
    public void close() {
        queue.close();
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        String path = Request.getPathInContext(request);
        boolean ask = path.equals(PATH);
        if (!ask && !path.startsWith(PATH + "/")) {
            return super.handle(request, response, callback);
        }
        response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
        Optional<Device> device = admit(request, response, callback);
        if (device.isEmpty()) {
            return true;
        }
        String method = request.getMethod();
        if (ask ? !HttpMethod.POST.is(method) : !HttpMethod.PUT.is(method) && !HttpMethod.DELETE.is(method)) {
            response.getHeaders().put(HttpHeader.ALLOW, ask ? "POST" : "PUT, DELETE");
            empty(response, callback, 405);
        } else if (ask) {
            ask(device.get(), response, callback);
        } else if (HttpMethod.PUT.is(method)) {
            recognize(device.get(), path.substring(PATH.length() + 1), request, response, callback);
        } else {
            cancel(device.get(), path.substring(PATH.length() + 1), response, callback);
        }
        return true;
    }

    /** The device the request comes from; when it is not from a page of this address and a paired device, answers it. */
    private Optional<Device> admit(Request request, Response response, Callback callback) {
        Site site = sites.apply(request.getConnectionMetaData().getConnector());
        String address = Request.getRemoteAddr(request);
        String origin = request.getHeaders().get(HttpHeader.ORIGIN);
        String host = request.getHeaders().get(HttpHeader.HOST);
        if (!site.guard().allows(origin, host)) {
            warnings.warn(address, "Speech refused: Origin={0}, Host={1}", origin, host);
            error(response, callback, 403, "forbidden");
            return Optional.empty();
        }
        Optional<Device> device = PairingHandler.deviceOf(request, site, devices).map(KeyedDevice::device);
        if (device.isEmpty()) {
            warnings.warn(address, "Speech refused: no valid device key");
            error(response, callback, 401, "not_paired");
        }
        return device;
    }

    private void ask(Device device, Response response, Callback callback) {
        if (!installed.getAsBoolean()) {
            error(response, callback, 503, "not_installed");
        } else if (!queue.hasPlaceFor(device.id())) {
            error(response, callback, 429, "busy");
        } else {
            // Loads while the owner speaks (SPEECH-2).
            queue.prepare();
            empty(response, callback, 204);
        }
    }

    private void cancel(Device device, String id, Response response, Callback callback) {
        if (!ID.matcher(id).matches()) {
            error(response, callback, 400, "invalid");
            return;
        }
        queue.cancel(device.id(), id);
        empty(response, callback, 204);
    }

    private void recognize(Device device, String id, Request request, Response response, Callback callback) {
        if (!installed.getAsBoolean()) {
            error(response, callback, 503, "not_installed");
            return;
        }
        Optional<Place> taken = queue.take(device.id(), id);
        if (taken.isEmpty()) {
            error(response, callback, 429, "busy");
            return;
        }
        Place place = taken.get();
        int refusal = refusal(id, request);
        if (refusal != 0) {
            queue.release(place);
            error(response, callback, refusal, "invalid");
            return;
        }
        // The rest runs once the whole body is in; a slow sender holds a connection and its place, never a thread.
        Content.Source.asByteArrayAsync(request, Frames.MAX_CONTENT, Promise.Invocable.from(InvocationType.BLOCKING,
                (sound, failure) -> {
                    if (failure != null || sound.length % 2 != 0) {
                        queue.release(place);
                        error(response, callback, 400, "invalid");
                        return;
                    }
                    // From now on the connection is silent because the service works (SPEECH-10).
                    request.addIdleTimeoutListener(timeout -> false);
                    long begun = System.nanoTime();
                    double seconds = (double) sound.length / BYTES_PER_SECOND;
                    queue.recognize(place, sound).whenComplete((text, reason) -> {
                        try {
                            answer(device, seconds, begun, text, reason, response, callback);
                        } catch (RuntimeException e) {
                            callback.failed(e);
                        }
                    });
                }));
    }

    /** The status that refuses a recording for its headers or its id, or 0. */
    private static int refusal(String id, Request request) {
        long length = request.getLength();
        if (length < 0) {
            return 411;
        }
        if (length > Frames.MAX_CONTENT) {
            return 413;
        }
        boolean right = length % 2 == 0 && ID.matcher(id).matches()
                && SOUND_TYPE.equalsIgnoreCase(request.getHeaders().get(HttpHeader.CONTENT_TYPE));
        return right ? 0 : 400;
    }

    private void answer(Device device, double seconds, long begun, String text, Throwable reason, Response response,
            Callback callback) {
        String name = LogText.safe(device.name());
        String length = String.format(Locale.ROOT, "%.1f", seconds);
        // Again, since recognizing took its time (SPEECH-8).
        if (!devices.isActive(device.id())) {
            error(response, callback, 401, "not_paired");
        } else if (reason == null) {
            LOG.log(Level.INFO, "Recording recognized: {0}, {1} s of sound in {2} ms", name, length,
                    String.valueOf((System.nanoTime() - begun) / 1_000_000));
            json(response, callback, 200, Map.of("text", text));
        } else if (reason instanceof CancellationException) {
            error(response, callback, 409, "cancelled");
        } else if (reason instanceof RecognizerException known && known.kind() == Kind.NOT_INSTALLED) {
            warnings.warn("the recognizer", "A file is missing or does not match its checksum: {0}",
                    known.damagedFile().orElse(""));
            error(response, callback, 503, "not_installed");
        } else {
            // Any other exception is named by its kind only: its message may quote the text.
            LOG.log(Level.WARNING, "Recording not recognized: {0}, {1} s of sound: {2}", name, length,
                    reason instanceof RecognizerException known ? known.getMessage()
                            : reason.getClass().getSimpleName());
            error(response, callback, 500, "failed");
        }
    }

    private static void empty(Response response, Callback callback, int status) {
        response.setStatus(status);
        response.write(true, null, callback);
    }

    private static void error(Response response, Callback callback, int status, String error) {
        json(response, callback, status, Map.of("error", error));
    }

    private static void json(Response response, Callback callback, int status, Map<String, String> body) {
        byte[] content = JSON.writeValueAsBytes(body);
        response.setStatus(status);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.length);
        response.write(true, ByteBuffer.wrap(content), callback);
    }
}
