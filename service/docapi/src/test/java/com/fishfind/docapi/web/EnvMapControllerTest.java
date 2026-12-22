package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.EnvMapClient;
import com.fishfind.docapi.repo.EnvMapConflictException;
import com.fishfind.docapi.repo.EnvMapRepository;
import com.fishfind.docapi.repo.EnvMapUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EnvMapController.class)
class EnvMapControllerTest {

    private static final String LAKE = "a55caadf-2892-e811-9104-00155d007b12";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EnvMapRepository repository;

    private JsonNode json(String text) throws Exception {
        return objectMapper.readTree(text);
    }

    @Test
    void lakeShapesNormalizesTheGuidAndIsCachedForAnHour() throws Exception {
        when(repository.lakeShapes(LAKE, 3000)).thenReturn(json("{\"type\":\"FeatureCollection\",\"features\":[]}"));

        mockMvc.perform(get("/api/v1/envmap/lake/{g}/shapes", "{" + LAKE.toUpperCase() + "}").param("detail", "3000"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=3600, private"))
                .andExpect(jsonPath("$.data.type").value("FeatureCollection"));
    }

    @Test
    void lakeDepthNormalizesTheGuidPassesDetailAndLimitAndIsCachedForAnHour() throws Exception {
        when(repository.lakeDepth(LAKE, 3000, 300))
                .thenReturn(json("{\"type\":\"FeatureCollection\",\"maxDepthM\":12.8,\"features\":[]}"));

        mockMvc.perform(get("/api/v1/envmap/lake/{g}/depth", "{" + LAKE.toUpperCase() + "}")
                        .param("detail", "3000").param("limit", "300"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=3600, private"))
                .andExpect(jsonPath("$.data.maxDepthM").value(12.8));
    }

    @Test
    void boxReadsUseTheMapBoxRules() throws Exception {
        when(repository.shapes(-80.0, 43.0, -79.0, 44.0, 10, null)).thenReturn(json("{\"features\":[]}"));
        when(repository.barriers(-80.0, 43.0, -79.0, 44.0, 20)).thenReturn(json("{\"features\":[1]}"));

        mockMvc.perform(get("/api/v1/envmap/shapes").param("bbox", "-80,43,-79,44").param("zoom", "10"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/envmap/barriers").param("bbox", "-80,43,-79,44").param("limit", "20"))
                .andExpect(jsonPath("$.data.features[0]").value(1));
    }

    @Test
    void badInputIsA400WithoutCallingEnvmap() throws Exception {
        mockMvc.perform(get("/api/v1/envmap/lake/nope/shapes")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/shapes", LAKE).param("detail", "0")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/lake/nope/depth")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/depth", LAKE).param("detail", "0")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/depth", LAKE).param("limit", "2001")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/shapes").param("bbox", "-80,43,-70,44").param("zoom", "10"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/shapes").param("bbox", "-80,43,-79,44")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/barriers").param("bbox", "-80,43,-79,44").param("limit", "5000"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/maps/{id}", LAKE, "0")).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/envmap/lake/{g}/maps", LAKE).contentType(MediaType.APPLICATION_JSON).content("[1]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verifyNoInteractions(repository);
    }

    @Test
    void createIs201WhenCreatedAnd200WhenItExisted() throws Exception {
        when(repository.createMap(eq(LAKE), any())).thenReturn(json("{\"id\":7,\"status\":\"created\"}"),
                json("{\"id\":7,\"status\":\"existing\"}"));
        String body = "{\"kind\":4,\"link\":\"https://x.example\"}";

        mockMvc.perform(post("/api/v1/envmap/lake/{g}/maps", LAKE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value(7));
        mockMvc.perform(post("/api/v1/envmap/lake/{g}/maps", LAKE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("existing"));
        verify(repository, org.mockito.Mockito.times(2)).createMap(LAKE, json(body));
    }

    @Test
    void updateIsPatch_unknownIs404_duplicateIs409() throws Exception {
        when(repository.updateMap(eq(LAKE), eq(5), any())).thenReturn(json("{\"id\":5,\"status\":\"updated\"}"));
        when(repository.updateMap(eq(LAKE), eq(6), any())).thenReturn(null);
        when(repository.updateMap(eq(LAKE), eq(8), any())).thenThrow(new EnvMapConflictException("already attached"));

        mockMvc.perform(patch("/api/v1/envmap/lake/{g}/maps/5", LAKE).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("updated"));
        mockMvc.perform(patch("/api/v1/envmap/lake/{g}/maps/6", LAKE).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("not_found"));
        mockMvc.perform(patch("/api/v1/envmap/lake/{g}/maps/8", LAKE).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("conflict"));
    }

    @Test
    void deleteIsAPostToDelete() throws Exception {
        when(repository.deleteMap(LAKE, 5)).thenReturn(json("{\"id\":5,\"status\":\"deleted\"}"));

        mockMvc.perform(post("/api/v1/envmap/lake/{g}/maps/5/delete", LAKE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("deleted"));
    }

    @Test
    void fileKeepsTypeAndDisposition_missingIs404() throws Exception {
        when(repository.mapFile(LAKE, 2)).thenReturn(new EnvMapClient.FileReply(new byte[] {7, 8},
                "application/gpx+xml", "attachment; filename=track.gpx"));
        when(repository.mapFile(LAKE, 3)).thenReturn(null);

        mockMvc.perform(get("/api/v1/envmap/lake/{g}/maps/2/file", LAKE))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/gpx+xml"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=track.gpx"))
                .andExpect(content().bytes(new byte[] {7, 8}));
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/maps/3/file", LAKE)).andExpect(status().isNotFound());
    }

    @Test
    void envmapDownIsA503() throws Exception {
        when(repository.maps(anyString())).thenThrow(new EnvMapUnavailableException("down", null));

        mockMvc.perform(get("/api/v1/envmap/lake/{g}/maps", LAKE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("unavailable"));
    }

    // ---- water-body documents (1.49.0) ---------------------------------------------------------------------

    @Test
    void documentsListAndOneDocument_unknownIs404() throws Exception {
        when(repository.documents(LAKE)).thenReturn(json("[{\"id\":3,\"name\":\"survey.pdf\"}]"));
        when(repository.document(LAKE, 3)).thenReturn(json("{\"id\":3,\"name\":\"survey.pdf\"}"));
        when(repository.document(LAKE, 4)).thenReturn(null);

        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents", LAKE.toUpperCase()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].name").value("survey.pdf"));
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents/3", LAKE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(3));
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents/4", LAKE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.message").value("No document 4 on water body " + LAKE));
    }

