package org.aarboard.nextcloud.api.utils;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.aarboard.nextcloud.api.ServerConfig;
import org.aarboard.nextcloud.api.exception.NextcloudApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.http.HttpEntity;
import org.apache.http.HttpHost;
import org.apache.http.HttpResponse;
import org.apache.http.HttpStatus;
import org.apache.http.HttpVersion;
import org.apache.http.NameValuePair;
import org.apache.http.StatusLine;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.client.AuthCache;
import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.HttpDelete;
import org.apache.http.client.methods.HttpEntityEnclosingRequestBase;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpRequestBase;
import org.apache.http.client.protocol.HttpClientContext;
import org.apache.http.client.utils.URIBuilder;
import org.apache.http.concurrent.FutureCallback;
import org.apache.http.conn.ssl.NoopHostnameVerifier;
import org.apache.http.entity.ContentType;
import org.apache.http.impl.auth.BasicScheme;
import org.apache.http.impl.client.BasicAuthCache;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.nio.client.CloseableHttpAsyncClient;
import org.apache.http.impl.nio.client.HttpAsyncClientBuilder;
import org.apache.http.impl.nio.client.HttpAsyncClients;
import org.apache.http.nio.client.methods.HttpAsyncMethods;
import org.apache.http.message.BasicNameValuePair;

public class ConnectorCommon
{
    private static final Logger LOG = LoggerFactory.getLogger(ConnectorCommon.class);

    private final ServerConfig serverConfig;

    public ConnectorCommon(ServerConfig serverConfig) {
        this.serverConfig = serverConfig;
    }

