package com.fishfind.docapi.repo;

import com.fishfind.docapi.service.ApiProblemException;
import org.springframework.http.HttpStatus;

/**
 * The envmap service (map layers and lake attachments, 1.46.0) is down, slow, behind an open breaker, not configured
 * ({@code ENVMAP_URL} unset), or its database is: a {@code 503 unavailable} to the caller, never a 500, with a generic
 * message (the detail is logged). Counts against the {@code envmapBreaker}.
 */
public class EnvMapUnavailableException extends ApiProblemException {

    /** What the public sees: no internal host, path or status. */
    static final String PUBLIC_MESSAGE = "Map data is temporarily unavailable";

    private final String detail;

    /** @param detail what failed, for the log only */
    public EnvMapUnavailableException(String detail, Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "unavailable", PUBLIC_MESSAGE);
        this.detail = detail;
        if (cause != null) {
            initCause(cause);
        }
    }

    public String detail() {
        return detail;
    }
}