    @Test
    void documentFileKeepsTypeAndDisposition_missingIs404() throws Exception {
        when(repository.documentFile(LAKE, 2)).thenReturn(new EnvMapClient.FileReply(new byte[] {0x25, 0x50},
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "attachment; filename=report.docx"));
        when(repository.documentFile(LAKE, 3)).thenReturn(null);

        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents/2/file", LAKE))
                .andExpect(status().isOk())
                .andExpect(content().contentType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=report.docx"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(new byte[] {0x25, 0x50}));
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents/3/file", LAKE)).andExpect(status().isNotFound());
    }

    @Test
    void createDocumentIs201WhenCreatedAnd200WhenItExisted() throws Exception {
        when(repository.createDocument(eq(LAKE), any())).thenReturn(json("{\"id\":9,\"status\":\"created\"}"),
                json("{\"id\":9,\"status\":\"existing\"}"));
        String body = "{\"name\":\"survey.pdf\",\"data\":\"JVBERi0=\"}";

        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents", LAKE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value(9));
        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents", LAKE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("existing"));
        verify(repository, org.mockito.Mockito.times(2)).createDocument(LAKE, json(body));
    }

    @Test
    void createDocumentPassesEnvmapsFileRuleMessageOn() throws Exception {
        when(repository.createDocument(eq(LAKE), any()))
                .thenThrow(new com.fishfind.docapi.service.InvalidDocumentException("the file content is not PDF"));

        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents", LAKE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"a.pdf\",\"data\":\"TVo=\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("the file content is not PDF"));
    }

    @Test
    void deleteDocumentIsAPostToDelete_unknownIs404() throws Exception {
        when(repository.deleteDocument(LAKE, 5)).thenReturn(json("{\"id\":5,\"status\":\"deleted\"}"));
        when(repository.deleteDocument(LAKE, 6)).thenReturn(null);

        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents/5/delete", LAKE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("deleted"));
        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents/6/delete", LAKE)).andExpect(status().isNotFound());
    }

    @Test
    void documentBadInputIsA400WithoutCallingEnvmap() throws Exception {
        mockMvc.perform(get("/api/v1/envmap/lake/nope/documents")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents/{id}", LAKE, "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("document id must be a positive integer"));
        mockMvc.perform(get("/api/v1/envmap/lake/{g}/documents/{id}/file", LAKE, "x")).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents/{id}/delete", LAKE, "-1")).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/envmap/lake/{g}/documents", LAKE).contentType(MediaType.APPLICATION_JSON).content("\"x\""))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    // ---- regulation-zone shapes (1.54.0, admin only) ---------------------------------------------------------

    private static final String ADMIN = "admin";

