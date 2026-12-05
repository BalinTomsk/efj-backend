package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@link EnvMapMapQueryRepository}, {@link JdbcLakeNameRepository}, the cache and the in-memory stub. */
class MapRepositoryTest {

    private final ObjectMapper om = new ObjectMapper();

    private static final String LAKE = "4094E667-BBE3-11D8-92E2-080020A0F4C9";

    private JsonNode json(String text) throws Exception {
        return om.readTree(text.replace('\'', '"'));
    }

    private static String feature(int id, String lakeId, String geometry) {
        return "{'type':'Feature','properties':{'id':" + id + ",'kind':'line','lakeId':'" + lakeId + "'},'geometry':"
                + geometry + "}";
    }

    private static final String LINE = "{'type':'LineString','coordinates':[[-80.0,43.0],[-79.9,43.1]]}";

    private EnvMapRepository envMapWith(String features) throws Exception {
        EnvMapRepository envMap = mock(EnvMapRepository.class);
        when(envMap.shapes(-80.0, 43.0, -79.5, 43.5, 10, 500)).thenReturn(json("{'zoom':10,'bbox':[-80,43,-79.5,43.5],"
                + "'type':'FeatureCollection','features':[" + features + "],'truncated':true,'toleranceM':111.5}"));
        return envMap;
    }

    @Test
    void shapesCarryTheNameAndTypeFromSqlServer() throws Exception {
        EnvMapRepository envMap = envMapWith(feature(7, LAKE.toLowerCase(), LINE) + ","
                + feature(8, "00000000-0000-0000-0000-000000000001", LINE));
        LakeNameRepository lakes = ids -> {
            assertThat(ids).containsExactly(LAKE, "00000000-0000-0000-0000-000000000001");
            return Map.of(LAKE, new LakeNameRepository.LakeName(LAKE, "Grand River", 2));
        };

        JsonNode doc = new EnvMapMapQueryRepository(envMap, lakes, om).shapes(-80.0, 43.0, -79.5, 43.5, 10, 500);

        // 1.33.0's document, in its order; the water body SQL Server does not know is left out
        assertThat(doc.toString()).isEqualTo(json("{'type':'FeatureCollection','bbox':[-80,43,-79.5,43.5],'zoom':10,"
                + "'toleranceM':111.5,'truncated':true,'features':[{'type':'Feature','properties':{'id':7,'lakeId':'"
                + LAKE + "','lakeName':'Grand River','locType':2,'kind':'line'},'geometry':" + LINE + "}]}").toString());
    }

    @Test
    void aGeometryCollectionIsSplitAndItsPointsAreLeftOut() throws Exception {
        String polygon = "{'type':'Polygon','coordinates':[[[0,0],[1,0],[1,1],[0,0]]]}";
        EnvMapRepository envMap = envMapWith(feature(9, LAKE, "{'type':'GeometryCollection','geometries':["
                + "{'type':'Point','coordinates':[0,0]},{'type':'GeometryCollection','geometries':[" + polygon + "]},"
                + LINE + "]}"));
        LakeNameRepository lakes = ids -> Map.of(LAKE, new LakeNameRepository.LakeName(LAKE, null, null));

        JsonNode features = new EnvMapMapQueryRepository(envMap, lakes, om)
                .shapes(-80.0, 43.0, -79.5, 43.5, 10, 500).get("features");

        assertThat(features.size()).isEqualTo(2);
        assertThat(features.get(0).at("/geometry/type").asText()).isEqualTo("Polygon");
        assertThat(features.get(1).at("/geometry/type").asText()).isEqualTo("LineString");
        assertThat(features.get(1).at("/properties/id").asInt()).isEqualTo(9);
        assertThat(features.get(0).get("properties").has("lakeName")).isFalse();
        assertThat(features.get(0).get("properties").has("locType")).isFalse();
    }

    @Test
    void noShapesDocumentFromEnvmapIsUnavailable() {
        assertThatThrownBy(() -> new EnvMapMapQueryRepository(mock(EnvMapRepository.class), ids -> Map.of(), om)
                .shapes(-1, 1, 0, 2, 10, 500)).isInstanceOf(EnvMapUnavailableException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void namesAreReadInOneCallAndKeyedByUpperCaseGuid() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("[{\"lakeId\":\"" + LAKE + "\",\"lakeName\":null,\"locType\":1}]");
        when(jdbc.query(eq(JdbcLakeNameRepository.NAMES_SQL), any(PreparedStatementSetter.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    ((PreparedStatementSetter) inv.getArgument(1)).setValues(ps);
                    return java.util.Collections.singletonList(((RowMapper<String>) inv.getArgument(2)).mapRow(rs, 0));
                });

        var found = new JdbcLakeNameRepository(jdbc, om).byIds(List.of(LAKE));

        assertThat(found).containsOnlyKeys(LAKE);
        assertThat(found.get(LAKE).lakeName()).isNull();
        assertThat(found.get(LAKE).locType()).isEqualTo(1);
        verify(ps).setNString(1, "[\"" + LAKE + "\"]");
    }

    @Test
    void noIdsCostNoQuery() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        assertThat(new JdbcLakeNameRepository(jdbc, om).byIds(List.of())).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    void cacheServesTheSameTileUntilItExpires() {
        AtomicInteger calls = new AtomicInteger();
        MapQueryRepository delegate = (w, s, e, n, z, l) -> {
            calls.incrementAndGet();
            return om.createObjectNode().put("zoom", z);
        };
        AtomicLong now = new AtomicLong(1_000_000L);
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
        CachingMapQueryRepository cache = new CachingMapQueryRepository(delegate, clock);

        cache.shapes(-1, 1, 0, 2, 10, 500);
        cache.shapes(-1, 1, 0, 2, 10, 500);
        cache.shapes(-1, 1, 0, 2, 11, 500);
        assertThat(calls.get()).isEqualTo(2);
        assertThat(cache.size()).isEqualTo(2);

        now.addAndGet(CachingMapQueryRepository.TTL_MILLIS + 1);
        cache.shapes(-1, 1, 0, 2, 10, 500);
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void withoutADatabaseEveryBoxIsEmpty() {
        JsonNode doc = new InMemoryMapQueryRepository(om).shapes(-1, 1, 0, 2, 10, 500);
        assertThat(doc.get("type").asText()).isEqualTo("FeatureCollection");
        assertThat(doc.get("bbox").size()).isEqualTo(4);
        assertThat(doc.get("features").isEmpty()).isTrue();
        assertThat(doc.get("truncated").asBoolean()).isFalse();
    }
}
