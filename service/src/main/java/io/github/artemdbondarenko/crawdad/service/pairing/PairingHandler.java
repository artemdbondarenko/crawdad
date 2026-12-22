package io.github.artemdbondarenko.crawdad.service.pairing;

import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry.NewDevice;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.io.EndPoint;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.Promise;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /pair} exchanges the pairing code for a device key in a cookie: at once for the first device the
 * service ever has, and for any other only once a paired device confirms it, while the request waits without holding
 * a thread. {@code GET /device} tells
 * whether that key works on this address and renews the cookie. Each connector is a {@link Site}: its
 * guard is checked before anything else, and a key works only on the site it was issued on. Every
 * other path goes to the wrapped handler.
 */
public final class PairingHandler extends Handler.Wrapper {

    public static final String PAIR_PATH = "/pair";
    public static final String DEVICE_PATH = "/device";

    /** The largest body of {@code POST /pair} that is read; a larger one is a wrong attempt. */
    static final int MAX_BODY = 1024;

    private static final Logger LOG = System.getLogger(PairingHandler.class.getName());
    private static final Pattern CODE = Pattern.compile("[0-9]{6}");
    private static final Pattern CHECK = Pattern.compile("[A-Z]{4}");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    /** A device and the key it presented, which renews its cookie. */
    public record KeyedDevice(Device device, String key) {

        /** Keeps the key out of logs and error messages. */
        @Override
        public String toString() {
            return "KeyedDevice[device=" + device + ", key=<hidden>]";
        }
    }

    /**
     * A wait for a confirmation that a new device opened: {@code name} is the name the device will get and
     * {@code userAgent} its raw {@code User-Agent}, null when it sent none. {@code ended} completes once, before the
     * new device is answered.
     */
    public record Confirmation(PairingCodes.Attempt.Waiting waiting, String name, String userAgent,
            CompletableFuture<Ended> ended) {}

    /**
     * How a wait ended, as {@code pairing.closed} names it, {@code confirmed} only once the device is saved; {@code name}
     * is the name the device was saved under, or the one it would have got.
     */
    public record Ended(String outcome, String name) {}

    /** The code and the check value of a body of {@code POST /pair} that has exactly these two. */
    private record Entered(String code, String check) {

        /** Keeps the code out of logs and error messages. */
        @Override
        public String toString() {
            return "Entered[code=<hidden>, check=" + check + "]";
        }
    }

    private final PairingCodes codes;
    private final DeviceRegistry devices;
    private final Function<Connector, Site> sites;
    private final Consumer<Confirmation> askToConfirm;
    private final WarningAggregator warnings = new WarningAggregator(LOG);

    /**
     * {@code sites} gives the site of the connector a request arrived on; {@code askToConfirm} learns of each wait
     * for a confirmation as it opens, to ask the clients of active devices.
     */
    public PairingHandler(Handler next, PairingCodes codes, DeviceRegistry devices, Function<Connector, Site> sites,
            Consumer<Confirmation> askToConfirm) {
        super(next);
        this.codes = Objects.requireNonNull(codes, "codes");
        this.devices = Objects.requireNonNull(devices, "devices");
        this.sites = Objects.requireNonNull(sites, "sites");
        this.askToConfirm = Objects.requireNonNull(askToConfirm, "askToConfirm");
    }

    /**
     * Writing the registry blocks, so Jetty must not call this on a selector thread. The body of
     * {@code POST /pair} is read without blocking: a slow sender holds a connection, never a thread.
     */
    @Override
    public InvocationType getInvocationType() {
        return InvocationType.BLOCKING;
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        String path = Request.getPathInContext(request);
        if (path.equals(PAIR_PATH)) {
            response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
            pair(request, response, callback);
            return true;
        }
        if (path.equals(DEVICE_PATH)) {
            response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
            device(request, response, callback);
            return true;
        }
        return super.handle(request, response, callback);
    }

