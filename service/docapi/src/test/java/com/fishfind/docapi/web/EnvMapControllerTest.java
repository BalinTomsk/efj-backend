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
}
