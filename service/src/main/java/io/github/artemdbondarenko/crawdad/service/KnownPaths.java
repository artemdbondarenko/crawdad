package io.github.artemdbondarenko.crawdad.service;

import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.resource.Resource;

/**
 * Passes to the files of the client only the requests the table of {@code HTTP-1} lists for them: {@code GET} of
 * {@code /}, {@code /index.html} and {@code /assets/<file>}, and of the directory {@code /assets} that
 * {@code HTTP-2} answers. Every other request is left unhandled, so the server answers it {@code 404}: another
 * method, a file followed by a slash, an ambiguous path such as {@code //} or an encoded {@code /}.
 */
final class KnownPaths extends Handler.Wrapper {

    static final String ASSETS = "/assets";

    private final Resource root;

    /** {@code files} serves the client files under {@code root}. */
    KnownPaths(Handler files, Resource root) {
        super(files);
        this.root = root;
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        if (!HttpMethod.GET.is(request.getMethod()) || request.getHttpURI().hasViolations()
                || !isKnown(Request.getPathInContext(request))) {
            return false;
        }
        return super.handle(request, response, callback);
    }

    private boolean isKnown(String path) {
        if (path.equals("/") || path.equals("/index.html") || path.equals(ASSETS)) {
            return true;
        }
        if (!path.startsWith(ASSETS + "/") || path.contains("//")) {
            return false;
        }
        // A slash at the end names a directory, which HTTP-2 forbids; after a file it names nothing.
        return !path.endsWith("/") || isDirectory(path);
    }

    private boolean isDirectory(String path) {
        Resource resource = root.resolve(path.substring(1));
        return resource != null && resource.isDirectory();
    }
}
