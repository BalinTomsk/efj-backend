package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fishfind.docapi.repo.IpBlockRepository;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * {@code GET /api/v1/ip-block?ip=&cloud=} (1.59.0): the website's per-request ban check for pages that read only
 * docapi ({@code Editor/WindshieldListCA.aspx}), answered by {@code CachingIpBlockRepository} (5 minutes per address).
 * {@code cloud=true} (default) also refuses cloud-provider addresses ({@code dbo.IsIpBlocked}); {@code false} checks
 * the ban list only ({@code dbo.IsIpBanned}). An empty address is never blocked and reads nothing.
 *
 * @return {@code {"blocked":true|false}}
 */
@RestController
@RequestMapping(value = "/api/v1/ip-block", produces = MediaType.APPLICATION_JSON_VALUE)
public class IpBlockController {

    /** IPv4, IPv6 (with an IPv4 tail), as {@code VARCHAR(45)} in the SQL functions. */
    private static final Pattern IP = Pattern.compile("[0-9a-f:.]{2,45}");

    private final IpBlockRepository repository;

    public IpBlockController(IpBlockRepository repository) {
        this.repository = repository;
    }

    @GetMapping("")
    public ApiResponse<JsonNode> blocked(@RequestParam(required = false) String ip,
                                         @RequestParam(required = false) String cloud) {
        String address = ip == null ? "" : ip.trim().toLowerCase(Locale.ROOT);
        boolean blocked = false;
        if (!address.isEmpty()) {
            if (!IP.matcher(address).matches() || (address.indexOf('.') < 0 && address.indexOf(':') < 0)) {
                throw new InvalidDocumentException("ip must be an IPv4 or IPv6 address");
            }
            blocked = repository.blocked(address, cloud(cloud));
        }
        return ApiResponse.ok(JsonNodeFactory.instance.objectNode().put("blocked", blocked));
    }

    private static boolean cloud(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.equals("true") || v.equals("1")) {
            return true;
        }
        if (v.equals("false") || v.equals("0")) {
            return false;
        }
        throw new InvalidDocumentException("cloud must be true or false");
    }
}
