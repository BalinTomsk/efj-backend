package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fishfind.docapi.repo.RiverCommentRepository;
import com.fishfind.docapi.service.ApiProblemException;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Comments on a water body (1.57.0, envfish-droid P4-02) on {@code dbo.lake_comment}. Signed-in only: the caller is
 * {@value Caller#USER_HEADER} from cproxy (401 without).
 * <ul>
 *   <li>{@code GET /api/v1/river/comments/{guid}?limit=} — {@code {guid, lakeName, total, comments:[{commentId,
 *       author, mine, created, text}]}}, newest first; {@code limit} 1-100, default 50; deleted comments left out.
 *       {@code author} is null when the account's name is an e-mail address. Unknown water body 404.</li>
 *   <li>{@code POST /api/v1/river/comments/{guid}} — JSON {@code {text}} (trimmed, 1-2000 characters). Answers
 *       {@code {guid, commentId}}. Unknown water body 404; the 51st comment of an account in a UTC day
 *       {@code 429 too_many_comments}.</li>
 *   <li>{@code POST /api/v1/river/comments/{guid}/{commentId}/delete} — its author, or an admin
 *       ({@value ViewerRole#HEADER} admin), deletes it (soft: kept in the database, gone from the list). Answers
 *       {@code {guid, commentId, deleted: true}}; someone else's {@code 403 not_your_comment}; no such comment on
 *       that water body 404. A POST, not DELETE: cproxy passes GET, POST and PATCH only.</li>
 * </ul>
 * Not cached: a poster must see their own comment at once.
 */
@RestController
@RequestMapping("/api/v1/river/comments")
public class RiverCommentController {

    static final int MAX_TEXT = 2000;
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 100;

    private final RiverCommentRepository repository;

    public RiverCommentController(RiverCommentRepository repository) {
        this.repository = repository;
    }

    /** @return the water body's comments, newest first */
    @GetMapping("/{guid}")
    public ResponseEntity<ApiResponse<JsonNode>> list(@RequestHeader(value = Caller.USER_HEADER, required = false) String user,
                                                      @PathVariable String guid,
                                                      @RequestParam(value = "limit", required = false) String limit) {
        String userId = signedIn(user, "Sign in to read comments");
        String lake = RiverController.normalizeGuid(guid);
        int n = limit(limit);
        JsonNode list = repository.list(lake, userId, n);
        if (list == null) {
            throw notFound(lake);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(list));
    }

    /** @return {@code {guid, commentId}} */
    @PostMapping(value = "/{guid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> add(
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @PathVariable String guid, @RequestBody JsonNode body) {
        String userId = signedIn(user, "Sign in to comment");
        String lake = RiverController.normalizeGuid(guid);
        if (body == null || !body.isObject()) {
            throw new InvalidDocumentException("The body must be a JSON object");
        }
        JsonNode t = body.get("text");
        if (t == null || !t.isTextual()) {
            throw new InvalidDocumentException("text is required");
        }
        String text = t.asText().strip();
        if (text.isEmpty() || text.length() > MAX_TEXT) {
            throw new InvalidDocumentException("text must be 1 to " + MAX_TEXT + " characters");
        }
        RiverCommentRepository.Added added = repository.add(lake, userId, text);
        return switch (added.result()) {
            case RiverCommentRepository.ADDED -> {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("guid", lake);
                out.put("commentId", added.commentId());
                yield ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(out));
            }
            case RiverCommentRepository.TOO_MANY_TODAY -> throw new ApiProblemException(HttpStatus.TOO_MANY_REQUESTS,
                    "too_many_comments", "An account posts at most 50 comments a day");
            case RiverCommentRepository.NO_WATER_BODY -> throw notFound(lake);
            default -> throw new InvalidDocumentException("text must be 1 to " + MAX_TEXT + " characters");
        };
    }

    /** @return {@code {guid, commentId, deleted: true}} */
    @PostMapping("/{guid}/{commentId}/delete")
    public ResponseEntity<ApiResponse<Map<String, Object>>> delete(
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user,
            @RequestHeader(value = ViewerRole.HEADER, required = false) String role,
            @PathVariable String guid, @PathVariable String commentId) {
        String userId = signedIn(user, "Sign in to delete a comment");
        String lake = RiverController.normalizeGuid(guid);
        String id = RiverController.normalizeGuid(commentId);
        boolean admin = ViewerRole.fromHeader(role) == ViewerRole.ADMIN;
        int result = repository.delete(lake, id, userId, admin);
        return switch (result) {
            case RiverCommentRepository.DELETED -> {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("guid", lake);
                out.put("commentId", id);
                out.put("deleted", true);
                yield ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(out));
            }
            case RiverCommentRepository.NOT_YOURS -> throw new ApiProblemException(HttpStatus.FORBIDDEN,
                    "not_your_comment", "Only its author can delete this comment");
            default -> throw new ApiProblemException(HttpStatus.NOT_FOUND, "not_found",
                    "No comment " + id + " on " + lake);
        };
    }

    private static int limit(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_LIMIT;
        }
        try {
            int n = Integer.parseInt(raw.trim());
            if (n >= 1 && n <= MAX_LIMIT) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // falls through to the 400 below
        }
        throw new InvalidDocumentException("limit must be 1 to " + MAX_LIMIT);
    }

    private static ApiProblemException notFound(String lake) {
        return new ApiProblemException(HttpStatus.NOT_FOUND, "not_found", "No water body " + lake);
    }

    private static String signedIn(String header, String message) {
        String userId = Caller.fromHeaders(null, header).userId();
        if (userId == null) {
            throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "sign_in_required", message);
        }
        return userId;
    }
}
