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
}
