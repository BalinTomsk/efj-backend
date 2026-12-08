package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.service.InvalidDocumentException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@link EnvMapRiverQueryRepository}: waterfalls and dams from envmap, everything else from the delegate. */
class EnvMapRiverQueryRepositoryTest {

    private static final String LAKE = "4094E667-BBE3-11D8-92E2-080020A0F4C9";
    private static final String LOWER = LAKE.toLowerCase();

    private final ObjectMapper om = new ObjectMapper();
    private final RiverQueryRepository sql = mock(RiverQueryRepository.class);
    private final EnvMapRepository envMap = mock(EnvMapRepository.class);
    private final LakeNameRepository lakes = ids -> Map.of(LAKE, new LakeNameRepository.LakeName(LAKE, "Grand River", 2));
    private final EnvMapRiverQueryRepository repository = new EnvMapRiverQueryRepository(sql, lakes, envMap, om);

    private JsonNode json(String text) throws Exception {
        return om.readTree(text.replace('\'', '"'));
    }

    private JsonNode layers() throws Exception {
        return json("{'lakeId':'" + LOWER + "','waterfalls':[],'dams':[{'barDeg':12,'lat':43.5,'lon':-80.4,"
                + "'id':'aaaaaaaa-0000-0000-0000-000000000001','name':'Shand Dam','type':'Dam','CGNDB':null,"
                + "'chnFeatureId':'bbbbbbbb-0000-0000-0000-000000000002','cabdId':'cc-dd','province':'ON',"
                + "'linkMethod':'manual','linkDistanceM':5}]}");
    }

    private static final String DAM = "{'id':'AAAAAAAA-0000-0000-0000-000000000001','name':'Shand Dam','type':'Dam',"
            + "'CGNDB':null,'chnFeatureId':'BBBBBBBB-0000-0000-0000-000000000002','cabdId':'cc-dd','lat':43.5,"
            + "'lon':-80.4,'province':'ON','linkMethod':'manual','linkDistanceM':5,'barDeg':12}";

    @Test
    void barriersKeepTheOldDocument() throws Exception {
        when(envMap.lakeBarriers(LOWER)).thenReturn(layers());

        assertThat(repository.barriers(LOWER).toString()).isEqualTo(json("{'guid':'" + LAKE
                + "','lakeName':'Grand River','waterfalls':[],'dams':[" + DAM + "]}").toString());
    }

    @Test
    void anUnknownAngleIsNullAndAMissingOneIsNullToo() throws Exception {
        when(envMap.lakeBarriers(LOWER)).thenReturn(json("{'lakeId':'" + LOWER + "','dams':[],'waterfalls':["
                + "{'id':'a1','lat':46,'lon':-65,'barDeg':null},{'id':'a2','lat':46.1,'lon':-65.1}]}"));

        JsonNode falls = repository.barriers(LOWER).path("waterfalls");
        assertThat(falls.get(0).has("barDeg")).isTrue();
        assertThat(falls.get(0).get("barDeg").isNull()).isTrue();
        assertThat(falls.get(1).get("barDeg").isNull()).isTrue();
    }

    @Test
    void anUnknownWaterBodyIsNullAndEnvmapIsNotAsked() {
        assertThat(new EnvMapRiverQueryRepository(sql, ids -> Map.of(), envMap, om).barriers(LOWER)).isNull();
        verifyNoInteractions(envMap);
    }

    @Test
    void barriersWithEnvmapDownAreUnavailable() {
        when(envMap.lakeBarriers(LOWER)).thenThrow(new EnvMapUnavailableException("down", null));
        assertThatThrownBy(() -> repository.barriers(LOWER)).isInstanceOf(EnvMapUnavailableException.class);
    }

    @Test
    void theDescriptionTakesItsArraysFromEnvmapInPlace() throws Exception {
        JsonNode fromSql = json("{'guid':'" + LAKE + "','waterfalls':[{'name':'stale'}],'dams':[],'last':1}");
        when(sql.description("{" + LAKE + "}")).thenReturn(fromSql);
        when(envMap.lakeBarriers(LOWER)).thenReturn(layers());

        assertThat(repository.description("{" + LAKE + "}").toString()).isEqualTo(json("{'guid':'" + LAKE
                + "','waterfalls':[],'dams':[" + DAM + "],'last':1}").toString());
        assertThat(fromSql.at("/waterfalls/0/name").asText()).isEqualTo("stale");     // the delegate's copy is not touched
    }

    @Test
    void theDescriptionLeavesTheArraysOutWhenEnvmapFails() throws Exception {
        for (RuntimeException failure : new RuntimeException[] {new EnvMapUnavailableException("down", null),
                new InvalidDocumentException("bad id")}) {
            EnvMapRepository down = mock(EnvMapRepository.class);
            when(down.lakeBarriers(LOWER)).thenThrow(failure);
            when(sql.description(LOWER)).thenReturn(json("{'guid':'" + LAKE + "','waterfalls':[],'dams':[],'last':1}"));

            assertThat(new EnvMapRiverQueryRepository(sql, lakes, down, om).description(LOWER).toString())
                    .isEqualTo(json("{'guid':'" + LAKE + "','last':1}").toString());
        }
    }

    @Test
    void anUnknownDescriptionStaysNull() {
        assertThat(repository.description(LOWER)).isNull();
        verifyNoInteractions(envMap);
        verify(sql).description(LOWER);
    }
}