    private void pair(Request request, Response response, Callback callback) {
        if (!HttpMethod.POST.is(request.getMethod())) {
            methodNotAllowed(HttpMethod.POST, response, callback);
            return;
        }
        Site site = sites.apply(request.getConnectionMetaData().getConnector());
        String address = Request.getRemoteAddr(request);
        String origin = request.getHeaders().get(HttpHeader.ORIGIN);
        String host = request.getHeaders().get(HttpHeader.HOST);
        // A foreign page is refused before the code is looked at, so it cannot spend the owner's attempts.
        if (!site.guard().allows(origin, host)) {
            warnings.warn(address, "Pairing refused: Origin={0}, Host={1}", origin, host);
            json(response, callback, 403, Map.of("error", "forbidden"));
            return;
        }
        // The rest runs once the whole body is in, on a thread of the pool; nothing waits for it meanwhile.
        Content.Source.asByteArrayAsync(request, MAX_BODY, Promise.Invocable.from(InvocationType.BLOCKING,
                (body, failure) -> {
                    try {
                        exchange(request, response, callback, site, address, body == null ? null : codeIn(body));
                    } catch (RuntimeException e) {
                        callback.failed(e);
                    }
                }));
    }

    /**
     * Exchanges the {@code entered} code, null when the body was not {@code {"code":"123456","check":"ABCD"}}, too
     * large or not read to the end; anything else still counts as a wrong attempt.
     */
    private void exchange(Request request, Response response, Callback callback, Site site, String address,
            Entered entered) {
        // "" never matches a code.
        String code = entered == null ? "" : entered.code();
        PairingCodes.Attempt attempt = devices.everHeld() && entered != null
                ? codes.attemptWithConfirmation(code, entered.check(), address)
                : codes.attempt(code, address);
        String userAgent = request.getHeaders().get(HttpHeader.USER_AGENT);
        switch (attempt) {
            case PairingCodes.Attempt.Accepted accepted -> {
                String name = accepted.requestedName().orElseGet(() -> nameFor(userAgent));
                pairNow(response, callback, site, address, userAgent, name, accepted::paired, accepted::failed, null,
                        how -> {});
            }
            case PairingCodes.Attempt.Waiting waiting -> await(request, response, callback, site, userAgent, waiting);
            case PairingCodes.Attempt.Rejected rejected -> {
                warnings.warn(address, "Wrong pairing code");
                json(response, callback, 401, Map.of("error", "invalid_code"));
            }
        }
    }

    /**
     * Holds the request until the wait of {@code waiting} ends, without a thread: the answer is written by whoever
     * ends it, or on a thread of the pool when a device confirms, since saving the device blocks.
     */
    private void await(Request request, Response response, Callback callback, Site site, String userAgent,
            PairingCodes.Attempt.Waiting waiting) {
        String address = waiting.address();
        String name = waiting.requestedName().orElseGet(() -> nameFor(userAgent));
        CompletableFuture<Ended> ended = new CompletableFuture<>();
        // A page that waits says nothing; its connection must not be closed for that (PAIR-22).
        request.addIdleTimeoutListener(timeout -> false);
        request.addFailureListener(failure -> waiting.left());
        // Jetty reads nothing more of a request whose body is in, so it would not see the page go away; the wait
        // watches the connection itself, and closes it after the answer so that Jetty never reads it again.
        response.getHeaders().put(HttpHeader.CONNECTION, "close");
        watchForLeaving(request.getConnectionMetaData().getConnection().getEndPoint(), waiting::left);
        waiting.decision().whenCompleteAsync((decision, failure) -> {
            try {
                switch (decision) {
                    case PairingCodes.Decision.Confirmed confirmed -> pairNow(response, callback, site, address,
                            userAgent, name, waiting::paired, waiting::failed, confirmed.device(), ended::complete);
                    case PairingCodes.Decision.Declined declined -> {
                        notPaired(name, address, "declined on " + LogText.safe(declined.device()));
                        ended.complete(new Ended("declined", name));
                        json(response, callback, 403, Map.of("error", "declined"));
                    }
                    case PairingCodes.Decision.Unconfirmed unconfirmed -> {
                        notPaired(name, address, "the term of the code ended");
                        ended.complete(new Ended("expired", name));
                        json(response, callback, 403, Map.of("error", "not_confirmed"));
                    }
                    case PairingCodes.Decision.NoConfirmer noConfirmer -> {
                        notPaired(name, address, "no device was left to confirm it");
                        ended.complete(new Ended("no_confirmer", name));
                        json(response, callback, 403, Map.of("error", "not_confirmed"));
                    }
                    case PairingCodes.Decision.Left left -> {
                        notPaired(name, address, "the new device left");
                        ended.complete(new Ended("left", name));
                        callback.failed(new IOException("The new device left"));
                    }
                }
            } catch (RuntimeException e) {
                ended.complete(new Ended("failed", name));
                callback.failed(e);
            }
        }, request.getComponents().getExecutor());
        askToConfirm.accept(new Confirmation(waiting, name, userAgent, ended));
        // A code entered after the last device was revoked has nobody to ask.
        if (!devices.hasActive()) {
            codes.noConfirmer();
        }
    }

