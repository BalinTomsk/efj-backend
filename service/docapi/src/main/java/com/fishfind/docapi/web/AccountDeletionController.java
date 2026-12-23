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
 * {@code POST /api/v1/account/deletion} (envfish-droid P4-04): the signed-in account asks for itself to be deleted.
 * JSON {@code {"confirm": true}}. The account is disabled at once and an administrator erases its data within 30 days
 * ({@code dbo.sp_account_deletion_request}). Answers {@code {requested: true, completeWithinDays: 30}}. There is no
 * account id in the request: it is always the {@value Caller#USER_HEADER} account. 401 without one or when it is no
 * longer live; an administrator's account {@code 409 admin_account}.
 */
@RestController
@RequestMapping("/api/v1/account/deletion")
public class AccountDeletionController {

    private final AccountSafetyRepository repository;

    public AccountDeletionController(AccountSafetyRepository repository) {
        this.repository = repository;
    }

    /** @return {@code {requested: true, completeWithinDays: 30}} */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> request(
            @RequestHeader(value = Caller.USER_HEADER, required = false) String user, @RequestBody JsonNode body) {
        String userId = Caller.fromHeaders(null, user).userId();
        if (userId == null) {
            throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "sign_in_required", "Sign in to delete your account");
        }
        JsonNode confirm = body == null ? null : body.get("confirm");
        if (confirm == null || !confirm.isBoolean() || !confirm.asBoolean()) {
            throw new InvalidDocumentException("confirm must be true");
        }
        return switch (repository.requestDeletion(userId)) {
            case AccountSafetyRepository.DELETION_QUEUED -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(ApiResponse.ok(Map.<String, Object>of("requested", true, "completeWithinDays", 30)));
            case AccountSafetyRepository.ADMIN_ACCOUNT -> throw new ApiProblemException(HttpStatus.CONFLICT,
                    "admin_account", "An administrator account cannot be deleted from here");
            default -> throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "sign_in_required",
                    "This account is no longer active");
        };
    }
}
