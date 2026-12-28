package io.github.artemdbondarenko.crawdad.service.pictures;

import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler.KeyedDevice;
import io.github.artemdbondarenko.crawdad.service.pairing.Site;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Opened;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Place;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.Refusal;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore.RefusedException;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.io.ByteBufferPool;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.Promise;

/**
 * The requests with pictures ({@code PIC-9}): {@code PUT /pictures/<id>} sends one for a message,
 * {@code GET /pictures/<session_id>/<id>} shows one of a chat. Everything that can refuse a request is checked before
 * its body is read ({@code PIC-10}). Every other path goes to the wrapped handler.
 *
 * <p>A picture, its id and its address never get into the log ({@code LOG-10}).
 */
public final class PicturesHandler extends Handler.Wrapper {

    private static final Logger LOG = System.getLogger(PicturesHandler.class.getName());
    private static final String PREFIX = "/pictures/";

    private final PictureStore store;
    private final Predicate<String> isShown;
    private final DeviceRegistry devices;
    private final Function<Connector, Site> sites;
    private final WarningAggregator warnings = new WarningAggregator(LOG);

    /**
     * {@code isShown} tells whether a client may see the chat with this id; {@code sites} gives the site of the
     * connector a request arrived on.
     */
    public PicturesHandler(Handler next, PictureStore store, Predicate<String> isShown, DeviceRegistry devices,
            Function<Connector, Site> sites) {
        super(next);
        this.store = Objects.requireNonNull(store, "store");
        this.isShown = Objects.requireNonNull(isShown, "isShown");
        this.devices = Objects.requireNonNull(devices, "devices");
        this.sites = Objects.requireNonNull(sites, "sites");
    }

    /** It reads and writes files, so Jetty must not call this on a selector thread. */
    @Override
    public InvocationType getInvocationType() {
        return InvocationType.BLOCKING;
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        String path = Request.getPathInContext(request);
        if (!path.startsWith(PREFIX)) {
            return super.handle(request, response, callback);
        }
        response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
        Optional<Device> device = admit(request, response, callback);
        if (device.isEmpty()) {
            return true;
        }
        String name = path.substring(PREFIX.length());
        int slash = name.indexOf('/');
        HttpMethod expected = slash < 0 ? HttpMethod.PUT : HttpMethod.GET;
        if (!expected.is(request.getMethod())) {
            response.getHeaders().put(HttpHeader.ALLOW, expected.asString());
            empty(response, callback, 405);
        } else if (slash < 0) {
            take(device.get(), name, request, response, callback);
        } else {
            show(name.substring(0, slash), name.substring(slash + 1), request, response, callback);
        }
        return true;
    }

    /** The device the request comes from; when it is not from a page of this address and a paired device, answers it. */
    private Optional<Device> admit(Request request, Response response, Callback callback) {
        Site site = sites.apply(request.getConnectionMetaData().getConnector());
        String address = Request.getRemoteAddr(request);
        String origin = request.getHeaders().get(HttpHeader.ORIGIN);
        String host = request.getHeaders().get(HttpHeader.HOST);
        // A browser leaves Origin out when a page shows a picture of its own address.
        boolean allowed = HttpMethod.GET.is(request.getMethod()) ? site.guard().allowsWithoutOrigin(origin, host)
                : site.guard().allows(origin, host);
        if (!allowed) {
            warnings.warn(address, "Picture refused: Origin={0}, Host={1}", origin, host);
            error(response, callback, 403, "forbidden");
            return Optional.empty();
        }
        Optional<Device> device = PairingHandler.deviceOf(request, site, devices).map(KeyedDevice::device);
        if (device.isEmpty()) {
            warnings.warn(address, "Picture refused: no valid device key");
            error(response, callback, 401, "not_paired");
        }
        return device;
    }

