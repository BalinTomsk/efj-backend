package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.service.InvalidDocumentException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link EnvMapClient} and {@link HttpEnvMapRepository} against a real HTTP server standing in for envmap: methods,
 * paths, query strings, bodies, envelope unwrapping, file headers and status mapping.
 */
class EnvMapClientTest {

    private static final String LAKE = "a55caadf-2892-e811-9104-00155d007b12";

    private record Seen(String method, String uri, String body) {}

    private record Reply(int status, String contentType, String disposition, byte[] body) {
        static Reply json(int status, String json) {
            return new Reply(status, "application/json", null, json.getBytes(StandardCharsets.UTF_8));
        }
    }

    private final ObjectMapper om = new ObjectMapper();
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private volatile Reply reply = Reply.json(200, "{\"data\":{\"ok\":true}}");
    private HttpServer server;
    private EnvMapRepository repository;
    private CircuitBreaker breaker;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::serve);
        server.start();
        breaker = CircuitBreaker.of("envmapBreaker", CircuitBreakerConfig.custom()
                .slidingWindowSize(4).minimumNumberOfCalls(4).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMinutes(1))
                .ignoreExceptions(InvalidDocumentException.class, EnvMapConflictException.class).build());
        repository = new HttpEnvMapRepository(new EnvMapClient("http://127.0.0.1:" + server.getAddress().getPort() + "/",
                Duration.ofSeconds(1), Duration.ofSeconds(2), om, breaker));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void serve(HttpExchange ex) throws IOException {
        seen.add(new Seen(ex.getRequestMethod(), ex.getRequestURI().toString(),
                new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        Reply r = reply;
        ex.getResponseHeaders().add("Content-Type", r.contentType());
        if (r.disposition() != null) {
            ex.getResponseHeaders().add("Content-Disposition", r.disposition());
        }
        ex.sendResponseHeaders(r.status(), r.body().length);
        ex.getResponseBody().write(r.body());
        ex.close();
    }

    @Test
    void readsUseEnvmapsPathsAndQueryNames() {
        reply = Reply.json(200, "{\"data\":{\"type\":\"FeatureCollection\",\"features\":[]},\"error\":null}");

        JsonNode shapes = repository.lakeShapes(LAKE, 3000);
        repository.shapes(-80.0, 43.0, -79.5, 43.5, 12, null);
        repository.barriers(-80.0, 43.0, -79.5, 43.5, 50);
        repository.lakeBarriers(LAKE);
        repository.maps(LAKE);

        assertThat(shapes.path("type").asText()).isEqualTo("FeatureCollection");
        assertThat(seen).extracting(Seen::uri).containsExactly(
                "/api/v1/envmap/lake/" + LAKE + "/shapes?detail=3000",
                "/api/v1/envmap/shapes?west=-80.0&south=43.0&east=-79.5&north=43.5&zoom=12",
                "/api/v1/envmap/barriers?west=-80.0&south=43.0&east=-79.5&north=43.5&limit=50",
                "/api/v1/envmap/lake/" + LAKE + "/barriers",
                "/api/v1/envmap/lake/" + LAKE + "/maps");
        assertThat(seen).extracting(Seen::method).containsOnly("GET");
    }

    @Test
    void writesSendTheBodyWithPutAndDelete() throws IOException {
        reply = Reply.json(201, "{\"data\":{\"lakeId\":\"" + LAKE + "\",\"id\":7,\"status\":\"created\"}}");
        JsonNode created = repository.createMap(LAKE, om.readTree("{\"link\":\"https://x.example\"}"));
        reply = Reply.json(200, "{\"data\":{\"id\":7,\"status\":\"updated\"}}");
        repository.updateMap(LAKE, 7, om.readTree("{\"label\":\"a.pdf\"}"));
        reply = Reply.json(200, "{\"data\":{\"id\":7,\"status\":\"deleted\"}}");
        JsonNode deleted = repository.deleteMap(LAKE, 7);

        assertThat(created.path("status").asText()).isEqualTo("created");
        assertThat(deleted.path("status").asText()).isEqualTo("deleted");
        assertThat(seen.get(0)).isEqualTo(new Seen("POST", "/api/v1/envmap/lake/" + LAKE + "/maps",
                "{\"link\":\"https://x.example\"}"));
        assertThat(seen.get(1)).isEqualTo(new Seen("PUT", "/api/v1/envmap/lake/" + LAKE + "/maps/7", "{\"label\":\"a.pdf\"}"));
        assertThat(seen.get(2)).isEqualTo(new Seen("DELETE", "/api/v1/envmap/lake/" + LAKE + "/maps/7", ""));
    }

    @Test
    void fileKeepsEnvmapsHeaders_404IsNull() {
        reply = new Reply(200, "application/vnd.google-earth.kml+xml", "attachment; filename=route.kml",
                new byte[] {1, 2, 3});
        EnvMapClient.FileReply file = repository.mapFile(LAKE, 4);
        reply = Reply.json(404, "{\"data\":null,\"error\":{\"code\":\"not_found\",\"message\":\"x\"}}");

        assertThat(file.bytes()).containsExactly(1, 2, 3);
        assertThat(file.contentType()).isEqualTo("application/vnd.google-earth.kml+xml");
        assertThat(file.contentDisposition()).isEqualTo("attachment; filename=route.kml");
        assertThat(repository.mapFile(LAKE, 5)).isNull();
        assertThat(repository.map(LAKE, 5)).isNull();
        assertThat(repository.deleteMap(LAKE, 5)).isNull();
    }

    @Test
    void statusMapping_400PassesTheMessage_409IsConflict_503IsUnavailable() {
        reply = Reply.json(400, "{\"data\":null,\"error\":{\"code\":\"invalid_request\",\"message\":\"label must be a file name\"}}");
        assertThatThrownBy(() -> repository.createMap(LAKE, om.createObjectNode()))
                .isInstanceOf(InvalidDocumentException.class).hasMessage("label must be a file name");

        reply = Reply.json(409, "{\"data\":null,\"error\":{\"code\":\"conflict\",\"message\":\"already attached\"}}");
        assertThatThrownBy(() -> repository.updateMap(LAKE, 1, om.createObjectNode()))
                .isInstanceOf(EnvMapConflictException.class).hasMessage("already attached");

        reply = Reply.json(503, "{\"data\":null,\"error\":{\"code\":\"unavailable\",\"message\":\"db down\"}}");
        assertThatThrownBy(() -> repository.maps(LAKE))
                .isInstanceOf(EnvMapUnavailableException.class)
                .hasMessage(EnvMapUnavailableException.PUBLIC_MESSAGE);
    }

    @Test
    void conflictsAndBadInputDoNotOpenTheBreaker_failuresDo() {
        reply = Reply.json(409, "{\"error\":{\"message\":\"dup\"}}");
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> repository.updateMap(LAKE, 1, om.createObjectNode()))
                    .isInstanceOf(EnvMapConflictException.class);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        reply = Reply.json(500, "{}");
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> repository.maps(LAKE)).isInstanceOf(EnvMapUnavailableException.class);
        }
        int calls = seen.size();
        assertThatThrownBy(() -> repository.maps(LAKE)).isInstanceOf(EnvMapUnavailableException.class);
        assertThat(seen).hasSize(calls);
    }

    @Test
    void unsetUrlIs503WithoutAnyCall() {
        EnvMapClient off = new EnvMapClient(" ", Duration.ofSeconds(1), Duration.ofSeconds(1), om, breaker);

        assertThat(off.configured()).isFalse();
        assertThatThrownBy(() -> new HttpEnvMapRepository(off).maps(LAKE)).isInstanceOf(EnvMapUnavailableException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    void documentsUseEnvmapsDocumentPaths() throws IOException {
        reply = Reply.json(200, "{\"data\":[{\"id\":3,\"name\":\"survey.pdf\"}]}");
        JsonNode list = repository.documents(LAKE);
        repository.document(LAKE, 3);
        reply = Reply.json(201, "{\"data\":{\"lakeId\":\"" + LAKE + "\",\"id\":3,\"status\":\"created\"}}");
        JsonNode created = repository.createDocument(LAKE, om.readTree("{\"name\":\"survey.pdf\",\"data\":\"JVBERi0=\"}"));
        reply = Reply.json(200, "{\"data\":{\"id\":3,\"status\":\"deleted\"}}");
        repository.deleteDocument(LAKE, 3);
        reply = new Reply(200, "application/pdf", null, new byte[] {0x25, 0x50, 0x44, 0x46});
        EnvMapClient.FileReply file = repository.documentFile(LAKE, 3);
        reply = Reply.json(404, "{\"data\":null,\"error\":{\"code\":\"not_found\",\"message\":\"x\"}}");

        assertThat(list.get(0).path("name").asText()).isEqualTo("survey.pdf");
        assertThat(created.path("status").asText()).isEqualTo("created");
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.contentDisposition()).isNull();
        assertThat(file.bytes()).containsExactly(0x25, 0x50, 0x44, 0x46);
        assertThat(repository.document(LAKE, 4)).isNull();
        assertThat(repository.documentFile(LAKE, 4)).isNull();
        assertThat(repository.deleteDocument(LAKE, 4)).isNull();
        String base = "/api/v1/envmap/lake/" + LAKE + "/documents";
        assertThat(seen.subList(0, 5)).containsExactly(
                new Seen("GET", base, ""),
                new Seen("GET", base + "/3", ""),
                new Seen("POST", base, "{\"name\":\"survey.pdf\",\"data\":\"JVBERi0=\"}"),
                new Seen("DELETE", base + "/3", ""),
                new Seen("GET", base + "/3/file", ""));
    }
}
