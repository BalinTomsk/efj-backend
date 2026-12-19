package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@link RiverQueryRepository} with the waterfalls and dams from the envmap service (1.47.0). Every other method goes to
 * the delegate unchanged.
 * <ul>
 *   <li>{@link #barriers}: the name and the water body's existence from SQL Server, the arrays from envmap. The document
 *   keeps 1.24.0's shape ({@code dbo.fn_lake_barriers_json}, which this replaces): {@code {guid, lakeName, waterfalls,
 *   dams}}, ids in upper case; since 1.48.0 each item also
 *   carries envmap's {@code barDeg} (the map symbol rotation, 0..179, null = unknown). envmap down = 503.</li>
 *   <li>{@link #description}: SQL Server's document with its {@code waterfalls} / {@code dams} replaced. envmap down:
 *   the two fields are left out, never sent empty (empty reads as "this water body has none"), and the rest of the
 *   document is answered.</li>
 * </ul>
 */
public class EnvMapRiverQueryRepository implements RiverQueryRepository {

    private static final Logger log = LoggerFactory.getLogger(EnvMapRiverQueryRepository.class);

    private static final List<String> BARRIER_FIELDS = List.of("id", "name", "type", "CGNDB", "chnFeatureId", "cabdId",
            "lat", "lon", "province", "linkMethod", "linkDistanceM", "barDeg");

    private final RiverQueryRepository delegate;
    private final LakeNameRepository lakes;
    private final EnvMapRepository envMap;
    private final ObjectMapper objectMapper;

    public EnvMapRiverQueryRepository(RiverQueryRepository delegate, LakeNameRepository lakes, EnvMapRepository envMap,
                                      ObjectMapper objectMapper) {
        this.delegate = delegate;
        this.lakes = lakes;
        this.envMap = envMap;
        this.objectMapper = objectMapper;
    }

    @Override
    public JsonNode barriers(String lakeId) {
        Map<String, LakeNameRepository.LakeName> found = lakes.byIds(List.of(lakeId));
        if (found.isEmpty()) {
            return null;
        }
        LakeNameRepository.LakeName lake = found.values().iterator().next();
        JsonNode data = layers(lake.lakeId());
        ObjectNode doc = objectMapper.createObjectNode();
        doc.put("guid", lake.lakeId());
        doc.put("lakeName", lake.lakeName());
        doc.set("waterfalls", barrierList(data.path("waterfalls")));
        doc.set("dams", barrierList(data.path("dams")));
        return doc;
    }

    @Override
    public JsonNode description(String lakeId) {
        JsonNode document = delegate.description(lakeId);
        if (!(document instanceof ObjectNode original)) {
            return document;
        }
        ObjectNode doc = original.deepCopy();
        try {
            // the document's own guid: the path's may be written in a form envmap does not accept
            JsonNode data = layers(doc.path("guid").asText(lakeId));
            doc.set("waterfalls", barrierList(data.path("waterfalls")));
            doc.set("dams", barrierList(data.path("dams")));
        } catch (EnvMapUnavailableException | InvalidDocumentException ex) {
            log.warn("Description of {} answered without waterfalls and dams: {}", lakeId, ex.getMessage());
            doc.remove("waterfalls");
            doc.remove("dams");
        }
        return doc;
    }

    private JsonNode layers(String lakeId) {
        JsonNode data = envMap.lakeBarriers(lakeId.toLowerCase(Locale.ROOT));
        if (data == null || !data.path("waterfalls").isArray() || !data.path("dams").isArray()) {
            throw new EnvMapUnavailableException("envmap answered no barriers document", null);
        }
        return data;
    }

    private ArrayNode barrierList(JsonNode items) {
        ArrayNode list = objectMapper.createArrayNode();
        for (JsonNode item : items) {
            ObjectNode out = list.addObject();
            for (String field : BARRIER_FIELDS) {
                JsonNode v = item.get(field);
                if (v == null || v.isNull()) {
                    out.putNull(field);
                } else if (field.equals("id") || field.equals("chnFeatureId")) {
                    out.put(field, v.asText().toUpperCase(Locale.ROOT));
                } else {
                    out.set(field, v);
                }
            }
        }
        return list;
    }

    // ---- the rest is the delegate's ------------------------------------------------------------------------------

    @Override
    public JsonNode unfished(String country, String state, int river) {
        return delegate.unfished(country, state, river);
    }

    @Override
    public JsonNode weather(String lakeId) {
        return delegate.weather(lakeId);
    }

    @Override
    public JsonNode fish(String lakeId) {
        return delegate.fish(lakeId);
    }

    @Override
    public JsonNode source(String lakeId) {
        return delegate.source(lakeId);
    }

    @Override
    public JsonNode mouth(String lakeId) {
        return delegate.mouth(lakeId);
    }

    @Override
    public JsonNode tributaries(String lakeId, int limit) {
        return delegate.tributaries(lakeId, limit);
    }

    @Override
    public JsonNode mapPoints(String lakeId, String viewerId, boolean admin) {
        return delegate.mapPoints(lakeId, viewerId, admin);
    }

    @Override
    public JsonNode catches(String lakeId, String viewerId, boolean admin, int limit) {
        return delegate.catches(lakeId, viewerId, admin, limit);
    }

    @Override
    public JsonNode viewer(String lakeId, boolean trial, String viewerId, boolean admin) {
        return delegate.viewer(lakeId, trial, viewerId, admin);
    }

    @Override
    public byte[] lakePhoto(int imageId) {
        return delegate.lakePhoto(imageId);
    }

    @Override
    public JsonNode fishing(String lakeId, String viewerId, boolean admin) {
        return delegate.fishing(lakeId, viewerId, admin);
    }

    @Override
    public byte[] catchPhoto(String memoId, String photoId) {
        return delegate.catchPhoto(memoId, photoId);
    }

    @Override
    public JsonNode regulations(String lakeId) {
        return delegate.regulations(lakeId);
    }

    @Override
    public JsonNode search(RiverSearchCriteria criteria) {
        return delegate.search(criteria);
    }
}