    private void take(Device device, String id, Request request, Response response, Callback callback) {
        long length = request.getLength();
        if (!PictureStore.isId(id)) {
            error(response, callback, 400, "invalid");
            return;
        }
        if (length < 0) {
            error(response, callback, 411, "invalid");
            return;
        }
        if (length > PictureStore.MAX_BYTES) {
            error(response, callback, 413, "too_large");
            return;
        }
        Place place;
        try {
            place = store.reserve(device.id(), id, length);
        } catch (RefusedException e) {
            refuse(device, e.refusal(), response, callback);
            return;
        }
        // The rest runs once the whole body is in; a slow sender holds a connection and its place, never a thread.
        Content.Source.asByteArrayAsync(request, PictureStore.MAX_BYTES,
                Promise.Invocable.from(InvocationType.BLOCKING, (content, failure) -> {
                    Runnable answer;
                    try {
                        answer = failure != null ? () -> error(response, callback, 400, "invalid")
                                : keep(device, place, content, response, callback);
                    } finally {
                        // Before the answer, so that the place is free for whatever the client sends next.
                        store.release(place);
                    }
                    answer.run();
                }));
    }

    /** Keeps the picture if it can be; returns what answers the request. */
    private Runnable keep(Device device, Place place, byte[] content, Response response, Callback callback) {
        Optional<PictureHeader> header = PictureHeader.read(content);
        if (header.isEmpty()) {
            return () -> error(response, callback, 400, "invalid");
        }
        if (Math.max(header.get().width(), header.get().height()) > PictureStore.MAX_SIDE) {
            return () -> error(response, callback, 413, "too_large");
        }
        try {
            // Again, since the body took its time to come (PIC-10).
            boolean kept = devices.isActive(device.id()) && store.keep(place, header.get(), content);
            return kept ? () -> empty(response, callback, 204) : () -> error(response, callback, 401, "not_paired");
        } catch (RefusedException e) {
            return () -> refuse(device, e.refusal(), response, callback);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.WARNING, "A picture cannot be kept: {0}, {1} bytes: {2}", LogText.safe(device.name()),
                    String.valueOf(content.length), PictureStore.kind(e));
            return () -> error(response, callback, 500, "failed");
        }
    }

    private void refuse(Device device, Refusal refusal, Response response, Callback callback) {
        switch (refusal) {
            case EXISTS -> error(response, callback, 409, "exists");
            case TOO_MANY_NEW -> {
                warnings.warn(device.name(), "Picture refused: the device has too many without a message");
                error(response, callback, 429, "busy");
            }
            case NO_SPACE -> {
                warnings.warn(device.name(), "Picture refused: all pictures together have reached their limit");
                error(response, callback, 507, "full");
            }
            case DISK_FULL -> {
                warnings.warn(device.name(), "Picture refused: the disk is full");
                error(response, callback, 507, "full");
            }
        }
    }

    private void show(String sessionId, String id, Request request, Response response, Callback callback) {
        Optional<Opened> found = Optional.empty();
        if (isShown.test(sessionId)) {
            try {
                found = store.read(sessionId, id);
            } catch (IOException e) {
                LOG.log(Level.WARNING, "A picture cannot be read: chat {0}: {1}", sessionId, PictureStore.kind(e));
            }
        }
        if (found.isEmpty()) {
            empty(response, callback, 404);
            return;
        }
        Opened picture = found.get();
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, picture.type());
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, picture.bytes());
        response.getHeaders().put("Cross-Origin-Resource-Policy", "same-origin");
        ByteBufferPool.Sized buffers = new ByteBufferPool.Sized(request.getComponents().getByteBufferPool());
        Content.copy(Content.Source.from(buffers, picture.content()), response, callback);
    }

    private static void empty(Response response, Callback callback, int status) {
        response.setStatus(status);
        response.write(true, null, callback);
    }

    /** {@code error} is one of the words of {@code PIC-11}. */
    private static void error(Response response, Callback callback, int status, String error) {
        byte[] content = ("{\"error\":\"" + error + "\"}").getBytes(StandardCharsets.US_ASCII);
        response.setStatus(status);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.length);
        response.write(true, ByteBuffer.wrap(content), callback);
    }
}