    /**
     * Ensures a value can be safely used as a single URL path segment. Nextcloud
     * object identifiers (user ids, group ids, app ids, config keys, ...) cannot
     * legitimately contain a path separator or consist of dots only, so
     * rejecting those here prevents URL/path injection: a segment such as
     * {@code ..} would otherwise be resolved by the server (or a proxy) and
     * address a different endpoint, and an empty one would turn e.g.
     * {@code users/<id>} into the {@code users/} collection. All other reserved
     * characters are already percent-encoded by the URL builder.
     *
     * @param value the identifier to use as a path segment
     * @return the value unchanged if it is safe
     * @throws IllegalArgumentException if the value is null, empty, {@code .}
     *         or {@code ..}, or contains a path separator
     */
    public static String requireValidPathSegment(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Path segment must not be null");
        }
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Path segment must not be empty");
        }
        if (".".equals(value) || "..".equals(value)) {
            throw new IllegalArgumentException("Path segment must not be a relative path reference: " + value);
        }
        if (value.indexOf('/') >= 0 || value.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("Path segment must not contain a path separator: " + value);
        }
        return value;
    }

    public <R> CompletableFuture<R> executeGet(String part, ResponseParser<R> parser) {
        return executeGet(part, null, parser);
    }

    public <R> CompletableFuture<R> executeGet(String part, List<NameValuePair> queryParams, ResponseParser<R> parser) {
        try {
            URI url= buildUrl(part, queryParams, parser instanceof JsonAnswerParser);

            HttpRequestBase request = new HttpGet(url.toString());
            return executeRequest(parser, request);
        } catch (IOException e) {
            throw new NextcloudApiException(e);
        }
    }

    public <R> CompletableFuture<R> executePost(String part, ResponseParser<R> parser) {
        return executePost(part, null, parser);
    }

    public <R> CompletableFuture<R> executePost(String part, List<NameValuePair> postParams, ResponseParser<R> parser) {
        try {
            URI url= buildUrl(part, null, parser instanceof JsonAnswerParser);

            HttpPost request = new HttpPost(url.toString());
            setFormBody(request, postParams);
            return executeRequest(parser, request);
        } catch (IOException e) {
            throw new NextcloudApiException(e);
        }
    }

    public <R> CompletableFuture<R> executePut(String part1, String part2, ResponseParser<R> parser) {
        return executePut(part1, part2, null, parser);
    }

    public <R> CompletableFuture<R> executePut(String part1, String part2, List<NameValuePair> putParams, ResponseParser<R> parser) {
        try {
            URI url= buildUrl(part1 + "/" + part2, null, parser instanceof JsonAnswerParser);

            HttpPut request = new HttpPut(url.toString());
            setFormBody(request, putParams);
            return executeRequest(parser, request);
        } catch (IOException e) {
            throw new NextcloudApiException(e);
        }
    }

    public <R> CompletableFuture<R> executeDelete(String part1, String part2, ResponseParser<R> parser) {
        return executeDelete(part1, part2, null, parser);
    }

    public <R> CompletableFuture<R> executeDelete(String part1, String part2, List<NameValuePair> deleteParams, ResponseParser<R> parser) {
        try {
            URI url= buildUrl(part1 + "/" + part2, deleteParams, parser instanceof JsonAnswerParser);

            HttpRequestBase request = new HttpDelete(url.toString());
            return executeRequest(parser, request);
        } catch (IOException e) {
            throw new NextcloudApiException(e);
        }
    }

    /**
     * Sends the parameters as an {@code application/x-www-form-urlencoded}
     * request body instead of the URL query string, so values such as user or
     * share passwords never show up in server/proxy access logs or in
     * exception messages that print the request URL.
     */
    private static void setFormBody(HttpEntityEnclosingRequestBase request, List<NameValuePair> params) {
        List<NameValuePair> body = params != null ? params : Collections.emptyList();
        request.setEntity(new UrlEncodedFormEntity(body, StandardCharsets.UTF_8));
    }

    private URI buildUrl(String subPath, List<NameValuePair> queryParams, boolean useJson) {
    	if(serverConfig.getSubPathPrefix()!=null) {
    		subPath = serverConfig.getSubPathPrefix()+"/"+subPath;
    	}

        if (useJson) {
            if (queryParams == null || queryParams.isEmpty()) {
                queryParams = new ArrayList<>();
            }
            queryParams.add(new BasicNameValuePair("format", "json"));
        }
    	
        URIBuilder uB= new URIBuilder()
        .setScheme(serverConfig.isUseHTTPS() ? "https" : "http")
        .setHost(serverConfig.getServerName())
        .setPort(serverConfig.getPort())
        .setPath(subPath);

        // Basic auth credentials are supplied via the request context
        // (see prepareContext()); they are deliberately NOT embedded in the URL
        // to avoid leaking the password through logs, proxies or exceptions.

        if (queryParams != null) {
            uB.addParameters(queryParams);
        }

        try {
            return uB.build();
        } catch (URISyntaxException e) {
            throw new NextcloudApiException(e);
        }
    }

    private <R> CompletableFuture<R> executeRequest(final ResponseParser<R> parser, HttpRequestBase request) throws IOException {
        // https://docs.nextcloud.com/server/14/developer_manual/core/ocs-share-api.html
        request.addHeader("OCS-APIRequest", "true");
        if (!(request instanceof HttpEntityEnclosingRequestBase)) {
            // POST/PUT get their Content-Type from the form entity
            request.addHeader("Content-Type", "application/x-www-form-urlencoded");
        }
        if (serverConfig.getAuthenticationConfig().usesBearerTokenAuthentication()) {
            request.addHeader("Authorization", "Bearer " + serverConfig.getAuthenticationConfig().getBearerToken());
        }
        request.setProtocolVersion(HttpVersion.HTTP_1_1);

        HttpClientContext context = prepareContext();

        CompletableFuture<R> futureResponse = new CompletableFuture<>();
        // The response is buffered by a consumer that stops at a size limit,
        // so an endless/huge response cannot exhaust the client's memory.
        HttpAsyncClientSingleton.getInstance(serverConfig).execute(
                HttpAsyncMethods.create(request),
                new SizeLimitedResponseConsumer(SizeLimitedInputStream.maxOcsResponseBytes()),
                context, new ResponseCallback<>(parser, futureResponse));
        return futureResponse;
    }

    private HttpClientContext prepareContext() {
        if (serverConfig.getAuthenticationConfig().usesBasicAuthentication()) {
            HttpHost targetHost = new HttpHost(serverConfig.getServerName(), serverConfig.getPort(), serverConfig.isUseHTTPS() ? "https" : "http");
            AuthCache authCache = new BasicAuthCache();
            authCache.put(targetHost, new BasicScheme());

            CredentialsProvider credsProvider = new BasicCredentialsProvider();
            UsernamePasswordCredentials credentials
            = new UsernamePasswordCredentials(serverConfig.getAuthenticationConfig().getLoginName(), serverConfig.getAuthenticationConfig().getPassword());
            // Only answer authentication challenges from the configured server.
            credsProvider.setCredentials(new AuthScope(targetHost), credentials);

            // Add AuthCache to the execution context
            HttpClientContext context = HttpClientContext.create();
            context.setCredentialsProvider(credsProvider);
            context.setAuthCache(authCache);
            return context;
        }
        return HttpClientContext.create();
    }

    private static final class ResponseCallback<R> implements FutureCallback<HttpResponse> {
        private final ResponseParser<R> parser;
        private final CompletableFuture<R> futureResponse;

        private ResponseCallback(ResponseParser<R> parser, CompletableFuture<R> futureResponse) {
            this.parser = parser;
            this.futureResponse = futureResponse;
        }

        @Override
        public void completed(HttpResponse response) {
            try {
                R result = handleResponse(parser, response);
                futureResponse.complete(result);
            } catch(Exception ex) {
                futureResponse.completeExceptionally(ex);
            }
        }

        private R handleResponse(ResponseParser<R> parser, HttpResponse response) throws IOException {
            StatusLine statusLine= response.getStatusLine();
            if (statusLine.getStatusCode() == HttpStatus.SC_OK) {
                HttpEntity entity = response.getEntity();
                if (entity != null) {
                    Charset charset = ContentType.getOrDefault(entity).getCharset();
                    if (charset == null) {
                        // No charset in the Content-Type: OCS responses are UTF-8
                        charset = StandardCharsets.UTF_8;
                    }
                    Reader reader = new InputStreamReader(entity.getContent(), charset);
                    return parser.parseResponse(reader);
                }
                throw new NextcloudApiException("Empty response received");
            }
            throw new NextcloudApiException(String.format("Request failed with %d %s", statusLine.getStatusCode(), statusLine.getReasonPhrase()));
        }

        @Override
        public void failed(Exception ex) {
            futureResponse.completeExceptionally(ex);
        }

        @Override
        public void cancelled() {
            futureResponse.cancel(true);
        }
    }

	private static final class HttpAsyncClientSingleton {
		/**
		 * One client per distinct security-relevant configuration. Keying by the
		 * trust-all flag (and proxy) prevents a connector created with
		 * {@code trustAllCertificates(true)} from leaking its
		 * certificate-validation-disabled client to a later, secure connector in
		 * the same JVM (and vice versa).
		 */
		private static final Map<String, CloseableHttpAsyncClient> CLIENTS = new HashMap<>();

		private HttpAsyncClientSingleton(){}

		public static synchronized CloseableHttpAsyncClient getInstance(ServerConfig serverConfig)
			throws IOException{
			String key = clientKey(serverConfig);
			CloseableHttpAsyncClient client = CLIENTS.get(key);
			if (client == null) {
				client = buildClient(serverConfig);
				client.start();
				CLIENTS.put(key, client);
			}
			return client;
		}

		private static String clientKey(ServerConfig serverConfig) {
			return "trustAll=" + serverConfig.isTrustAllCertificates()
					+ ";certs=" + trustedCertificatesFingerprint(serverConfig)
					+ ";proxyHost=" + System.getProperty("https.proxyHost")
					+ ";proxyPort=" + System.getProperty("https.proxyPort");
		}

		private static String trustedCertificatesFingerprint(ServerConfig serverConfig) {
			if (!serverConfig.hasTrustedCertificates()) {
				return "none";
			}
			try {
				MessageDigest digest = MessageDigest.getInstance("SHA-256");
				for (X509Certificate certificate : serverConfig.getTrustedCertificates()) {
					digest.update(certificate.getEncoded());
				}
				return Base64.getEncoder().encodeToString(digest.digest());
			} catch (GeneralSecurityException e) {
				// Fall back to an identity-based key; still keyed per config
				return String.valueOf(serverConfig.getTrustedCertificates().hashCode());
			}
		}

		private static CloseableHttpAsyncClient buildClient(ServerConfig serverConfig)
			throws IOException {
			// Redirects are only followed while they stay on the configured
			// server, so the credentials sent with every request never reach
			// another host (see RedirectGuard).
			HttpAsyncClientBuilder builder = HttpAsyncClients.custom()
				.setRedirectStrategy(RedirectGuard.SameServerRedirectStrategy.INSTANCE);
			if (serverConfig.isTrustAllCertificates()) {
				LOG.warn("TLS certificate validation is DISABLED (trustAllCertificates=true): "
					+ "all certificates and hostnames are accepted. Do NOT use this in production; "
					+ "prefer trustCertificate(...) to trust a specific self-signed/CA certificate.");
				builder.setSSLHostnameVerifier(NoopHostnameVerifier.INSTANCE)
					.setSSLContext(SslUtils.buildSslContext(serverConfig));
			} else if (serverConfig.hasTrustedCertificates()) {
				// Only the pinned certificates are trusted; hostname verification
				// stays enabled (default verifier).
				builder.setSSLContext(SslUtils.buildSslContext(serverConfig));
			} else if (System.getProperty("https.proxyHost") != null && System.getProperty("https.proxyPort") != null) {
				HttpHost proxy = new HttpHost(System.getProperty("https.proxyHost"), Integer.parseInt(System.getProperty("https.proxyPort")), "http");
				builder.setProxy(proxy);
			}
			return builder.build();
		}

		public static synchronized void shutdownAll() throws IOException {
			IOException firstError = null;
			for (CloseableHttpAsyncClient client : CLIENTS.values()) {
				try {
					client.close();
				} catch (IOException e) {
					if (firstError == null) {
						firstError = e;
					}
				}
			}
			CLIENTS.clear();
			if (firstError != null) {
				throw firstError;
			}
		}
	}

    public interface ResponseParser<R> {
        R parseResponse(Reader reader);
    }

    /**
     * Close the http client. Required for clean shutdown.
     * @throws IOException error on shutdown
     */
    public static void shutdown() throws IOException {
        HttpAsyncClientSingleton.shutdownAll();
    }
}
