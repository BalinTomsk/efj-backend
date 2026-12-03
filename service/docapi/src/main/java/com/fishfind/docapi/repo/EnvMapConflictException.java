package com.fishfind.docapi.repo;

import com.fishfind.docapi.service.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * envmap refused a write that would make an attachment equal to another one of the same water body: a
 * {@code 409 conflict}. Not a fault: the {@code envmapBreaker} ignores it.
 */
public class EnvMapConflictException extends ApiProblemException {

    public EnvMapConflictException(String message) {
        super(HttpStatus.CONFLICT, "conflict", message);
    }
}
