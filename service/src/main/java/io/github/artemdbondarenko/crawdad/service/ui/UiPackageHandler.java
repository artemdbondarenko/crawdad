package io.github.artemdbondarenko.crawdad.service.ui;

import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import io.github.artemdbondarenko.crawdad.service.ui.UiPackages.OwnPackage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.resource.Resource;

/**
 * Serves {@code GET /ui/<path>}: the file of the owner's package to a request with the key of a device paired on
 * its address, the file of the built-in {@code default} to any other ({@code UIPKG-4}), and {@code default} also
 * while the owner's {@code layout.json} is not valid ({@code UIPKG-8}). No path leaves the package and no link is
 * followed ({@code UIPKG-5}); a directory is {@code 403} ({@code UIPKG-6}). Files are read at every request, so a
 * change shows at the next one. Every answer carries {@code Cache-Control: no-store} ({@code UIPKG-7}).
 */
public final class UiPackageHandler extends Handler.Wrapper {

    public static final String PREFIX = "/ui/";
    static final String LAYOUT = "layout.json";
    static final int MAX_FILE = 4 * 1024 * 1024;

    /** {@code Content-Type} by extension ({@code UIPKG-7}); anything else is plain bytes. */
    static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("css", "text/css"),
            Map.entry("json", "application/json"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("woff", "font/woff"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("avif", "image/avif"),
            Map.entry("ico", "image/x-icon"));
    static final String OTHER_TYPE = "application/octet-stream";

    private static final Logger LOG = System.getLogger(UiPackageHandler.class.getName());

    /** What a path of a package names. */
    private sealed interface Found {}

    private record File(byte[] content) implements Found {}

    private record Directory() implements Found {}

    private record Missing() implements Found {}

    /** Refused for {@code UIPKG-5}: written as a WARNING with {@code why}. */
    private record Refused(String why) implements Found {}

    /** A path inside a package: its segments, and whether it ended with a slash, which names a directory. */
    record PackagePath(List<String> segments, boolean directory) {

        String text() {
            return String.join("/", segments);
        }
    }

    private final Optional<OwnPackage> own;
    private final Resource defaults;
    private final Predicate<Request> paired;
    private final WarningAggregator warnings = new WarningAggregator(LOG);

    /**
     * {@code defaults} is the folder of {@code default}, null while the service has none; {@code paired} tells
     * whether a request carries the key of a device paired on the address it arrived on.
     */
    public UiPackageHandler(Handler next, Optional<OwnPackage> own, Resource defaults, Predicate<Request> paired) {
        super(next);
        this.own = Objects.requireNonNull(own, "own");
        this.defaults = defaults;
        this.paired = Objects.requireNonNull(paired, "paired");
    }

    /** Files and the device registry are read on the calling thread. */
    @Override
    public InvocationType getInvocationType() {
        return InvocationType.BLOCKING;
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        String raw = request.getHttpURI().getPath();
        if (raw == null || !raw.startsWith(PREFIX)) {
            return super.handle(request, response, callback);
        }
        response.getHeaders().put(HttpHeader.CACHE_CONTROL, "no-store");
        Optional<PackagePath> path = request.getHttpURI().hasViolations()
                ? Optional.empty()
                : parse(raw.substring(PREFIX.length()));
        if (!HttpMethod.GET.is(request.getMethod()) || path.isEmpty()) {
            status(response, callback, 404);
            return true;
        }
        answer(response, callback, find(request, path.get()), path.get());
        return true;
    }

    private Found find(Request request, PackagePath path) throws IOException {
        if (own.isEmpty() || !paired.test(request)) {
            return fromDefaults(path);
        }
        OwnPackage owner = own.get();
        String address = Request.getRemoteAddr(request);
        Optional<String> invalid = layoutProblem(owner.folder());
        if (invalid.isPresent()) {
            warnings.warn(address, "UI package layout not valid: package={0}, file={1}, reason={2}", owner.name(),
                    path.text(), invalid.get());
            return fromDefaults(path);
        }
        Found found = fromFolder(owner.folder(), path);
        if (found instanceof Refused refused) {
            warnings.warn(address, "UI package file refused: package={0}, path={1}, {2}", owner.name(),
                    path.text(), refused.why());
        }
        return found;
    }

    /** Why {@code layout.json} of the package in {@code folder} is not a valid layout; empty when it is. */
    private static Optional<String> layoutProblem(Path folder) throws IOException {
        return switch (fromFolder(folder, new PackagePath(List.of(LAYOUT), false))) {
            case File file -> LayoutCheck.problem(file.content());
            case Refused refused -> Optional.of(LAYOUT + " is " + refused.why());
            case Directory directory -> Optional.of(LAYOUT + " is a directory");
            case Missing missing -> Optional.of(LAYOUT + " is missing");
        };
    }

    /** Finds {@code path} in {@code folder} without following a link at any step. */
    private static Found fromFolder(Path folder, PackagePath path) throws IOException {
        Path current = folder;
        BasicFileAttributes attributes = attributes(current);
        if (attributes == null || !attributes.isDirectory()) {
            return new Missing();
        }
        for (String segment : path.segments()) {
            if (!attributes.isDirectory()) {
                return new Missing();
            }
            current = current.resolve(segment);
            attributes = attributes(current);
            if (attributes == null) {
                return new Missing();
            }
            if (attributes.isSymbolicLink()) {
                return new Refused("a symbolic link");
            }
        }
        if (attributes.isDirectory()) {
            return new Directory();
        }
        if (path.directory() || !attributes.isRegularFile()) {
            return new Missing();
        }
        if (attributes.size() > MAX_FILE) {
            return new Refused("larger than 4 MiB");
        }
        // A folder swapped for a link after the walk still cannot lead out of the package.
        if (!current.toRealPath().startsWith(folder.toRealPath())) {
            return new Refused("outside the package");
        }
        try (InputStream in = Channels.newInputStream(
                Files.newByteChannel(current, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            return read(in);
        }
    }

    private static BasicFileAttributes attributes(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            return null;
        }
    }

    private Found fromDefaults(PackagePath path) throws IOException {
        Resource resource = defaults == null || path.segments().isEmpty() ? defaults : defaults.resolve(path.text());
        if (resource == null || !resource.exists()) {
            return new Missing();
        }
        if (resource.isDirectory()) {
            return new Directory();
        }
        if (path.directory()) {
            return new Missing();
        }
        try (InputStream in = resource.newInputStream()) {
            // The built-in package is the service's own: a file too large is just not served.
            return read(in) instanceof File file ? file : new Missing();
        }
    }

    /** The content of {@code in}, or a refusal when it is larger than {@link #MAX_FILE}. */
    private static Found read(InputStream in) throws IOException {
        byte[] content = in.readNBytes(MAX_FILE + 1);
        return content.length > MAX_FILE ? new Refused("larger than 4 MiB") : new File(content);
    }

    private static void answer(Response response, Callback callback, Found found, PackagePath path) {
        switch (found) {
            case File file -> {
                response.setStatus(200);
                response.getHeaders().put(HttpHeader.CONTENT_TYPE, typeOf(path));
                response.getHeaders().put(HttpHeader.CONTENT_LENGTH, file.content().length);
                response.write(true, ByteBuffer.wrap(file.content()), callback);
            }
            case Directory directory -> status(response, callback, 403);
            case Missing missing -> status(response, callback, 404);
            case Refused refused -> status(response, callback, 404);
        }
    }

    private static void status(Response response, Callback callback, int status) {
        response.setStatus(status);
        response.getHeaders().put(HttpHeader.CONTENT_LENGTH, 0);
        response.write(true, null, callback);
    }

    static String typeOf(PackagePath path) {
        String name = path.segments().isEmpty() ? "" : path.segments().getLast();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? OTHER_TYPE : TYPES.getOrDefault(name.substring(dot + 1).toLowerCase(Locale.ROOT), OTHER_TYPE);
    }

    /**
     * The path inside a package named by {@code raw}, the encoded rest of the request path after {@code /ui/};
     * empty when {@code UIPKG-5} refuses it: an encoded {@code /} or {@code \}, and, decoded once, an empty
     * segment, {@code .} or {@code ..}, a backslash, {@code ;} or a control character.
     */
    static Optional<PackagePath> parse(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.contains("%2f") || lower.contains("%5c")) {
            return Optional.empty();
        }
        Optional<String> decoded = decode(raw);
        if (decoded.isEmpty() || decoded.get().chars().anyMatch(c -> c == '\\' || c == ';' || c < 0x20 || c == 0x7f)) {
            return Optional.empty();
        }
        String text = decoded.get();
        if (text.isEmpty()) {
            return Optional.of(new PackagePath(List.of(), true));
        }
        boolean directory = text.endsWith("/");
        List<String> segments = new ArrayList<>();
        for (String segment : (directory ? text.substring(0, text.length() - 1) : text).split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return Optional.empty();
            }
            segments.add(segment);
        }
        return Optional.of(new PackagePath(List.copyOf(segments), directory));
    }

    /** Percent-decodes {@code raw} once as UTF-8; empty for a broken escape or bytes that are not UTF-8. */
    private static Optional<String> decode(String raw) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '%') {
                if (i + 2 >= raw.length()) {
                    return Optional.empty();
                }
                int high = Character.digit(raw.charAt(i + 1), 16);
                int low = Character.digit(raw.charAt(i + 2), 16);
                if (high < 0 || low < 0) {
                    return Optional.empty();
                }
                bytes.write(high * 16 + low);
                i += 2;
            } else if (c < 0x80) {
                bytes.write(c);
            } else {
                return Optional.empty();
            }
        }
        try {
            return Optional.of(StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())).toString());
        } catch (CharacterCodingException e) {
            return Optional.empty();
        }
    }
}
