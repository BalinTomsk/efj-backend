package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fishfind.docapi.repo.AccountSafetyRepository;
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

/**
 * {@code POST /api/v1/report} (envfish-droid P4-04): the signed-in account reports another angler's water-body comment
 * or shared catch log for an administrator to look at, or with {@code "about": "author"} the angler who wrote it
 * (1.75.0, P4-07): the caller names the item, never an account. JSON {@code {"kind": "comment" | "catch", "id": guid,
 * "about": "item" | "author"?, "reason": text?}}, reason up to 500 characters. Answers {@code {reported: true}}, also for a repeated report. The
 * item stays visible until an administrator removes it on the website. No such item that others can see: 404; the
 * caller's own: {@code 409 own_content}; the 21st report of an account in a UTC day: {@code 429 too_many_reports}.
 */
@RestController
@RequestMapping("/api/v1/report")
public class ContentReportController {

    static final int MAX_REASON = 500;

    private final AccountSafetyRepository repository;

    public ContentReportController(AccountSafetyRepository repository) {
        this.repository = repository;
    }

    /** @return {@code {reported: true}} */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> report(
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user, @RequestBody JsonNode body) {
        String userId = Caller.fromHeaders(null, user).userId();
        if (userId == null) {
            throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "sign_in_required", "Sign in to report content");
        }
        if (body == null || !body.isObject()) {
            throw new InvalidDocumentException("The body must be a JSON object");
        }
        int kind = switch (body.path("kind").asText("")) {
            case "comment" -> AccountSafetyRepository.KIND_COMMENT;
            case "catch" -> AccountSafetyRepository.KIND_CATCH;
            default -> throw new InvalidDocumentException("kind must be comment or catch");
        };
        JsonNode id = body.get("id");
        if (id == null || !id.isTextual()) {
            throw new InvalidDocumentException("id is required");
        }
        String target = RiverController.normalizeGuid(id.asText());
        boolean author = switch (body.path("about").asText("item")) {
            case "item" -> false;
            case "author" -> true;
            default -> throw new InvalidDocumentException("about must be item or author");
        };
        String reason = reason(body.get("reason"));
        return switch (repository.report(kind, target, userId, reason, author)) {
            case AccountSafetyRepository.REPORT_QUEUED -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(ApiResponse.ok(Map.<String, Object>of("reported", true)));
            case AccountSafetyRepository.TOO_MANY_TODAY -> throw new ApiProblemException(HttpStatus.TOO_MANY_REQUESTS,
                    "too_many_reports", "An account sends at most 20 reports a day");
            case AccountSafetyRepository.NO_ITEM -> throw new ApiProblemException(HttpStatus.NOT_FOUND,
                    "not_found", "Nothing to report with id " + target);
            case AccountSafetyRepository.OWN_ITEM -> throw new ApiProblemException(HttpStatus.CONFLICT,
                    "own_content", "You cannot report your own content");
            default -> throw new InvalidDocumentException("kind and id are required");
        };
    }

    private static String reason(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new InvalidDocumentException("reason must be text");
        }
        String reason = node.asText().strip();
        if (reason.length() > MAX_REASON) {
            throw new InvalidDocumentException("reason must be at most " + MAX_REASON + " characters");
        }
        return reason.isEmpty() ? null : reason;
    }
}
