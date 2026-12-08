package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.service.InvalidDocumentException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * docapi's way to the map layers and the lake attachments (1.46.0): the internal API of the <strong>envmap</strong> service
 * ({@code efcs-backend/service/envmap}, C#, on csnode), {@code /api/v1/envmap/*}, over the VPC. envmap is the only code
 * with the MySQL {@code envmap} database's credentials. Built like {@link EnvClient}:
 * <ul>
 *   <li><strong>Envelope.</strong> envmap answers {@code {data, error, meta}}; the JSON calls return {@code data}. A 404
 *   is {@code null}.</li>
 *   <li><strong>Errors.</strong> 400 → {@link InvalidDocumentException} (envmap's message is passed on: it explains the
 *   LakeMap file rules); 409 → {@link EnvMapConflictException}; anything else → {@link EnvMapUnavailableException} (503).</li>
 *   <li><strong>Breaker.</strong> Every call goes through the {@code envmapBreaker}, never {@code sqlBreaker} or
 *   {@code envBreaker}: a map outage must not fail other endpoints. 400 and 409 are ignored by it.</li>
 *   <li><strong>Retry.</strong> Once, only for a GET whose connection failed; a write is never retried.</li>
 *   <li><strong>Time budget.</strong> cproxy gives up after 10 s, so connect 2 s and a whole request 8 s.</li>
 *   <li><strong>Optional.</strong> With {@code ENVMAP_URL} unset docapi still starts; every envmap call is a 503.</li>
 * </ul>
 */
public class EnvMapClient {

    private static final Logger log = LoggerFactory.getLogger(EnvMapClient.class);

    static final String PREFIX = "/api/v1/envmap";

    /** The bytes of one attachment or document with the headers envmap chose for them. */
    public record FileReply(byte[] bytes, String contentType, String contentDisposition) {}

    private final HttpClient http;
    private final String baseUrl;
    private final Duration requestTimeout;
    private final ObjectMapper objectMapper;
    private final CircuitBreaker breaker;

    public EnvMapClient(String baseUrl, Duration connectTimeout, Duration requestTimeout,
                        ObjectMapper objectMapper, CircuitBreaker breaker) {
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.trim().replaceAll("/+$", "");
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout).version(HttpClient.Version.HTTP_1_1).build();
        this.requestTimeout = requestTimeout;
        this.objectMapper = objectMapper;
        this.breaker = breaker;
    }

    /** @return {@code true} when {@code ENVMAP_URL} is set */
    public boolean configured() {
        return baseUrl != null;
    }

    /** URL-encodes one path segment or query value. */
    public static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** GET {@code PREFIX + path}: the {@code data} node, or {@code null} on 404. */
    public JsonNode get(String path) {
        return call(path, () -> {
            HttpResponse<byte[]> r = exchange(builder(path).GET().build(), true);
            return r.statusCode() == 404 ? null : data(r, path);
        });
    }

    /** GET the bytes of {@code PREFIX + path}, or {@code null} on 404. */
    public FileReply getFile(String path) {
        return call(path, () -> {
            HttpResponse<byte[]> r = exchange(builder(path).GET().build(), true);
            if (r.statusCode() == 404) {
                return null;
            }
            if (r.statusCode() != 200) {
                data(r, path); // throws the mapped error
            }
            return new FileReply(r.body(),
                    r.headers().firstValue("Content-Type").orElse("application/octet-stream"),
                    r.headers().firstValue("Content-Disposition").orElse(null));
        });
    }

    /**
     * A write ({@code POST}, {@code PUT}, {@code DELETE}) with an optional JSON body: the {@code data} node, or
     * {@code null} on 404. Never retried.
     */
    public JsonNode send(String method, String path, JsonNode body) {
        return call(path, () -> {
            HttpRequest.BodyPublisher publisher = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(body));
            HttpRequest.Builder b = builder(path).method(method, publisher);
            if (body != null) {
                b.header("Content-Type", "application/json");
            }
            HttpResponse<byte[]> r = exchange(b.build(), false);
            return r.statusCode() == 404 ? null : data(r, path);
        });
    }

    // ---- plumbing ---------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Io<T> {
        T run() throws IOException, InterruptedException;
    }

    private <T> T call(String path, Io<T> io) {
        if (baseUrl == null) {
            throw new EnvMapUnavailableException("ENVMAP_URL (envmap.url) is not set", null);
        }
        try {
            return breaker.executeSupplier(() -> {
                try {
                    return io.run();
                } catch (IOException ex) {
                    throw new EnvMapUnavailableException("envmap call failed (" + path + "): "
                            + ex.getClass().getSimpleName(), ex);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new EnvMapUnavailableException("interrupted while calling envmap", ex);
                }
            });
        } catch (CallNotPermittedException ex) {
            throw new EnvMapUnavailableException("envmap circuit open", ex);
        } catch (EnvMapUnavailableException ex) {
            log.warn("Map data unavailable: {}", ex.detail());
            throw ex;
        }
    }

    private HttpRequest.Builder builder(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + PREFIX + path))
                .timeout(requestTimeout)
                .header("Accept", "application/json");
    }

    private HttpResponse<byte[]> exchange(HttpRequest req, boolean retryConnect) throws IOException, InterruptedException {
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        } catch (java.net.ConnectException ex) {
            if (!retryConnect) {
                throw ex;
            }
            log.debug("envmap connect failed, retrying once: {}", ex.toString());
            Thread.sleep(200);
            return http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    private JsonNode data(HttpResponse<byte[]> r, String path) throws IOException {
        int status = r.statusCode();
        if (status < 200 || status >= 300) {
            String message = errorMessage(r.body());
            if (status == 400) {
                throw new InvalidDocumentException(message == null ? "envmap rejected the request" : message);
            }
            if (status == 409) {
                throw new EnvMapConflictException(message == null ? "conflict" : message);
            }
            throw new EnvMapUnavailableException("envmap answered " + status + " for " + path
                    + (message == null ? "" : ": " + message), null);
        }
        JsonNode root = objectMapper.readTree(r.body());
        return root == null ? null : root.get("data");
    }

    private String errorMessage(byte[] body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode message = root == null ? null : root.path("error").get("message");
            return message == null || message.isNull() ? null : message.asText();
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }
}
