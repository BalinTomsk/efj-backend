package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code /api/v1/map/shapes} from the envmap service (1.47.0), with {@code lakeName} / {@code locType} added from SQL
 * Server. The document keeps 1.33.0's shape ({@code dbo.fn_shapes_bbox_geojson}, which this replaces): feature
 * properties {@code id, lakeId (upper case), lakeName, locType, kind} (the two SQL Server values left out when null),
 * only water bodies SQL Server knows, and no {@code GeometryCollection}: envmap can answer one for a collapsed or mixed
 * shape, so it is split into one feature per line or polygon, points left out.
 */
public class EnvMapMapQueryRepository implements MapQueryRepository {

    private final EnvMapRepository envMap;
    private final LakeNameRepository lakes;
    private final ObjectMapper objectMapper;

    public EnvMapMapQueryRepository(EnvMapRepository envMap, LakeNameRepository lakes, ObjectMapper objectMapper) {
        this.envMap = envMap;
        this.lakes = lakes;
        this.objectMapper = objectMapper;
    }

    @Override
    public JsonNode shapes(double west, double south, double east, double north, int zoom, int limit) {
        JsonNode data = envMap.shapes(west, south, east, north, zoom, limit);
        if (data == null || !data.path("features").isArray()) {
            throw new EnvMapUnavailableException("envmap answered no shapes document", null);
        }
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode f : data.path("features")) {
            ids.add(lakeId(f));
        }
        Map<String, LakeNameRepository.LakeName> names = lakes.byIds(ids);

        ObjectNode doc = objectMapper.createObjectNode();
        for (String field : List.of("type", "bbox", "zoom", "toleranceM", "truncated")) {
            doc.set(field, data.get(field));
        }
        ArrayNode features = doc.putArray("features");
        for (JsonNode f : data.path("features")) {
            LakeNameRepository.LakeName lake = names.get(lakeId(f));
            if (lake == null) {
                continue;
            }
            for (JsonNode geometry : parts(f.path("geometry"), new ArrayList<>())) {
                ObjectNode out = features.addObject();
                out.put("type", "Feature");
                ObjectNode p = out.putObject("properties");
                p.set("id", f.path("properties").get("id"));
                p.put("lakeId", lake.lakeId());
                if (lake.lakeName() != null) {
                    p.put("lakeName", lake.lakeName());
                }
                if (lake.locType() != null) {
                    p.put("locType", lake.locType());
                }
                p.set("kind", f.path("properties").get("kind"));
                out.set("geometry", geometry);
            }
        }
        return doc;
    }

    private static String lakeId(JsonNode feature) {
        return feature.path("properties").path("lakeId").asText().toUpperCase(Locale.ROOT);
    }

    /** The lines and polygons of a geometry: itself, or the members of a collection, however deep. */
    private static List<JsonNode> parts(JsonNode geometry, List<JsonNode> into) {
        String type = geometry.path("type").asText();
        if ("GeometryCollection".equals(type)) {
            geometry.path("geometries").forEach(g -> parts(g, into));
        } else if (!type.isEmpty() && !type.endsWith("Point")) {
            into.add(geometry);
        }
        return into;
    }
}
