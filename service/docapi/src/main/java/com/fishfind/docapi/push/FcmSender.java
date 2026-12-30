package com.fishfind.docapi.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sends one message to one phone through the FCM HTTP v1 API, signed in with a service-account key file (role "Firebase
 * Cloud Messaging API Admin"). No Google library: a signed JWT is exchanged for an access token, kept until 5 minutes
 * before it ends.
 *
 * <p>Neither the phone's token, the access token nor the key is ever logged or put in an exception message.
 */
public class FcmSender {

    private static final Logger log = LoggerFactory.getLogger(FcmSender.class);

    /** What became of one message. */
    public enum Outcome {
        /** FCM took it. */
        SENT,
        /** FCM no longer knows the phone (the app was removed): forget the token. */
        DEAD_TOKEN,
        /** FCM refuses this message or token for good; the token is kept. */
        REFUSED,
        /** An error or no answer: it may or may not have been taken. */
        FAILED,
        /** Nothing was sent: FCM or Google's sign-in cannot be reached, or the key is not accepted. */
        DOWN
    }

    public static final String FCM_URL = "https://fcm.googleapis.com";
    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    /** A phone that is off for longer finds the story with the app's own check. */
    static final String TIME_TO_LIVE = "86400s";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration RENEW_BEFORE = Duration.ofMinutes(5);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final ObjectMapper objectMapper;
    private final URI sendUri;
    private final URI tokenUri;
    private final String clientEmail;
    private final String keyId;
    private final PrivateKey key;

    private String accessToken;
    private Instant accessTokenEnds = Instant.EPOCH;

    /**
     * @param credentials the service-account key file (JSON) of the Firebase project
     * @param fcmUrl      {@link #FCM_URL}, another one in tests
     * @throws IllegalStateException when the file cannot be read or is not such a key; the message does not quote it
     */
    public FcmSender(Path credentials, String fcmUrl, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        try {
            JsonNode json = objectMapper.readTree(Files.readAllBytes(credentials));
            this.clientEmail = text(json, "client_email");
            this.keyId = text(json, "private_key_id");
            this.tokenUri = URI.create(text(json, "token_uri"));
            this.sendUri = URI.create(fcmUrl + "/v1/projects/" + text(json, "project_id") + "/messages:send");
            this.key = privateKey(text(json, "private_key"));
        } catch (IOException | GeneralSecurityException | IllegalArgumentException ex) {
            // the parser's and the key factory's messages can quote the file, so only the kind of error is passed on
            throw new IllegalStateException("not a readable service-account key file (" + ex.getClass().getSimpleName() + ")");
        }
    }

    private static String text(JsonNode json, String field) {
        String value = json == null ? "" : json.path(field).asText("");
        if (value.isBlank()) {
            throw new IllegalStateException("the service-account key file has no " + field);
        }
        return value;
    }

    private static PrivateKey privateKey(String pem) throws GeneralSecurityException {
        String base64 = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }

    /** Sends {@code data} (a data-only message: the app itself decides what to show) to one phone. Never throws. */
    public Outcome send(String token, Map<String, String> data) {
        try {
            byte[] body = objectMapper.writeValueAsBytes(Map.of("message", Map.of(
                    "token", token,
                    "data", data,
                    "android", Map.of("priority", "NORMAL", "ttl", TIME_TO_LIVE))));
            HttpResponse<byte[]> r = post(body);
            if (r != null && r.statusCode() == 401) {
                accessToken = null;     // ended early or withdrawn: sign in once more
                r = post(body);
            }
            return r == null ? Outcome.DOWN : outcome(r);
        } catch (HttpConnectTimeoutException | ConnectException ex) {
            log.warn("FCM cannot be reached: {}", ex.getClass().getSimpleName());
            return Outcome.DOWN;
        } catch (IOException ex) {
            log.warn("FCM gave no answer: {}", ex.getClass().getSimpleName());
            return Outcome.FAILED;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Outcome.FAILED;
        }
    }

    /** The answer, or null when Google's sign-in did not give an access token. */
    private HttpResponse<byte[]> post(byte[] body) throws IOException, InterruptedException {
        String bearer = accessToken();
        if (bearer == null) {
            return null;
        }
        return http.send(HttpRequest.newBuilder(sendUri).timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + bearer)
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private Outcome outcome(HttpResponse<byte[]> r) {
        int status = r.statusCode();
        if (status >= 200 && status < 300) {
            return Outcome.SENT;
        }
        String code = errorCode(r.body());
        if ("UNREGISTERED".equals(code)) {
            return Outcome.DEAD_TOKEN;
        }
        Outcome outcome;
        if (status == 400 || "SENDER_ID_MISMATCH".equals(code)) {
            outcome = Outcome.REFUSED;
        } else if (status == 401 || status == 403 || status == 404) {
            // the key or its project is wrong. A 404 without UNREGISTERED is the project, not the phone
            outcome = Outcome.DOWN;
        } else {
            outcome = Outcome.FAILED;
        }
        log.warn("FCM answered {} {}: {}", status, code, outcome);
        return outcome;
    }

    /** FCM's own code ({@code details[].errorCode}), else Google's status; never the message text. */
    private String errorCode(byte[] body) {
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            for (JsonNode detail : error.path("details")) {
                if (detail.hasNonNull("errorCode")) {
                    return plain(detail.get("errorCode").asText());
                }
            }
            return plain(error.path("status").asText(""));
        } catch (IOException | RuntimeException ex) {
            return "";
        }
    }

    /** Codes are upper-case words; anything else in their place is not logged. */
    private static String plain(String code) {
        return code.matches("[A-Z_]{1,60}") ? code : "";
    }

    private String accessToken() throws InterruptedException {
        Instant now = Instant.now();
        if (accessToken != null && now.isBefore(accessTokenEnds.minus(RENEW_BEFORE))) {
            return accessToken;
        }
        accessToken = null;
        try {
            String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                    + "&assertion=" + jwt(now);
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(tokenUri).timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofByteArray());
            JsonNode json = r.statusCode() == 200 ? objectMapper.readTree(r.body()) : null;
            String token = json == null ? "" : json.path("access_token").asText("");
            if (token.isBlank()) {
                log.warn("Google did not accept the FCM service account: HTTP {}", r.statusCode());
                return null;
            }
            accessToken = token;
            accessTokenEnds = now.plusSeconds(json.path("expires_in").asLong(3600));
            return token;
        } catch (IOException | GeneralSecurityException ex) {
            log.warn("No access token for FCM: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private String jwt(Instant now) throws IOException, GeneralSecurityException {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", clientEmail);
        claims.put("scope", SCOPE);
        claims.put("aud", tokenUri.toString());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.getEpochSecond() + 3600);
        Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
        String unsigned = url.encodeToString(objectMapper.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT", "kid", keyId)))
                + "." + url.encodeToString(objectMapper.writeValueAsBytes(claims));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key);
        signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        return unsigned + "." + url.encodeToString(signature.sign());
    }
}
