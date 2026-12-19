package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * In-memory river query repository (default, no-database profile). Returns a not-found result so the
 * endpoint runs end-to-end with no DB.
 */
public class InMemoryRiverQueryRepository implements RiverQueryRepository {

    private final ObjectMapper objectMapper;

    public InMemoryRiverQueryRepository(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public JsonNode unfished(String country, String state, int river) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("found", false);
        node.put("country", country);
        node.put("state", state);
        node.put("river", river);
        return node;
    }

    /** No database: nothing to describe, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode description(String lakeId) {
        return null;
    }

    /** No database: nothing to list, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode fish(String lakeId) {
        return null;
    }

    /** No database: nothing to describe, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode source(String lakeId) {
        return null;
    }

    /** No database: nothing to describe, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode mouth(String lakeId) {
        return null;
    }

    /** No database: nothing to describe, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode tributaries(String lakeId, int limit) {
        return null;
    }

    /** No database: nothing to describe, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode barriers(String lakeId) {
        return null;
    }

    /** No database: no stations, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode weather(String lakeId) {
        return null;
    }

    /** No database: no water bodies, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode mapPoints(String lakeId, String viewerId, boolean admin) {
        return null;
    }

    /** No database: no water bodies, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode catches(String lakeId, String viewerId, boolean admin, int limit) {
        return null;
    }

    /** No database: no water bodies, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode viewer(String lakeId, boolean trial, String viewerId, boolean admin) {
        return null;
    }

    /** No database: no photos (controller maps to 404). */
    @Override
    public byte[] lakePhoto(int imageId) {
        return null;
    }

    /** No database: no water bodies, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode fishing(String lakeId, String viewerId, boolean admin) {
        return null;
    }

    /** No database: no catch photos (controller maps to 404). */
    @Override
    public byte[] catchPhoto(String memoId, String photoId) {
        return null;
    }

    /** No database: no water bodies, so every id is "not found" (controller maps to 404). */
    @Override
    public JsonNode regulations(String lakeId) {
        return null;
    }

    /** No database: nothing to find, so every search is an empty page. */
    @Override
    public JsonNode search(RiverSearchCriteria criteria) {
        return JdbcRiverQueryRepository.emptySearch(objectMapper, criteria);
    }
}
