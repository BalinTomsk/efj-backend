package com.fishfind.docapi.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.PushDeviceRepository;
import com.fishfind.docapi.service.ApiProblemException;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * The phones that get the signed-in user's push alerts (1.71.0, envfish-droid P2-15) on {@code dbo.push_device}.
 * <ul>
 *   <li>{@code POST /api/v1/push/device} — JSON {@code {token}}, the phone's FCM registration token: registers it for
 *       the caller, taking it from any account that had it. Answers {@code {registered: true}}.</li>
 *   <li>{@code POST /api/v1/push/device/remove} — JSON {@code {token}}: the caller's phone gets no more alerts. Answers
 *       {@code {registered: false}}, also when it was not registered.</li>
 * </ul>
 * The caller is {@value Caller#USER_HEADER} (401 without, or when the account is no longer live); nothing in the body
 * names an account. A token identifies one phone, so it is never logged and never sent back, not in an
 * error either: the body is read here and not by Spring, whose message for bad JSON quotes the text.
 */
@RestController
@RequestMapping("/api/v1/push/device")
public class PushDeviceController {

    /** Printable ASCII without spaces or quotes; Firebase promises no format or length, tokens today have about 150. */
    private static final Pattern TOKEN = Pattern.compile("[!#-&(-~]{32,4096}");

    private final PushDeviceRepository repository;
    private final ObjectMapper objectMapper;

    public PushDeviceController(PushDeviceRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /** @return {@code {registered: true}} */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> register(
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestBody(required = false) String body) {
        String userId = signedIn(user);
        return switch (repository.set(userId, token(body))) {
            case PushDeviceRepository.REGISTERED -> answer(true);
            case PushDeviceRepository.NO_ACCOUNT -> throw new ApiProblemException(HttpStatus.UNAUTHORIZED,
                    "sign_in_required", "This account is no longer active");
            default -> throw badToken();
        };
    }

    /** @return {@code {registered: false}} */
    @PostMapping(value = "/remove", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> remove(
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestBody(required = false) String body) {
        String userId = signedIn(user);
        repository.remove(userId, token(body));
        return answer(false);
    }

    private static ResponseEntity<ApiResponse<Map<String, Object>>> answer(boolean registered) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(Map.<String, Object>of("registered", registered)));
    }

    private String token(String body) {
        JsonNode json;
        try {
            json = body == null ? null : objectMapper.readTree(body);
        } catch (JsonProcessingException ex) {
            throw new InvalidDocumentException("The body must be a JSON object");   // no cause: it quotes the body
        }
        JsonNode token = json == null ? null : json.get("token");
        if (token == null || !token.isTextual() || !TOKEN.matcher(token.asText()).matches()) {
            throw badToken();
        }
        return token.asText();
    }

    private static InvalidDocumentException badToken() {
        return new InvalidDocumentException("token is required (the phone's FCM registration token)");
    }

    private static String signedIn(String header) {
        String userId = Caller.fromHeaders(null, header).userId();
        if (userId == null) {
            throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "sign_in_required", "Sign in to get push alerts");
        }
        return userId;
    }
}