    /**
     * Runs {@code left} once the other end closes or breaks the connection. Anything it sends meanwhile is dropped:
     * a page that waits sends nothing, and the connection closes after the answer.
     */
    private static void watchForLeaving(EndPoint endPoint, Runnable left) {
        endPoint.tryFillInterested(Callback.from(() -> {
            try {
                if (endPoint.fill(ByteBuffer.allocate(256).flip()) < 0) {
                    left.run();
                } else {
                    watchForLeaving(endPoint, left);
                }
            } catch (IOException e) {
                left.run();
            }
        }, failure -> left.run()));
    }

    private static void notPaired(String name, String address, String how) {
        LOG.log(Level.INFO, "Pairing ended without a device: {0} from {1}, {2}", LogText.safe(name),
                LogText.safe(address), how);
    }

    /**
     * Adds the device and answers with its key; {@code confirmedOn} names the device that confirmed it, null when
     * none had to. {@code ended} learns how it ended before the answer is written.
     */
    private void pairNow(Response response, Callback callback, Site site, String address, String userAgent,
            String name, Paired paired, Runnable failed, String confirmedOn, Consumer<Ended> ended) {
        boolean reported = false;
        try {
            NewDevice added;
            try {
                added = devices.add(name, site.listener());
            } catch (IOException | RuntimeException e) {
                // The cause names the file, never the key or the code.
                LOG.log(Level.ERROR, "Could not save the device paired from " + LogText.safe(address), e);
                // Before the answer, as on success: the client must not learn the result ahead of crawdad pair.
                failed.run();
                reported = true;
                ended.accept(new Ended("failed", name));
                json(response, callback, 500, Map.of("error", "server_error"));
                return;
            }
            String saved = added.device().name();
            paired.paired(saved, address, userAgent);
            reported = true;
            if (confirmedOn == null) {
                LOG.log(Level.INFO, "Device paired: {0} from {1}", LogText.safe(saved), LogText.safe(address));
            } else {
                LOG.log(Level.INFO, "Device paired: {0} from {1}, confirmed on {2}", LogText.safe(saved),
                        LogText.safe(address), LogText.safe(confirmedOn));
            }
            ended.accept(new Ended("confirmed", saved));
            response.getHeaders().add(HttpHeader.SET_COOKIE, site.setCookie(added.key()));
            response.setStatus(204);
            response.write(true, null, callback);
        } finally {
            // Whatever went wrong, the waiting crawdad pair learns that this code ended.
            if (!reported) {
                failed.run();
            }
        }
    }

    /** How a saved device is reported to the waiting {@code crawdad pair}. */
    @FunctionalInterface
    private interface Paired {
        void paired(String name, String address, String userAgent);
    }

    /**
     * The code and the check value of a body that is exactly {@code {"code":"123456","check":"ABCD"}}; null for
     * anything else, also for other fields beside these or one of them twice ({@code PAIR-8}).
     */
    private static Entered codeIn(byte[] body) {
        JsonNode request;
        try {
            request = JSON.readTree(body);
        } catch (JacksonException e) {
            return null;
        }
        if (request == null || !request.isObject() || request.size() != 2) {
            return null;
        }
        JsonNode code = request.get("code");
        JsonNode check = request.get("check");
        if (code == null || !code.isString() || !CODE.matcher(code.stringValue()).matches()
                || check == null || !check.isString() || !CHECK.matcher(check.stringValue()).matches()) {
            return null;
        }
        return new Entered(code.stringValue(), check.stringValue());
    }

