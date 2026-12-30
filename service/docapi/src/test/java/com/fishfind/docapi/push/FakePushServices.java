package com.fishfind.docapi.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** One local HTTP server that stands in for Google's sign-in, FCM and csnews-env's {@code /recent}. */
class FakePushServices implements AutoCloseable {

    record Answer(int status, String body) {
    }

    static final Answer OK = new Answer(200, "{\"name\":\"projects/test-project/messages/1\"}");
    static final Answer UNREGISTERED = error(404, "NOT_FOUND", "UNREGISTERED");

    static Answer error(int status, String code, String fcmCode) {
        String details = fcmCode == null ? "" : ",\"details\":[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\"" + fcmCode + "\"}]";
        return new Answer(status, "{\"error\":{\"code\":" + status + ",\"message\":\"text that may quote a token\",\"status\":\"" + code + "\"" + details + "}}");
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpServer server;
    private final KeyPair keys;

    /** The messages FCM took, in order. */
    final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    /** What FCM answers a phone; {@link #OK} when not set. */
    final Map<String, Answer> answers = new ConcurrentHashMap<>();
    /** The pages of {@code /recent}. */
    final List<String> recentPages = new CopyOnWriteArrayList<>();
    final List<String> recentQueries = new CopyOnWriteArrayList<>();
    volatile int recentStatus = 200;
    volatile int signInStatus = 200;
    volatile int signIns;
    volatile int sends;
    /** Access tokens FCM no longer accepts. */
    final List<String> withdrawn = new CopyOnWriteArrayList<>();

    FakePushServices() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", this::signIn);
        server.createContext("/v1/projects/test-project/messages:send", this::send);
        server.createContext("/api/v1/csnews/recent", this::recent);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** A key file with a key made for this test. */
    Path keyFile(Path dir) throws IOException {
        String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keys.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return Files.writeString(dir.resolve("key.json"), JSON.writeValueAsString(Map.of("type", "service_account",
                "project_id", "test-project", "private_key_id", "k1", "private_key", pem,
                "client_email", "push@test-project.example", "token_uri", url() + "/token")));
    }

    FcmSender sender(Path dir) throws IOException {
        return new FcmSender(keyFile(dir), url(), JSON);
    }

    List<String> phones() {
        return sent.stream().map(m -> m.path("token").asText()).toList();
    }

    private void signIn(HttpExchange x) throws IOException {
        signIns++;
        String form = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String jwt = URLDecoder.decode(form.substring(form.indexOf("assertion=") + 10), StandardCharsets.UTF_8);
        boolean good = form.startsWith("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&") && signed(jwt);
        if (signInStatus != 200 || !good) {
            answer(x, new Answer(good ? signInStatus : 400, "{\"error\":\"invalid_grant\"}"));
            return;
        }
        answer(x, new Answer(200, "{\"access_token\":\"access-" + signIns + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}"));
    }

    private boolean signed(String jwt) {
        try {
            String[] p = jwt.split("\\.");
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(keys.getPublic());
            s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
            JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(p[1]));
            return s.verify(Base64.getUrlDecoder().decode(p[2]))
                    && claims.path("iss").asText().equals("push@test-project.example")
                    && claims.path("aud").asText().equals(url() + "/token")
                    && claims.path("scope").asText().equals(FcmSender.SCOPE)
                    && claims.path("exp").asLong() - claims.path("iat").asLong() == 3600;
        } catch (Exception ex) {
            return false;
        }
    }

    private void send(HttpExchange x) throws IOException {
        sends++;
        String bearer = x.getRequestHeaders().getFirst("Authorization");
        JsonNode message = JSON.readTree(x.getRequestBody().readAllBytes()).path("message");
        if (bearer == null || !bearer.startsWith("Bearer access-") || withdrawn.contains(bearer.substring(7))) {
            answer(x, error(401, "UNAUTHENTICATED", null));
            return;
        }
        Answer a = answers.getOrDefault(message.path("token").asText(), OK);
        if (a.status() == 200) {
            sent.add(message);
        }
        answer(x, a);
    }

    private void recent(HttpExchange x) throws IOException {
        recentQueries.add(x.getRequestURI().getQuery());
        int page = Math.min(recentQueries.size(), recentPages.size()) - 1;
        answer(x, new Answer(recentStatus, recentStatus == 200 ? "{\"data\":" + recentPages.get(page) + ",\"error\":null}" : "{}"));
    }

    /** One page of {@code /recent}. */
    static String page(Long nextBefore, List<PushStory> stories) throws IOException {
        List<Map<String, Object>> items = new ArrayList<>();
        for (PushStory s : stories) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("newsId", s.newsId());
            m.put("title", s.title());
            m.put("source", s.source());
            m.put("country", "CA");
            m.put("created", s.created());
            m.put("lakeId", s.lakeId());
            m.put("fishIds", s.fishIds());
            items.add(m);
        }
        return "{\"items\":" + JSON.writeValueAsString(items) + ",\"days\":3,\"limit\":500,\"nextBefore\":" + nextBefore + "}";
    }

    private static void answer(HttpExchange x, Answer a) throws IOException {
        byte[] body = a.body().getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "application/json");
        x.sendResponseHeaders(a.status(), body.length);
        x.getResponseBody().write(body);
        x.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
