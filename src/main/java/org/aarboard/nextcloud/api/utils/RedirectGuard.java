/*
 * Copyright (C) 2026 a.schild
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.aarboard.nextcloud.api.utils;

import java.net.URI;
import java.net.URISyntaxException;
import org.apache.http.Header;
import org.apache.http.HttpHost;
import org.apache.http.HttpRequest;
import org.apache.http.HttpResponse;
import org.apache.http.ProtocolException;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.client.utils.URIUtils;
import org.apache.http.impl.client.DefaultRedirectStrategy;
import org.apache.http.protocol.HttpContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides whether a redirect may be followed without leaking credentials.
 * <p>
 * Every request this library sends carries the account's credentials (a Basic
 * {@code Authorization} header or a bearer token), and HttpClient copies them
 * onto the redirected request. A redirect is therefore only followed when it
 * stays on the configured server: the same host, and either the same scheme
 * and port or an upgrade from {@code http} to {@code https}. Any other
 * redirect (another host, or a downgrade from {@code https} to {@code http}) is
 * not followed; the caller sees the 3xx response instead.
 *
 * @author a.schild
 */
public final class RedirectGuard {

    private static final Logger LOG = LoggerFactory.getLogger(RedirectGuard.class);

    private RedirectGuard() {
    }

    /**
     * A {@link DefaultRedirectStrategy} that only follows redirects which pass
     * {@link #isAllowed}. Usable with both the classic and the async
     * HttpClient.
     */
    public static final class SameServerRedirectStrategy extends DefaultRedirectStrategy {

        public static final SameServerRedirectStrategy INSTANCE = new SameServerRedirectStrategy();

        @Override
        public boolean isRedirected(HttpRequest request, HttpResponse response, HttpContext context)
                throws ProtocolException {
            return super.isRedirected(request, response, context)
                    && isAllowed(request, response, context);
        }
    }

    /**
     * Checks the redirect in {@code response}. Reads the {@code Location}
     * header directly: {@code DefaultRedirectStrategy.getLocationURI} must not
     * be used here, because it also records the location for HttpClient's
     * circular-redirect detection, and calling it twice for one redirect would
     * be reported as a loop.
     *
     * @param request  the request that was redirected
     * @param response the redirect response
     * @param context  the execution context
     * @return true if the redirect stays on the server the request was sent to
     */
    public static boolean isAllowed(HttpRequest request, HttpResponse response, HttpContext context) {
        Header header = response.getFirstHeader("Location");
        if (header == null) {
            return false;
        }
        HttpHost origin = originOf(request, context);
        try {
            URI location = new URI(header.getValue().trim());
            if (!location.isAbsolute() && origin != null) {
                location = URIUtils.resolve(new URI(origin.toURI() + "/"), location);
            }
            return isAllowed(location, request, context);
        } catch (URISyntaxException | IllegalArgumentException e) {
            LOG.warn("Not following redirect: invalid Location header '{}'", header.getValue());
            return false;
        }
    }

    /**
     * @param location the resolved redirect target
     * @param request  the request that was redirected
     * @param context  the execution context
     * @return true if the redirect stays on the server the request was sent to
     */
    public static boolean isAllowed(URI location, HttpRequest request, HttpContext context) {
        HttpHost origin = originOf(request, context);
        if (origin == null || location == null || location.getHost() == null) {
            LOG.warn("Not following redirect to {}: cannot determine the original server", location);
            return false;
        }
        String fromScheme = origin.getSchemeName();
        String toScheme = location.getScheme();
        boolean sameHost = origin.getHostName().equalsIgnoreCase(location.getHost());
        boolean sameSchemeAndPort = fromScheme.equalsIgnoreCase(toScheme)
                && effectivePort(fromScheme, origin.getPort()) == effectivePort(toScheme, location.getPort());
        boolean httpsUpgrade = "http".equalsIgnoreCase(fromScheme) && "https".equalsIgnoreCase(toScheme);
        if (sameHost && (sameSchemeAndPort || httpsUpgrade)) {
            return true;
        }
        LOG.warn("Not following redirect from {} to {}: it leaves the configured server, "
                + "and following it would send the credentials there", origin.toURI(), location);
        return false;
    }

    private static HttpHost originOf(HttpRequest request, HttpContext context) {
        HttpHost target = HttpClientContext.adapt(context).getTargetHost();
        if (target != null) {
            return target;
        }
        try {
            URI uri = new URI(request.getRequestLine().getUri());
            return uri.getHost() != null ? new HttpHost(uri.getHost(), uri.getPort(), uri.getScheme()) : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static int effectivePort(String scheme, int port) {
        if (port > 0) {
            return port;
        }
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }
}
