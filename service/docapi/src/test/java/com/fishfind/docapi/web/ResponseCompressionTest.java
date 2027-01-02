package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.repo.EnvMapRepository;
import com.fishfind.docapi.repo.FishQueryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Random;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Large JSON answers are gzipped for a caller that asks for it (1.76.0). On a real port, not MockMvc: the embedded
 * Tomcat compresses, below the servlet API that MockMvc drives. {@link HttpClient} neither asks for gzip nor undoes it
 * by itself, so every assertion is on the bytes that were on the wire.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResponseCompressionTest {

    private static final String LAKE = "0c49a306-849c-20c3-d9b5-f08b60f4d0a5";
    private static final String DEPTH = "/api/v1/envmap/lake/" + LAKE + "/depth";
    private static final String PHOTO = "/api/v1/fish/photo/" + LAKE + "/7";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper json;

    @MockBean
    private EnvMapRepository envMap;

    @MockBean
    private FishQueryRepository fish;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void aLargeJsonAnswerIsGzippedWhenTheCallerAsksAndDecodesToTheSameJson() throws Exception {
        JsonNode contours = contours(60);
        when(envMap.lakeDepth(anyString(), any(), any())).thenReturn(contours);

        HttpResponse<byte[]> plain = get(DEPTH);
        HttpResponse<byte[]> zipped = get(DEPTH, "Accept-Encoding", "gzip");

        assertThat(zipped.statusCode()).isEqualTo(200);
        assertThat(zipped.headers().firstValue("Content-Encoding")).contains("gzip");
        assertThat(String.join(",", zipped.headers().allValues("Vary")).toLowerCase()).contains("accept-encoding");
        assertThat(zipped.headers().firstValue("Content-Type")).contains("application/json");
        assertThat(zipped.headers().firstValue("Cache-Control")).isEqualTo(plain.headers().firstValue("Cache-Control"));
        assertThat(zipped.body().length).isLessThan(plain.body().length / 2);
        // `data` only: meta.timestamp differs between two requests.
        assertThat(json.readTree(gunzip(zipped.body())).get("data")).isEqualTo(json.readTree(plain.body()).get("data"));
    }

    @Test
    void aLargeJsonAnswerStaysPlainWhenTheCallerDoesNotAsk() throws Exception {
        JsonNode contours = contours(60);
        when(envMap.lakeDepth(anyString(), any(), any())).thenReturn(contours);

        HttpResponse<byte[]> plain = get(DEPTH);

        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(json.readTree(plain.body()).get("data")).isEqualTo(contours);
    }

    /** No contours (about 100 bytes) and one contour (about 4 KB, above Spring's own default minimum of 2 KB). */
    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void aSmallJsonAnswerStaysPlain(int lines) throws Exception {
        JsonNode contours = contours(lines);
        when(envMap.lakeDepth(anyString(), any(), any())).thenReturn(contours);

        HttpResponse<byte[]> small = get(DEPTH, "Accept-Encoding", "gzip");

        assertThat(small.statusCode()).isEqualTo(200);
        assertThat(small.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(small.headers().firstValue("Content-Length")).contains(String.valueOf(small.body().length));
        assertThat(json.readTree(small.body()).get("data")).isEqualTo(contours);
    }

    @Test
    void aPhotoIsNeverGzippedAndItsETagStillAnswers304() throws Exception {
        byte[] jpeg = new byte[200_000];   // zeros after the magic bytes: gzip would shrink it if it were tried
        jpeg[0] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD8;
        jpeg[2] = (byte) 0xFF;
        when(fish.photo(anyString(), anyInt())).thenReturn(jpeg);

        HttpResponse<byte[]> photo = get(PHOTO, "Accept-Encoding", "gzip");

        assertThat(photo.headers().firstValue("Content-Type")).contains("image/jpeg");
        assertThat(photo.headers().firstValue("Content-Encoding")).isEmpty();
        assertThat(photo.body()).isEqualTo(jpeg);

        String etag = photo.headers().firstValue("ETag").orElseThrow();
        HttpResponse<byte[]> again = get(PHOTO, "Accept-Encoding", "gzip", "If-None-Match", etag);

        assertThat(again.statusCode()).isEqualTo(304);
        assertThat(again.headers().firstValue("ETag")).contains(etag);
        assertThat(again.body()).isEmpty();
    }

    private HttpResponse<byte[]> get(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static byte[] gunzip(byte[] body) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return in.readAllBytes();
        }
    }

    /** A FeatureCollection shaped like envmap's depth answer: {@code lines} contours of 200 points each. */
    private JsonNode contours(int lines) {
        Random random = new Random(42);
        ObjectNode collection = json.createObjectNode().put("type", "FeatureCollection");
        ArrayNode features = collection.putArray("features");
        for (int line = 0; line < lines; line++) {
            ObjectNode feature = features.addObject().put("type", "Feature");
            feature.putObject("properties").put("depth", line);
            ArrayNode points = feature.putObject("geometry").put("type", "LineString").putArray("coordinates");
            double lon = -79.4;
            double lat = 45.0;
            for (int point = 0; point < 200; point++) {
                lon += (random.nextDouble() - 0.5) / 1000;
                lat += (random.nextDouble() - 0.5) / 1000;
                points.addArray().add(Math.round(lon * 1e6) / 1e6).add(Math.round(lat * 1e6) / 1e6);
            }
        }
        return collection;
    }
}
