package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** In-memory water list (default, no-database profile): every list is empty and there is no last-edited water body. */
public class InMemoryWaterListQueryRepository implements WaterListQueryRepository {

    private final ObjectMapper objectMapper;

    public InMemoryWaterListQueryRepository(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public JsonNode letters(String country, String state, int locType) {
        ObjectNode doc = objectMapper.createObjectNode();
        doc.putArray("letters");
        return doc;
    }

    @Override
    public JsonNode page(String country, String state, int locType, String letter, int page) {
        return items();
    }

    @Override
    public JsonNode search(String query) {
        return items();
    }

    @Override
    public JsonNode near(double lat, double lon, double radiusKm) {
        return items();
    }

    @Override
    public JsonNode lastEdited() {
        return null;
    }

    private JsonNode items() {
        ObjectNode doc = objectMapper.createObjectNode();
        doc.putArray("items");
        return doc;
    }
}