    private void device(Request request, Response response, Callback callback) {
        if (!HttpMethod.GET.is(request.getMethod())) {
            methodNotAllowed(HttpMethod.GET, response, callback);
            return;
        }
        Site site = sites.apply(request.getConnectionMetaData().getConnector());
        String origin = request.getHeaders().get(HttpHeader.ORIGIN);
        String host = request.getHeaders().get(HttpHeader.HOST);
        if (!site.guard().allowsWithoutOrigin(origin, host)) {
            warnings.warn(Request.getRemoteAddr(request), "Device check refused: Origin={0}, Host={1}", origin,
                    host);
            json(response, callback, 403, Map.of("error", "forbidden"));
            return;
        }
        Optional<KeyedDevice> found = deviceOf(request, site, devices);
        if (found.isPresent()) {
            response.getHeaders().add(HttpHeader.SET_COOKIE, site.setCookie(found.get().key()));
            json(response, callback, 200, Map.of("name", found.get().device().name()));
            return;
        }
        // Not logged: the client asks at every reconnect, and a refused /ws is logged already.
        json(response, callback, 401, Map.of("error", "not_paired"));
    }

    /**
     * The active device whose key the request carries in the key cookie of {@code site}, if that key was
     * paired on this site. A browser may send several cookies of this name, such as one left by another
     * service on the same host; the first that works here counts.
     */
    public static Optional<KeyedDevice> deviceOf(Request request, Site site, DeviceRegistry devices) {
        for (HttpCookie cookie : Request.getCookies(request)) {
            if (!cookie.getName().equals(site.cookieName())) {
                continue;
            }
            Optional<Device> device = devices.authenticate(cookie.getValue(), site.listener());
            if (device.isPresent()) {
                return Optional.of(new KeyedDevice(device.get(), cookie.getValue()));
            }
        }
        return Optional.empty();
    }

    private static void methodNotAllowed(HttpMethod allowed, Response response, Callback callback) {
        response.getHeaders().put(HttpHeader.ALLOW, allowed.asString());
        json(response, callback, 405, Map.of("error", "method_not_allowed"));
    }

    private static void json(Response response, Callback callback, int status, Map<String, String> body) {
        byte[] content = JSON.writeValueAsBytes(body);
        response.setStatus(status);
        response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/json");
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, content.length);
        response.write(true, ByteBuffer.wrap(content), callback);
    }

    /**
     * The name of a device paired without {@code --name}: {@code <browser> on <OS>} from its
     * {@code User-Agent}, such as {@code Chrome on Android}, or {@code Crawdad on <OS>} for the desktop app;
     * {@code Browser} for an unknown browser, and
     * no {@code on ...} for an unknown system. The raw header never becomes the name.
     */
    static String nameFor(String userAgent) {
        if (userAgent == null) {
            return "Browser";
        }
        String os = operatingSystem(userAgent);
        return browser(userAgent) + (os == null ? "" : " on " + os);
    }

    /**
     * Edge and Chrome both say {@code Safari}, Edge also says {@code Chrome}, and the desktop app says all
     * that Chrome says: the order matters.
     */
    private static String browser(String userAgent) {
        if (userAgent.contains("CrawdadDesktop/")) {
            return "Crawdad";
        }
        if (containsAny(userAgent, "Edg/", "Edge/", "EdgA/", "EdgiOS/")) {
            return "Edge";
        }
        if (containsAny(userAgent, "Chrome/", "CriOS/")) {
            return "Chrome";
        }
        if (containsAny(userAgent, "Firefox/", "FxiOS/")) {
            return "Firefox";
        }
        if (userAgent.contains("Safari/")) {
            return "Safari";
        }
        return "Browser";
    }

    /** Android says {@code Linux}, and iOS says {@code like Mac OS X}: the order matters. */
    private static String operatingSystem(String userAgent) {
        if (userAgent.contains("Android")) {
            return "Android";
        }
        if (containsAny(userAgent, "iPhone", "iPad", "iPod")) {
            return "iOS";
        }
        if (userAgent.contains("Windows")) {
            return "Windows";
        }
        if (containsAny(userAgent, "Macintosh", "Mac OS X")) {
            return "macOS";
        }
        if (userAgent.contains("Linux")) {
            return "Linux";
        }
        return null;
    }

    private static boolean containsAny(String text, String... parts) {
        for (String part : parts) {
            if (text.contains(part)) {
                return true;
            }
        }
        return false;
    }
}
