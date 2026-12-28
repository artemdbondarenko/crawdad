package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import io.github.artemdbondarenko.crawdad.service.pairing.Site;
import java.lang.System.Logger;
import java.util.Objects;
import java.util.function.Function;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

/**
 * Answers {@code 403} to a {@code GET} whose {@code Host} is not the one of the site the request arrived on, or
 * whose {@code Origin}, when it is sent, is not that site's ({@code HTTP-5}), and writes the refusal as an
 * aggregated WARNING ({@code LOG-5}). Letter case is ignored and nothing else ({@code WS-3}). Every other request
 * goes on to the handler it wraps: the page and its files are served only to the address the service prints,
 * which a page of another site reached through a rebound name does not use. {@code /device}, {@code /ws} and
 * {@code /pictures/} are answered before this handler and check the headers themselves.
 */
final class HostCheck extends Handler.Wrapper {

    private static final Logger LOG = System.getLogger(HostCheck.class.getName());

    private final Function<Connector, Site> sites;
    private final WarningAggregator warnings = new WarningAggregator(LOG);

    /** {@code sites} gives the site of the connector a request arrived on. */
    HostCheck(Handler next, Function<Connector, Site> sites) {
        super(next);
        this.sites = Objects.requireNonNull(sites, "sites");
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {
        if (HttpMethod.GET.is(request.getMethod())) {
            Site site = sites.apply(request.getConnectionMetaData().getConnector());
            String origin = request.getHeaders().get(HttpHeader.ORIGIN);
            String host = request.getHeaders().get(HttpHeader.HOST);
            if (!site.guard().allowsWithoutOrigin(origin, host)) {
                warnings.warn(Request.getRemoteAddr(request), "GET refused: path={0}, Origin={1}, Host={2}",
                        Request.getPathInContext(request), origin, host);
                Response.writeError(request, response, callback, 403);
                return true;
            }
        }
        return super.handle(request, response, callback);
    }
}