    @Test
    void zonesAreForAdminsOnly_readsIncluded() throws Exception {
        String body = "{\"country\":\"CA\",\"state\":\"ON\",\"zone\":10,\"geometry\":{}}";
        mockMvc.perform(get("/api/v1/envmap/zones")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/envmap/zones").header(ViewerRole.HEADER, "user")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/envmap/zones/3").header(ViewerRole.HEADER, "guest")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/envmap/zones").header(ViewerRole.HEADER, "user")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("forbidden"));
        mockMvc.perform(patch("/api/v1/envmap/zones/3").contentType(MediaType.APPLICATION_JSON).content("{\"zone\":2}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/envmap/zones/3/delete")).andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @Test
    void zoneListPassesUpperCaseFilters_oneZoneUnknownIs404() throws Exception {
        when(repository.regulationZones("CA", "ON")).thenReturn(json("[{\"id\":1,\"zone\":10}]"));
        when(repository.regulationZones(null, null)).thenReturn(json("[]"));
        when(repository.regulationZone(1)).thenReturn(json("{\"type\":\"Feature\",\"id\":1}"));
        when(repository.regulationZone(2)).thenReturn(null);

        mockMvc.perform(get("/api/v1/envmap/zones").param("country", "ca").param("state", " on ")
                        .header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].zone").value(10));
        mockMvc.perform(get("/api/v1/envmap/zones").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        mockMvc.perform(get("/api/v1/envmap/zones/1").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.type").value("Feature"));
        mockMvc.perform(get("/api/v1/envmap/zones/2").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.message").value("No regulation zone 2"));
    }

    @Test
    void zonesAtAPointReturnBothCountries_filterAndBadPointChecked() throws Exception {
        when(repository.regulationZonesAt(-77.5, 43.6, null, null))
                .thenReturn(json("[{\"id\":1,\"country\":\"CA\"},{\"id\":2,\"country\":\"US\"}]"));
        when(repository.regulationZonesAt(-77.5, 43.6, "US", "NY")).thenReturn(json("[{\"id\":2,\"country\":\"US\"}]"));

        mockMvc.perform(get("/api/v1/envmap/zones/at").param("lon", "-77.5").param("lat", "43.6")
                        .header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(get("/api/v1/envmap/zones/at").param("lon", "-77.5").param("lat", "43.6")
                        .param("country", "us").param("state", "ny").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(2));
        mockMvc.perform(get("/api/v1/envmap/zones/at").param("lon", "-77.5").param("lat", "43.6"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/envmap/zones/at").param("lat", "43").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/zones/at").param("lon", "-200").param("lat", "43")
                        .header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/zones/at").param("lon", "-77").param("lat", "43").param("state", "NY")
                        .header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createZoneIs201_duplicateIs409WithEnvmapsMessage() throws Exception {
        String body = "{\"country\":\"CA\",\"state\":\"ON\",\"zone\":10,\"geometry\":{\"type\":\"Polygon\"}}";
        when(repository.createRegulationZone(any())).thenReturn(json("{\"id\":4,\"status\":\"created\"}"))
                .thenThrow(new EnvMapConflictException("Zone 10 of CA ON is already stored as id 4; update it instead"));

        mockMvc.perform(post("/api/v1/envmap/zones").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value(4));
        mockMvc.perform(post("/api/v1/envmap/zones").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value("Zone 10 of CA ON is already stored as id 4; update it instead"));
        verify(repository, org.mockito.Mockito.times(2)).createRegulationZone(json(body));
    }

    @Test
    void updateAndDeleteZone_unknownIs404() throws Exception {
        when(repository.updateRegulationZone(eq(4), any())).thenReturn(json("{\"id\":4,\"status\":\"updated\"}"));
        when(repository.updateRegulationZone(eq(5), any())).thenReturn(null);
        when(repository.deleteRegulationZone(4)).thenReturn(json("{\"id\":4,\"status\":\"deleted\"}"));
        when(repository.deleteRegulationZone(5)).thenReturn(null);

        mockMvc.perform(patch("/api/v1/envmap/zones/4").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"FMZ 10\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("updated"));
        mockMvc.perform(patch("/api/v1/envmap/zones/5").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/envmap/zones/4/delete").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("deleted"));
        mockMvc.perform(post("/api/v1/envmap/zones/5/delete").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isNotFound());
    }

    @Test
    void zoneBadInputIsA400WithoutCallingEnvmap() throws Exception {
        mockMvc.perform(get("/api/v1/envmap/zones").param("state", "ON").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("state needs country"));
        mockMvc.perform(get("/api/v1/envmap/zones").param("country", "CAN").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/zones/0").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("zone id must be a positive integer"));
        mockMvc.perform(post("/api/v1/envmap/zones/x/delete").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/envmap/zones").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("[1]"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    // ---- map-zone shapes (1.55.0, admin only) ----------------------------------------------------------------

    @Test
    void mapZonesAreForAdminsOnly_readsIncluded() throws Exception {
        mockMvc.perform(get("/api/v1/envmap/map-zones")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.message").value("Map zones are for admins only"));
        mockMvc.perform(get("/api/v1/envmap/map-zones/at").param("lon", "-87").param("lat", "33")
                .header(ViewerRole.HEADER, "user")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/envmap/map-zones/3").header(ViewerRole.HEADER, "guest")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/envmap/map-zones").header(ViewerRole.HEADER, "user")
                .contentType(MediaType.APPLICATION_JSON).content("{\"level\":\"state\"}")).andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/envmap/map-zones/3").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/envmap/map-zones/3/delete")).andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @Test
    void mapZoneListPassesNormalisedFilters_atPoint_oneUnknownIs404() throws Exception {
        when(repository.mapZones("US", "AL", "county", "Bibb", "bi", 20)).thenReturn(json("[{\"id\":1,\"level\":\"county\"}]"));
        when(repository.mapZones(null, null, null, null, null, null)).thenReturn(json("[]"));
        when(repository.mapZonesAt(-87.15, 32.95, "US", "municipality")).thenReturn(json("[{\"id\":2}]"));
        when(repository.mapZone(1)).thenReturn(json("{\"type\":\"Feature\",\"id\":1}"));
        when(repository.mapZone(2)).thenReturn(null);

        mockMvc.perform(get("/api/v1/envmap/map-zones").param("country", "us").param("state", " al ")
                        .param("level", "County").param("county", " Bibb ").param("q", "bi").param("limit", "20")
                        .header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].level").value("county"));
        mockMvc.perform(get("/api/v1/envmap/map-zones").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        mockMvc.perform(get("/api/v1/envmap/map-zones/at").param("lon", "-87.15").param("lat", "32.95")
                        .param("country", "us").param("level", "MUNICIPALITY").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(2));
        mockMvc.perform(get("/api/v1/envmap/map-zones/1").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.type").value("Feature"));
        mockMvc.perform(get("/api/v1/envmap/map-zones/2").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.message").value("No map zone 2"));
    }

    @Test
    void createMapZoneIs201_duplicateIs409WithEnvmapsMessage() throws Exception {
        String body = "{\"level\":\"county\",\"country\":\"US\",\"state\":\"AL\",\"county\":\"Bibb\",\"geometry\":{\"type\":\"Polygon\"}}";
        when(repository.createMapZone(any())).thenReturn(json("{\"id\":4,\"status\":\"created\"}"))
                .thenThrow(new EnvMapConflictException("This county is already stored as id 4; update it instead"));

        mockMvc.perform(post("/api/v1/envmap/map-zones").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value(4));
        mockMvc.perform(post("/api/v1/envmap/map-zones").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value("This county is already stored as id 4; update it instead"));
        verify(repository, org.mockito.Mockito.times(2)).createMapZone(json(body));
    }

    @Test
    void updateAndDeleteMapZone_unknownIs404() throws Exception {
        when(repository.updateMapZone(eq(4), any())).thenReturn(json("{\"id\":4,\"status\":\"updated\"}"));
        when(repository.updateMapZone(eq(5), any())).thenReturn(null);
        when(repository.deleteMapZone(4)).thenReturn(json("{\"id\":4,\"status\":\"deleted\"}"));
        when(repository.deleteMapZone(5)).thenReturn(null);

        mockMvc.perform(patch("/api/v1/envmap/map-zones/4").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Bibb County\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("updated"));
        mockMvc.perform(patch("/api/v1/envmap/map-zones/5").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/envmap/map-zones/4/delete").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("deleted"));
        mockMvc.perform(post("/api/v1/envmap/map-zones/5/delete").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isNotFound());
    }

    @Test
    void mapZoneBadInputIsA400WithoutCallingEnvmap() throws Exception {
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("state", "AL").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("state needs country"));
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("country", "US").param("county", "Bibb")
                .header(ViewerRole.HEADER, ADMIN)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("level", "town").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("limit", "0").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("limit", "x").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/map-zones/at").param("lon", "-200").param("lat", "33")
                .header(ViewerRole.HEADER, ADMIN)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/envmap/map-zones/0").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/envmap/map-zones").header(ViewerRole.HEADER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("[1]"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    @Test
    void mapZoneRegionLevelIsPassedOn() throws Exception {
        when(repository.mapZones("CA", "QC", "region", null, null, null)).thenReturn(json("[{\"id\":5,\"level\":\"region\"}]"));
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("country", "CA").param("state", "QC").param("level", "Region")
                        .header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].level").value("region"));
        mockMvc.perform(get("/api/v1/envmap/map-zones").param("level", "parish").header(ViewerRole.HEADER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("level must be country, state, region, county or municipality"));
    }
}
