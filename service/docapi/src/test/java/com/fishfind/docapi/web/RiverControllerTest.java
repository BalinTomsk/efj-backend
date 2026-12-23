package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.RiverDescriptionCommandRepository;
import com.fishfind.docapi.repo.RiverFishCommandRepository;
import com.fishfind.docapi.repo.RiverLinkCommandRepository;
import com.fishfind.docapi.repo.RiverQueryRepository;
import com.fishfind.docapi.repo.RiverSearchCriteria;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RiverController.class)
class RiverControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private RiverQueryRepository queryRepository;

    @MockBean
    private RiverFishCommandRepository fishCommandRepository;

    @MockBean
    private RiverDescriptionCommandRepository descriptionCommandRepository;

    @MockBean
    private RiverLinkCommandRepository linkCommandRepository;

    @Test
    void unfishedMapsTheRepositoryResultIntoTheEnvelope() throws Exception {
        when(queryRepository.unfished("CA", "NL", 2)).thenReturn(objectMapper.readTree(
                "{\"found\":true,\"country\":\"CA\",\"state\":\"NL\",\"river\":2,"
                        + "\"lake_id\":\"abc\",\"lake_name\":\"Some River\",\"mouth_name\":\"Sea\","
                        + "\"CGNDB\":\"AAAAA\",\"throwing\":\"BBBBB,CCCCC\"}"));

        mockMvc.perform(get("/api/v1/river/unfished")
                        .param("country", "CA").param("state", "NL").param("river", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.found").value(true))
                .andExpect(jsonPath("$.data.lake_id").value("abc"))
                .andExpect(jsonPath("$.data.lake_name").value("Some River"))
                .andExpect(jsonPath("$.data.throwing").value("BBBBB,CCCCC"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
    }

    @Test
    void missingParamsFallBackToTheDefaults() throws Exception {
        when(queryRepository.unfished("CA", "ON", 2))
                .thenReturn(objectMapper.readTree("{\"found\":false,\"country\":\"CA\",\"state\":\"ON\",\"river\":2}"));

        mockMvc.perform(get("/api/v1/river/unfished"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.found").value(false));
        verify(queryRepository).unfished("CA", "ON", 2);  // CA / ON / 2 defaults
    }

    @Test
    void badCodesAndRiverAreCleanedNotRejected() throws Exception {
        when(queryRepository.unfished("CA", "ON", 2))
                .thenReturn(objectMapper.createObjectNode().put("found", false));

        // country "usa" (3 chars) -> CA; state "n1" (digit) -> ON; river 999 (not a valid locType) -> 2
        mockMvc.perform(get("/api/v1/river/unfished")
                        .param("country", "usa").param("state", "n1").param("river", "999"))
                .andExpect(status().isOk());
        verify(queryRepository).unfished("CA", "ON", 2);
    }

    @Test
    void lowercaseStateIsUpperCased() throws Exception {
        when(queryRepository.unfished("CA", "BC", 4))
                .thenReturn(objectMapper.createObjectNode().put("found", false));

        mockMvc.perform(get("/api/v1/river/unfished")
                        .param("state", "bc").param("river", "4"))
                .andExpect(status().isOk());
        verify(queryRepository).unfished("CA", "BC", 4);
    }

    // ---- description ----

    @Test
    void descriptionReturnsTheDocumentNestedInTheEnvelope() throws Exception {
        when(queryRepository.description("0c5343a8-849c-20c3-f4d1-0003eb237498")).thenReturn(
                objectMapper.readTree("{\"guid\":\"0C5343A8-…\",\"lakeName\":\"Undersill Lake\",\"cgndb\":\"FCYVT\"}"));

        mockMvc.perform(get("/api/v1/river/description/0c5343a8-849c-20c3-f4d1-0003eb237498"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakeName").value("Undersill Lake"))
                .andExpect(jsonPath("$.data.cgndb").value("FCYVT"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
    }

    private static final String GUELPH = "0c5343a8-849c-20c3-f4d1-0003eb237498";
    private static final String WITH_GALLERY = "{\"lakeName\":\"Guelph Lake\",\"images\":["
            + "{\"id\":1,\"author\":\"Ann\",\"date\":\"2019-05-01\",\"pic\":\"QUJD\"},"
            + "{\"id\":2,\"author\":\"Bob\",\"pic\":\"REVG\"}]}";

    @Test
    void descriptionPhotoFalseLeavesOutOnlyThePics() throws Exception {
        when(queryRepository.description(GUELPH)).thenReturn(objectMapper.readTree(WITH_GALLERY));

        mockMvc.perform(get("/api/v1/river/description/" + GUELPH).param("photo", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakeName").value("Guelph Lake"))
                .andExpect(jsonPath("$.data.images.length()").value(2))
                .andExpect(jsonPath("$.data.images[0].author").value("Ann"))
                .andExpect(jsonPath("$.data.images[0].date").value("2019-05-01"))
                .andExpect(jsonPath("$.data.images[0].pic").doesNotExist())
                .andExpect(jsonPath("$.data.images[1].pic").doesNotExist());
    }

    @Test
    void descriptionPhotoFalseDoesNotChangeTheRepositoryDocument() throws Exception {
        JsonNode cached = objectMapper.readTree(WITH_GALLERY);
        when(queryRepository.description(GUELPH)).thenReturn(cached);

        mockMvc.perform(get("/api/v1/river/description/" + GUELPH).param("photo", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.images[0].pic").doesNotExist());
        org.junit.jupiter.api.Assertions.assertEquals("QUJD", cached.get("images").get(0).get("pic").asText());
    }

    @Test
    void descriptionPhotoTrueOrNoParamKeepsThePics() throws Exception {
        when(queryRepository.description(GUELPH)).thenAnswer(inv -> objectMapper.readTree(WITH_GALLERY));

        mockMvc.perform(get("/api/v1/river/description/" + GUELPH).param("photo", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.images[0].pic").value("QUJD"));
        mockMvc.perform(get("/api/v1/river/description/" + GUELPH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.images[1].pic").value("REVG"));
    }

    @Test
    void descriptionPhotoFalseWithoutGalleryIsUnchanged() throws Exception {
        when(queryRepository.description(GUELPH)).thenReturn(
                objectMapper.readTree("{\"lakeName\":\"Undersill Lake\"}"));

        mockMvc.perform(get("/api/v1/river/description/" + GUELPH).param("photo", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakeName").value("Undersill Lake"));
    }

    @Test
    void descriptionBadPhotoValueIs400() throws Exception {
        mockMvc.perform(get("/api/v1/river/description/" + GUELPH).param("photo", "maybe"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").exists());
    }

    @Test
    void descriptionPhotoFalseUnknownGuidIs404() throws Exception {
        when(queryRepository.description("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/description/00000000-0000-0000-0000-000000000000").param("photo", "false"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void descriptionUnknownGuidReturns404() throws Exception {
        when(queryRepository.description("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/description/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---- fish ----

    @Test
    void fishReturnsTheDocumentNestedInTheEnvelope() throws Exception {
        when(queryRepository.fish("0c5343a8-849c-20c3-f4d1-0003eb237498")).thenReturn(
                objectMapper.readTree("{\"lake_id\":\"0c5343a8-…\",\"fish\":[{\"name\":\"Walleye\",\"latin\":\"Stizostedion vitreum\"}]}"));

        mockMvc.perform(get("/api/v1/river/fish/0c5343a8-849c-20c3-f4d1-0003eb237498"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fish[0].name").value("Walleye"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
    }

    @Test
    void fishUnknownGuidReturns404() throws Exception {
        when(queryRepository.fish("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/fish/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---- PATCH fish (batch upsert) ----

    @Test
    void patchFishReturnsTheUpsertResultsNestedInTheEnvelope() throws Exception {
        String body = "[{\"fishId\":\"a85ebf22-4ab9-4a91-a14a-cef6c8e64d97\",\"link\":\"http://x\",\"trustLevel\":0}]";
        when(fishCommandRepository.upsertFish("0c5343a8-849c-20c3-f4d1-0003eb237498", "[{\"fishId\":\"a85ebf22-4ab9-4a91-a14a-cef6c8e64d97\",\"link\":\"http://x\",\"trustLevel\":0}]"))
                .thenReturn(objectMapper.readTree(
                        "[{\"fishId\":\"A85EBF22-4AB9-4A91-A14A-CEF6C8E64D97\",\"fishName\":\"Bass, Largemouth\",\"action\":\"inserted\"}]"));

        mockMvc.perform(patch("/api/v1/river/fish/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].action").value("inserted"))
                .andExpect(jsonPath("$.data[0].fishName").value("Bass, Largemouth"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void patchFishUnknownLakeGuidReturns404() throws Exception {
        when(fishCommandRepository.upsertFish(eq("00000000-0000-0000-0000-000000000000"), anyString()))
                .thenReturn(null);

        mockMvc.perform(patch("/api/v1/river/fish/00000000-0000-0000-0000-000000000000")
                        .contentType("application/json")
                        .content("[{\"fishId\":\"a85ebf22-4ab9-4a91-a14a-cef6c8e64d97\"}]"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void patchFishEmptyArrayReturns400WithoutCallingTheRepository() throws Exception {
        mockMvc.perform(patch("/api/v1/river/fish/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(fishCommandRepository, never()).upsertFish(anyString(), anyString());
    }

    @Test
    void patchFishNonArrayBodyReturns400() throws Exception {
        mockMvc.perform(patch("/api/v1/river/fish/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("{\"fishId\":\"a85ebf22-4ab9-4a91-a14a-cef6c8e64d97\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void patchFishMissingBodyReturns400() throws Exception {
        mockMvc.perform(patch("/api/v1/river/fish/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void patchFishOversizedBatchReturns400() throws Exception {
        StringBuilder body = new StringBuilder("[");
        for (int i = 0; i < RiverController.MAX_FISH_BATCH + 1; i++) {
            if (i > 0) body.append(',');
            body.append("{\"fishId\":\"a85ebf22-4ab9-4a91-a14a-cef6c8e64d97\"}");
        }
        body.append(']');

        mockMvc.perform(patch("/api/v1/river/fish/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(fishCommandRepository, never()).upsertFish(anyString(), anyString());
    }

    // ---- PATCH description (merge patch) ----

    @Test
    void patchDescriptionReturnsTheResultNestedInTheEnvelope() throws Exception {
        String body = "{\"link\":\"http://x\",\"description\":\"a small stream\"}";
        when(descriptionCommandRepository.patchDescription("0c5343a8-849c-20c3-f4d1-0003eb237498", body))
                .thenReturn(objectMapper.readTree(
                        "{\"lakeId\":\"0C5343A8-…\",\"updated\":[{\"field\":\"link\"},{\"field\":\"description\"}],\"ignored\":[],\"protectedFields\":[]}"));

        mockMvc.perform(patch("/api/v1/river/description/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated[0].field").value("link"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void patchDescriptionUnknownLakeGuidReturns404() throws Exception {
        when(descriptionCommandRepository.patchDescription(eq("00000000-0000-0000-0000-000000000000"), anyString()))
                .thenReturn(null);

        mockMvc.perform(patch("/api/v1/river/description/00000000-0000-0000-0000-000000000000")
                        .contentType("application/json").content("{\"link\":\"http://x\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void patchDescriptionEmptyObjectReturns400WithoutCallingTheRepository() throws Exception {
        mockMvc.perform(patch("/api/v1/river/description/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(descriptionCommandRepository, never()).patchDescription(anyString(), anyString());
    }

    @Test
    void patchDescriptionArrayBodyReturns400() throws Exception {
        mockMvc.perform(patch("/api/v1/river/description/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("[{\"link\":\"http://x\"}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void patchDescriptionMissingBodyReturns400() throws Exception {
        mockMvc.perform(patch("/api/v1/river/description/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void patchDescriptionOversizedBodyReturns400() throws Exception {
        StringBuilder body = new StringBuilder("{");
        for (int i = 0; i < RiverController.MAX_PATCH_FIELDS + 1; i++) {
            if (i > 0) body.append(',');
            body.append("\"field").append(i).append("\":\"x\"");
        }
        body.append('}');

        mockMvc.perform(patch("/api/v1/river/description/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(descriptionCommandRepository, never()).patchDescription(anyString(), anyString());
    }

    // ---- source ----

    @Test
    void sourceReturnsTheDocumentNestedInTheEnvelope() throws Exception {
        when(queryRepository.source("0c5343a8-849c-20c3-f4d1-0003eb237498")).thenReturn(
                objectMapper.readTree("{\"guid\":\"0C5343A8-…\",\"lakeName\":\"Undersill Lake\",\"sources\":[{\"pointName\":\"Origin Creek\"}]}"));

        mockMvc.perform(get("/api/v1/river/source/0c5343a8-849c-20c3-f4d1-0003eb237498"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakeName").value("Undersill Lake"))
                .andExpect(jsonPath("$.data.sources[0].pointName").value("Origin Creek"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
    }

    @Test
    void sourceUnknownGuidReturns404() throws Exception {
        when(queryRepository.source("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/source/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---- mouth ----

    @Test
    void mouthReturnsTheDocumentNestedInTheEnvelope() throws Exception {
        when(queryRepository.mouth("0c5343a8-849c-20c3-f4d1-0003eb237498")).thenReturn(
                objectMapper.readTree("{\"guid\":\"0C5343A8-…\",\"lakeName\":\"Undersill Lake\",\"mouths\":[{\"pointName\":\"Outlet Bay\"}]}"));

        mockMvc.perform(get("/api/v1/river/mouth/0c5343a8-849c-20c3-f4d1-0003eb237498"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mouths[0].pointName").value("Outlet Bay"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
    }

    @Test
    void mouthUnknownGuidReturns404() throws Exception {
        when(queryRepository.mouth("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/mouth/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // ---- tributaries (1.22.0) ----

    @Test
    void tributariesNormalizeTheGuidAndDefaultTheLimit() throws Exception {
        when(queryRepository.tributaries("4094e667-bbe3-11d8-92e2-080020a0f4c9", RiverController.SEARCH_DEFAULT_LIMIT))
                .thenReturn(objectMapper.readTree("{\"guid\":\"4094E667-BBE3-11D8-92E2-080020A0F4C9\","
                        + "\"lakeName\":\"Humber River\",\"total\":1,\"limit\":50,"
                        + "\"tributaries\":[{\"lakeName\":\"East Humber River\",\"link\":\"mouth\"}]}"));

        mockMvc.perform(get("/api/v1/river/tributaries/4094E667BBE311D892E2080020A0F4C9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.tributaries[0].lakeName").value("East Humber River"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void tributariesCapTheLimitAndTreatGarbageAsTheDefault() throws Exception {
        String id = "4094e667-bbe3-11d8-92e2-080020a0f4c9";
        when(queryRepository.tributaries(eq(id), anyInt())).thenReturn(objectMapper.readTree("{\"tributaries\":[]}"));

        mockMvc.perform(get("/api/v1/river/tributaries/" + id).param("limit", "5000")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/river/tributaries/" + id).param("limit", "x")).andExpect(status().isOk());

        verify(queryRepository).tributaries(id, RiverController.SEARCH_MAX_LIMIT);
        verify(queryRepository).tributaries(id, RiverController.SEARCH_DEFAULT_LIMIT);
    }

    @Test
    void tributariesOfAnUnknownGuidAre404() throws Exception {
        when(queryRepository.tributaries("00000000-0000-0000-0000-000000000000", RiverController.SEARCH_DEFAULT_LIMIT))
                .thenReturn(null);

        mockMvc.perform(get("/api/v1/river/tributaries/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void tributariesOfAMalformedGuidAre400AndNeverQuery() throws Exception {
        mockMvc.perform(get("/api/v1/river/tributaries/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(queryRepository, never()).tributaries(anyString(), anyInt());
    }

    // ---- barriers (1.24.0) ----

    @Test
    void barriersNormalizeTheGuidAndReturnBothArrays() throws Exception {
        when(queryRepository.barriers("4094e667-bbe3-11d8-92e2-080020a0f4c9"))
                .thenReturn(objectMapper.readTree("{\"guid\":\"4094E667-BBE3-11D8-92E2-080020A0F4C9\","
                        + "\"lakeName\":\"Exploits River\",\"waterfalls\":[{\"name\":\"Grand Falls\"}],\"dams\":[]}"));

        mockMvc.perform(get("/api/v1/river/barriers/4094E667BBE311D892E2080020A0F4C9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.waterfalls[0].name").value("Grand Falls"))
                .andExpect(jsonPath("$.data.dams").isEmpty())
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void barriersOfAnUnknownGuidAre404() throws Exception {
        when(queryRepository.barriers("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/barriers/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void barriersOfAMalformedGuidAre400AndNeverQuery() throws Exception {
        mockMvc.perform(get("/api/v1/river/barriers/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(queryRepository, never()).barriers(anyString());
    }

    // ---- map points (1.38.0) ----

    @Test
    void mapPointsPassTheSignedInUserAndRoleAndReturnBothLayers() throws Exception {
        when(queryRepository.mapPoints("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", "11111111-2222-3333-4444-555555555555", false))
                .thenReturn(objectMapper.readTree("{\"guid\":\"0C4A6E4C-849C-20C3-9E4F-5E1CBD3A1A11\",\"lakeName\":\"Guelph Lake\","
                        + "\"spots\":[{\"lat\":43.6,\"lon\":-80.25}],"
                        + "\"catches\":[{\"catchLogId\":\"C1\",\"species\":\"Carp, Common\",\"lat\":43.59,\"lon\":-80.24,\"mine\":true}]}"));

        mockMvc.perform(get("/api/v1/river/mappoints/0C4A6E4C849C20C39E4F5E1CBD3A1A11")
                        .header(Caller.USER_HEADER, "11111111-2222-3333-4444-555555555555")
                        .header(ViewerRole.HEADER, "user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.spots[0].lat").value(43.6))
                .andExpect(jsonPath("$.data.catches[0].mine").value(true))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void mapPointsForAnAdminAndForNoUser() throws Exception {
        when(queryRepository.mapPoints(anyString(), any(), anyBoolean()))
                .thenReturn(objectMapper.readTree("{\"guid\":\"x\",\"spots\":[],\"catches\":[]}"));

        mockMvc.perform(get("/api/v1/river/mappoints/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11").header(ViewerRole.HEADER, "admin"))
                .andExpect(status().isOk());
        verify(queryRepository).mapPoints("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", null, true);

        mockMvc.perform(get("/api/v1/river/mappoints/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11").header(Caller.USER_HEADER, "not-a-guid"))
                .andExpect(status().isOk());
        verify(queryRepository).mapPoints("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", null, false);
    }

    @Test
    void mapPointsOfAnUnknownGuidAre404AndOfAMalformedOne400() throws Exception {
        when(queryRepository.mapPoints(anyString(), any(), anyBoolean())).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/mappoints/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));

        mockMvc.perform(get("/api/v1/river/mappoints/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).mapPoints(eq("not-a-guid"), any(), anyBoolean());
    }

    // ---- the website river page (1.64.0) ----

    private static final String VIEWER_GUID = "0c61747e-849c-20c3-5ba4-2c626455a57a";
    private static final String VIEWER_USER = "11111111-2222-3333-4444-555555555555";

    @Test
    void viewerPassesTheSignedInUserAndTheirTrialChoice() throws Exception {
        when(queryRepository.viewer(VIEWER_GUID, false, VIEWER_USER, false))
                .thenReturn(objectMapper.readTree("{\"info\":\"<?xml version=\\\"1.0\\\"?><root/>\",\"has_regulations\":true,"
                        + "\"lake\":{\"source_name\":\"Speed River\"},\"fish\":[{\"fish_name\":\"Perch, Yellow\"}]}"));

        mockMvc.perform(get("/api/v1/river/viewer/0C61747E849C20C35BA42C626455A57A").param("trial", "0")
                        .header(Caller.USER_HEADER, VIEWER_USER).header(ViewerRole.HEADER, "user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.info").value("<?xml version=\"1.0\"?><root/>"))
                .andExpect(jsonPath("$.data.lake.source_name").value("Speed River"))
                .andExpect(jsonPath("$.data.fish[0].fish_name").value("Perch, Yellow"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void viewerIsTheTrialViewForAGuestWhateverItAsksAndForAnyTrialValueButZero() throws Exception {
        when(queryRepository.viewer(anyString(), anyBoolean(), any(), anyBoolean()))
                .thenReturn(objectMapper.readTree("{\"info\":\"x\"}"));

        mockMvc.perform(get("/api/v1/river/viewer/" + VIEWER_GUID).param("trial", "0"))
                .andExpect(status().isOk());
        verify(queryRepository).viewer(VIEWER_GUID, true, null, false);

        mockMvc.perform(get("/api/v1/river/viewer/" + VIEWER_GUID).param("trial", "yes")
                        .header(Caller.USER_HEADER, VIEWER_USER).header(ViewerRole.HEADER, "admin"))
                .andExpect(status().isOk());
        verify(queryRepository).viewer(VIEWER_GUID, true, VIEWER_USER, true);

        mockMvc.perform(get("/api/v1/river/viewer/" + VIEWER_GUID)
                        .header(Caller.USER_HEADER, VIEWER_USER).header(ViewerRole.HEADER, "user"))
                .andExpect(status().isOk());
        verify(queryRepository).viewer(VIEWER_GUID, true, VIEWER_USER, false);
    }

    @Test
    void viewerOfAnUnknownGuidIs404AndOfAMalformedOne400() throws Exception {
        when(queryRepository.viewer(anyString(), anyBoolean(), any(), anyBoolean())).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/viewer/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));

        mockMvc.perform(get("/api/v1/river/viewer/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).viewer(eq("not-a-guid"), anyBoolean(), any(), anyBoolean());
    }

    @Test
    void lakePhotoServesTheBytesWithAnETagAndAnswersARepeatWith304() throws Exception {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};
        when(queryRepository.lakePhoto(180)).thenReturn(jpeg);

        mockMvc.perform(get("/api/v1/river/photo/180"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("ETag", "\"lake-180-7\""))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(jpeg));

        mockMvc.perform(get("/api/v1/river/photo/180").header("If-None-Match", "\"lake-180-7\""))
                .andExpect(status().isNotModified());
    }

    @Test
    void lakePhotoOfAnUnknownOrNonPositiveIdIs404() throws Exception {
        when(queryRepository.lakePhoto(anyInt())).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/photo/999999"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/river/photo/0"))
                .andExpect(status().isNotFound());
        verify(queryRepository, never()).lakePhoto(0);
    }

    // ---- the website Fishing page (1.66.0) ----

    private static final String FISHING_MEMO = "01a28c6b-7b3e-7d60-8c02-d5d716488f1e";
    private static final String FISHING_PHOTO = "01a28c6b-7b49-7043-b8af-e9687d479cc9";

    @Test
    void fishingPassesTheSignedInUserAndReturnsTheDocument() throws Exception {
        when(queryRepository.fishing(VIEWER_GUID, VIEWER_USER, false))
                .thenReturn(objectMapper.readTree("{\"river\":{\"lake_name\":\"Speed River\"},\"has_regulations\":false,"
                        + "\"pending_clone_id\":null,\"memos\":[{\"catch_memo_id\":\"" + FISHING_MEMO + "\",\"photos\":[],\"comments\":[]}]}"));

        mockMvc.perform(get("/api/v1/river/fishing/0C61747E849C20C35BA42C626455A57A")
                        .header(Caller.USER_HEADER, VIEWER_USER).header(ViewerRole.HEADER, "user"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.river.lake_name").value("Speed River"))
                .andExpect(jsonPath("$.data.memos[0].catch_memo_id").value(FISHING_MEMO))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void fishingIsTheGuestViewWithoutAUserAndTheAdminViewForAnAdmin() throws Exception {
        when(queryRepository.fishing(anyString(), any(), anyBoolean())).thenReturn(objectMapper.readTree("{\"memos\":[]}"));

        mockMvc.perform(get("/api/v1/river/fishing/" + VIEWER_GUID).header(ViewerRole.HEADER, "admin"))
                .andExpect(status().isOk());
        verify(queryRepository).fishing(VIEWER_GUID, null, true);

        mockMvc.perform(get("/api/v1/river/fishing/" + VIEWER_GUID).header(Caller.USER_HEADER, "not-a-guid"))
                .andExpect(status().isOk());
        verify(queryRepository).fishing(VIEWER_GUID, null, false);

        mockMvc.perform(get("/api/v1/river/fishing/" + VIEWER_GUID)
                        .header(Caller.USER_HEADER, VIEWER_USER).header(ViewerRole.HEADER, "admin"))
                .andExpect(status().isOk());
        verify(queryRepository).fishing(VIEWER_GUID, VIEWER_USER, true);
    }

    @Test
    void fishingOfAnUnknownGuidIs404AndOfAMalformedOne400() throws Exception {
        when(queryRepository.fishing(anyString(), any(), anyBoolean())).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/fishing/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));

        mockMvc.perform(get("/api/v1/river/fishing/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).fishing(eq("not-a-guid"), any(), anyBoolean());
    }

    @Test
    void catchPhotoServesTheBytesWithAnETagAndAnswersARepeatWith304() throws Exception {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4};
        when(queryRepository.catchPhoto(FISHING_MEMO, FISHING_PHOTO)).thenReturn(jpeg);

        mockMvc.perform(get("/api/v1/river/catch-photo/" + FISHING_MEMO.toUpperCase() + "/" + FISHING_PHOTO))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("ETag", "\"catch-" + FISHING_PHOTO + "-8\""))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(jpeg));

        mockMvc.perform(get("/api/v1/river/catch-photo/" + FISHING_MEMO + "/" + FISHING_PHOTO)
                        .header("If-None-Match", "\"catch-" + FISHING_PHOTO + "-8\""))
                .andExpect(status().isNotModified());
    }

    @Test
    void catchPhotoOfAnUnknownPhotoIs404AndOfAMalformedId400() throws Exception {
        when(queryRepository.catchPhoto(anyString(), anyString())).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/catch-photo/" + FISHING_MEMO + "/" + FISHING_PHOTO))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/river/catch-photo/not-a-guid/" + FISHING_PHOTO))
                .andExpect(status().isBadRequest());
        verify(queryRepository, never()).catchPhoto(eq("not-a-guid"), anyString());
    }

    // ---- the website Regulations page (1.67.0) ----

    @Test
    void regulationsReturnsTheDocumentUncached() throws Exception {
        when(queryRepository.regulations(VIEWER_GUID))
                .thenReturn(objectMapper.readTree("{\"river\":null,\"header\":{\"lake_name\":\"Speed River\"},"
                        + "\"first_zone\":16,\"rules\":[{\"reg_year\":2026,\"reg_level\":2}]}"));

        mockMvc.perform(get("/api/v1/river/regulations/" + VIEWER_GUID.toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.header.lake_name").value("Speed River"))
                .andExpect(jsonPath("$.data.first_zone").value(16))
                .andExpect(jsonPath("$.data.rules[0].reg_level").value(2))
                .andExpect(jsonPath("$.error").doesNotExist());
        verify(queryRepository).regulations(VIEWER_GUID);
    }

    @Test
    void regulationsOfAnUnknownGuidIs404AndOfAMalformedOne400() throws Exception {
        when(queryRepository.regulations(anyString())).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/regulations/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));

        mockMvc.perform(get("/api/v1/river/regulations/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).regulations("not-a-guid");
    }

    // ---- recent catches (1.53.0) ----

    @Test
    void catchesPassTheSignedInUserRoleAndLimit() throws Exception {
        when(queryRepository.catches("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", "11111111-2222-3333-4444-555555555555", false, 5))
                .thenReturn(objectMapper.readTree("{\"guid\":\"0C4A6E4C-849C-20C3-9E4F-5E1CBD3A1A11\",\"lakeName\":\"Guelph Lake\","
                        + "\"catches\":[{\"catchLogId\":\"C1\",\"species\":\"Carp, Common\",\"catchDate\":\"2026-08-22\","
                        + "\"weight\":2.05,\"weightUnit\":\"kg\",\"angler\":\"Antuan\",\"private\":false,\"mine\":false}]}"));

        mockMvc.perform(get("/api/v1/river/catches/0C4A6E4C849C20C39E4F5E1CBD3A1A11?limit=5")
                        .header(Caller.USER_HEADER, "11111111-2222-3333-4444-555555555555")
                        .header(ViewerRole.HEADER, "user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.catches[0].angler").value("Antuan"))
                .andExpect(jsonPath("$.data.limit").value(5))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void catchesLimitDefaultsTo20AndIsCappedAt50AndAnAdminIsPassed() throws Exception {
        when(queryRepository.catches(anyString(), any(), anyBoolean(), anyInt()))
                .thenReturn(objectMapper.readTree("{\"guid\":\"x\",\"catches\":[]}"));
        String user = "11111111-2222-3333-4444-555555555555";

        mockMvc.perform(get("/api/v1/river/catches/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11").header(Caller.USER_HEADER, user))
                .andExpect(status().isOk());
        verify(queryRepository).catches("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", user, false, 20);

        mockMvc.perform(get("/api/v1/river/catches/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11?limit=999")
                        .header(Caller.USER_HEADER, user).header(ViewerRole.HEADER, "admin"))
                .andExpect(status().isOk());
        verify(queryRepository).catches("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", user, true, 50);

        mockMvc.perform(get("/api/v1/river/catches/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11?limit=abc").header(Caller.USER_HEADER, user))
                .andExpect(status().isOk());
        verify(queryRepository, times(2)).catches("0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11", user, false, 20);
    }

    @Test
    void catchesWithoutASignedInUserAre401AndNeverQuery() throws Exception {
        mockMvc.perform(get("/api/v1/river/catches/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("sign_in_required"));
        mockMvc.perform(get("/api/v1/river/catches/0c4a6e4c-849c-20c3-9e4f-5e1cbd3a1a11").header(Caller.USER_HEADER, "not-a-guid"))
                .andExpect(status().isUnauthorized());
        verify(queryRepository, never()).catches(anyString(), any(), anyBoolean(), anyInt());
    }

    @Test
    void catchesOfAnUnknownGuidAre404AndOfAMalformedOne400() throws Exception {
        when(queryRepository.catches(anyString(), any(), anyBoolean(), anyInt())).thenReturn(null);
        String user = "11111111-2222-3333-4444-555555555555";
        mockMvc.perform(get("/api/v1/river/catches/00000000-0000-0000-0000-000000000000").header(Caller.USER_HEADER, user))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));

        mockMvc.perform(get("/api/v1/river/catches/not-a-guid").header(Caller.USER_HEADER, user))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).catches(eq("not-a-guid"), any(), anyBoolean(), anyInt());
    }

    // ---- weather (1.35.0) ----

    @Test
    void weatherNormalizesTheGuidAndReturnsTheStations() throws Exception {
        when(queryRepository.weather("0c44dfc7-849c-20c3-9db6-f2c06fc97a1f"))
                .thenReturn(objectMapper.readTree("{\"guid\":\"0C44DFC7-849C-20C3-9DB6-F2C06FC97A1F\","
                        + "\"lakeName\":\"Laurel Creek\",\"stations\":[{\"sid\":263862,\"mli\":\"02GA024\","
                        + "\"science\":null,\"weather\":null}]}"));

        mockMvc.perform(get("/api/v1/river/weather/0C44DFC7849C20C39DB6F2C06FC97A1F"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stations[0].sid").value(263862))
                .andExpect(jsonPath("$.data.stations[0].mli").value("02GA024"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void weatherOfAnUnknownGuidIs404() throws Exception {
        when(queryRepository.weather("00000000-0000-0000-0000-000000000000")).thenReturn(null);

        mockMvc.perform(get("/api/v1/river/weather/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void weatherOfAMalformedGuidIs400AndNeverQueries() throws Exception {
        mockMvc.perform(get("/api/v1/river/weather/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(queryRepository, never()).weather(anyString());
    }

    // ---- PATCH source (merge patch) ----

    @Test
    void patchSourceReturnsTheResultNestedInTheEnvelope() throws Exception {
        String body = "{\"lat\":52.1,\"lon\":-95.4}";
        when(linkCommandRepository.patchSource("0c5343a8-849c-20c3-f4d1-0003eb237498", body))
                .thenReturn(objectMapper.readTree(
                        "{\"lakeId\":\"0C5343A8-…\",\"updated\":[{\"field\":\"lat\"},{\"field\":\"lon\"}],\"ignored\":[],\"protectedFields\":[]}"));

        mockMvc.perform(patch("/api/v1/river/source/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated[0].field").value("lat"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void patchSourceProtectsIdentityFields() throws Exception {
        String body = "{\"lakeName\":\"Hijacked\",\"pointId\":\"00000000-0000-0000-0000-000000000000\"}";
        when(linkCommandRepository.patchSource("0c5343a8-849c-20c3-f4d1-0003eb237498", body))
                .thenReturn(objectMapper.readTree(
                        "{\"lakeId\":\"0C5343A8-…\",\"updated\":[],\"ignored\":[],"
                                + "\"protectedFields\":[{\"field\":\"lakeName\"},{\"field\":\"pointId\"}]}"));

        mockMvc.perform(patch("/api/v1/river/source/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated").isEmpty())
                .andExpect(jsonPath("$.data.protectedFields[0].field").value("lakeName"))
                .andExpect(jsonPath("$.data.protectedFields[1].field").value("pointId"));
    }

    @Test
    void patchSourceUnknownLakeGuidReturns404() throws Exception {
        when(linkCommandRepository.patchSource(eq("00000000-0000-0000-0000-000000000000"), anyString()))
                .thenReturn(null);

        mockMvc.perform(patch("/api/v1/river/source/00000000-0000-0000-0000-000000000000")
                        .contentType("application/json").content("{\"lat\":1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void patchSourceEmptyObjectReturns400WithoutCallingTheRepository() throws Exception {
        mockMvc.perform(patch("/api/v1/river/source/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(linkCommandRepository, never()).patchSource(anyString(), anyString());
    }

    @Test
    void patchSourceMissingBodyReturns400() throws Exception {
        mockMvc.perform(patch("/api/v1/river/source/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    // ---- PATCH mouth (merge patch) ----

    @Test
    void patchMouthReturnsTheResultNestedInTheEnvelope() throws Exception {
        String body = "{\"lat\":51.9,\"lon\":-94.8}";
        when(linkCommandRepository.patchMouth("0c5343a8-849c-20c3-f4d1-0003eb237498", body))
                .thenReturn(objectMapper.readTree(
                        "{\"lakeId\":\"0C5343A8-…\",\"updated\":[{\"field\":\"lat\"},{\"field\":\"lon\"}],\"ignored\":[],\"protectedFields\":[]}"));

        mockMvc.perform(patch("/api/v1/river/mouth/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated[0].field").value("lat"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void patchMouthUnknownLakeGuidReturns404() throws Exception {
        when(linkCommandRepository.patchMouth(eq("00000000-0000-0000-0000-000000000000"), anyString()))
                .thenReturn(null);

        mockMvc.perform(patch("/api/v1/river/mouth/00000000-0000-0000-0000-000000000000")
                        .contentType("application/json").content("{\"lat\":1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void patchMouthEmptyObjectReturns400WithoutCallingTheRepository() throws Exception {
        mockMvc.perform(patch("/api/v1/river/mouth/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));

        verify(linkCommandRepository, never()).patchMouth(anyString(), anyString());
    }

    @Test
    void patchMouthArrayBodyReturns400() throws Exception {
        mockMvc.perform(patch("/api/v1/river/mouth/0c5343a8-849c-20c3-f4d1-0003eb237498")
                        .contentType("application/json").content("[{\"lat\":1}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    // ---- PATCH source/mouth point (relink, 1.25.0) ----

    private static final String LAKE = "0c5343a8-849c-20c3-f4d1-0003eb237498";
    private static final String POINT = "0b7f3c1e-5d55-e811-80f0-00155d007b12";

    @Test
    void assignSourceNormalizesBothGuidsAndReturnsTheResult() throws Exception {
        when(linkCommandRepository.assignPoint(LAKE, 16, POINT)).thenReturn(objectMapper.readTree(
                "{\"lakeId\":\"" + LAKE + "\",\"side\":16,\"pointId\":\"" + POINT + "\",\"pointName\":\"Bear Lake\","
                        + "\"previousPointId\":\"" + LAKE + "\",\"previousPointName\":\"Bear Creek\",\"changed\":true,\"error\":null}"));

        mockMvc.perform(patch("/api/v1/river/source/" + LAKE.toUpperCase().replace("-", "") + "/point")
                        .contentType("application/json").content("{\"pointId\":\"" + POINT.replace("-", "") + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pointName").value("Bear Lake"))
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void assignMouthUsesSide32() throws Exception {
        when(linkCommandRepository.assignPoint(LAKE, 32, POINT)).thenReturn(objectMapper.readTree(
                "{\"lakeId\":\"" + LAKE + "\",\"side\":32,\"pointId\":\"" + POINT + "\",\"changed\":false,\"error\":null}"));

        mockMvc.perform(patch("/api/v1/river/mouth/" + LAKE + "/point")
                        .contentType("application/json").content("{\"pointId\":\"" + POINT + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.side").value(32))
                .andExpect(jsonPath("$.data.changed").value(false));
    }

    @Test
    void assignPointUnknownLakeReturns404() throws Exception {
        when(linkCommandRepository.assignPoint(LAKE, 16, POINT)).thenReturn(null);

        mockMvc.perform(patch("/api/v1/river/source/" + LAKE + "/point")
                        .contentType("application/json").content("{\"pointId\":\"" + POINT + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void assignPointUnknownPointReturns400() throws Exception {
        when(linkCommandRepository.assignPoint(LAKE, 32, POINT)).thenReturn(objectMapper.readTree(
                "{\"lakeId\":\"" + LAKE + "\",\"side\":32,\"changed\":false,\"error\":\"pointNotFound\"}"));

        mockMvc.perform(patch("/api/v1/river/mouth/" + LAKE + "/point")
                        .contentType("application/json").content("{\"pointId\":\"" + POINT + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"))
                .andExpect(jsonPath("$.error.message", containsString("is not a water body")));
    }

    @Test
    void assignPointBadBodiesReturn400WithoutCallingTheRepository() throws Exception {
        for (String body : new String[] {"{}", "{\"pointId\":null}", "{\"pointId\":42}", "{\"pointId\":\"nope\"}",
                "{\"pointId\":\"" + LAKE + "\"}", "[\"" + POINT + "\"]"}) {
            mockMvc.perform(patch("/api/v1/river/source/" + LAKE + "/point")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("invalid_document"));
        }
        mockMvc.perform(patch("/api/v1/river/source/not-a-guid/point")
                        .contentType("application/json").content("{\"pointId\":\"" + POINT + "\"}"))
                .andExpect(status().isBadRequest());

        verify(linkCommandRepository, never()).assignPoint(anyString(), anyInt(), anyString());
    }

    @Test
    void searchByNameWrapsTheItemsWithTheEchoedQuery() throws Exception {
        when(queryRepository.search(byKey("Humber", null, null, null, null, 50))).thenReturn(page(1, 50, 0,
                "[{\"lakeId\":\"abc\",\"lakeName\":\"Humber River\",\"CGNDB\":\"FEFUL\",\"mli\":[\"02HC024\"]}]"));

        mockMvc.perform(get("/api/v1/river/search").param("name", "  Humber "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].lakeName").value("Humber River"))
                .andExpect(jsonPath("$.data.items[0].mli[0]").value("02HC024"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.limit").value(50))
                .andExpect(jsonPath("$.data.offset").value(0))
                .andExpect(jsonPath("$.data.query.name").value("Humber"))
                .andExpect(jsonPath("$.data.query.sort").value("name"))
                .andExpect(jsonPath("$.data.query.guid").doesNotExist());
    }

    @Test
    void searchNormalizesGuidCgndbAndAcceptsUpperCaseParamNames() throws Exception {
        when(queryRepository.search(any())).thenReturn(page(0, 200, 0, "[]"));

        mockMvc.perform(get("/api/v1/river/search")
                        .param("guid", "{0C5210DB849C20C357F421FF96A2047B}")
                        .param("CGNDB", "feful").param("MLI", "02HC024").param("limit", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.limit").value(200));
        verify(queryRepository).search(byKey(null, "0c5210db-849c-20c3-57f4-21ff96a2047b", "FEFUL", null, "02HC024", 200));
    }

    @Test
    void searchByStateIdPassesItThroughAndEchoesIt() throws Exception {
        when(queryRepository.search(byKey(null, null, null, "39325", null, 50))).thenReturn(page(1, 50, 0,
                "[{\"lakeId\":\"abc\",\"lakeName\":\"Fraser River\",\"stateId\":\"39325\"}]"));

        mockMvc.perform(get("/api/v1/river/search").param("stateid", " 39325 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].stateId").value("39325"))
                .andExpect(jsonPath("$.data.query.stateId").value("39325"))
                .andExpect(jsonPath("$.data.query.cgndb").doesNotExist());
    }

    @Test
    void searchByAGnisIdAsCgndbPassesItThrough() throws Exception {
        // a US water body's national id (GNIS feature id, 6-7 digits) lives in CGNDB, which is varchar(10)
        when(queryRepository.search(byKey(null, null, "2081287", null, null, 50))).thenReturn(page(1, 50, 0,
                "[{\"lakeId\":\"abc\",\"lakeName\":\"Moosehead Lake\",\"CGNDB\":\"2081287\"}]"));

        mockMvc.perform(get("/api/v1/river/search").param("cgndb", " 2081287 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].CGNDB").value("2081287"))
                .andExpect(jsonPath("$.data.query.cgndb").value("2081287"));
    }

    @Test
    void searchRejectsMalformedStateId() throws Exception {
        mockMvc.perform(get("/api/v1/river/search").param("stateId", "39 325"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("stateId")));
        mockMvc.perform(get("/api/v1/river/search").param("stateId", "1".repeat(33)))
                .andExpect(status().isBadRequest());
        verify(queryRepository, never()).search(any());
    }

    @Test
    void searchWithNoCriteriaIs400() throws Exception {
        mockMvc.perform(get("/api/v1/river/search").param("name", " ").param("limit", "5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).search(any());
    }

    @Test
    void searchRejectsMalformedCriteria() throws Exception {
        mockMvc.perform(get("/api/v1/river/search").param("guid", "932853209432094"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("cgndb", "12345678901"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("cgndb", "FEF-UL"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("name", "a"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("mli", "x".repeat(65)))
                .andExpect(status().isBadRequest());
        verify(queryRepository, never()).search(any());
    }

    @Test
    void searchRanksByRegionTypeAndSortWithTheTotalOfEveryMatch() throws Exception {
        RiverSearchCriteria longestInMaine = new RiverSearchCriteria(null, null, null, null, null,
                "US", "ME", 2, "length_desc", 10, 5);
        when(queryRepository.search(longestInMaine)).thenReturn(page(288, 5, 10,
                "[{\"lakeId\":\"abc\",\"lakeName\":\"Kennebec River\",\"length\":270,\"lengthM\":268114}]"));

        mockMvc.perform(get("/api/v1/river/search").param("country", "us").param("STATE", " me ")
                        .param("locType", "2").param("sort", "Length_Desc").param("offset", "10").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(288))
                .andExpect(jsonPath("$.data.offset").value(10))
                .andExpect(jsonPath("$.data.limit").value(5))
                .andExpect(jsonPath("$.data.items[0].length").value(270))
                .andExpect(jsonPath("$.data.query.country").value("US"))
                .andExpect(jsonPath("$.data.query.state").value("ME"))
                .andExpect(jsonPath("$.data.query.locType").value(2))
                .andExpect(jsonPath("$.data.query.sort").value("length_desc"));
        verify(queryRepository).search(longestInMaine);
    }

    @Test
    void searchTreatsAGarbageOrNegativeOffsetAsZeroAndCapsADeepOne() throws Exception {
        when(queryRepository.search(any())).thenReturn(page(0, 50, 0, "[]"));

        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("offset", "-4"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("offset", "x"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("offset", "999999999"))
                .andExpect(status().isOk());
        verify(queryRepository, times(2)).search(new RiverSearchCriteria(null, null, null, null, null,
                null, "ME", null, "name", 0, 50));
        verify(queryRepository).search(new RiverSearchCriteria(null, null, null, null, null,
                null, "ME", null, "name", RiverController.SEARCH_MAX_OFFSET, 50));
    }

    @Test
    void searchByTypeOrSortAloneIs400() throws Exception {
        mockMvc.perform(get("/api/v1/river/search").param("locType", "2").param("sort", "length_desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("country, state")));
        verify(queryRepository, never()).search(any());
    }

    @Test
    void searchRejectsABadSortCountryStateOrType() throws Exception {
        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("sort", "longest"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("length_desc")));
        mockMvc.perform(get("/api/v1/river/search").param("state", "Maine"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("country", "USA"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("locType", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("locType", "16384"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/search").param("state", "ME").param("locType", "river"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message", containsString("locType")));
        verify(queryRepository, never()).search(any());
    }

    /** A name/key search as the controller builds it: no region, any type, name order, first page. */
    private static RiverSearchCriteria byKey(String name, String guid, String cgndb, String stateId, String mli,
                                             int limit) {
        return new RiverSearchCriteria(name, guid, cgndb, stateId, mli, null, null, null, "name", 0, limit);
    }

    /** What dbo.fn_river_search_json returns: {total, limit, offset, items}. */
    private com.fasterxml.jackson.databind.JsonNode page(int total, int limit, int offset, String items)
            throws Exception {
        return objectMapper.readTree("{\"total\":" + total + ",\"limit\":" + limit + ",\"offset\":" + offset
                + ",\"items\":" + items + "}");
    }

    // ---- PATCH zone (1.50.0) ----

    private static final String ZONE_GUID = "0c5343a8-849c-20c3-f4d1-0003eb237498";

    private void stubLinks(String sourceZone, String mouthZone) throws Exception {
        when(queryRepository.source(ZONE_GUID)).thenReturn(objectMapper.readTree(
                "{\"guid\":\"" + ZONE_GUID + "\",\"lakeName\":\"Moose River\",\"sources\":[{\"pointId\":\"" + ZONE_GUID
                        + "\",\"pointName\":\"Moose River\",\"state\":\"ON\",\"zone\":" + sourceZone + "}]}"));
        when(queryRepository.mouth(ZONE_GUID)).thenReturn(objectMapper.readTree(
                "{\"guid\":\"" + ZONE_GUID + "\",\"lakeName\":\"Moose River\",\"mouths\":[{\"pointId\":\"" + ZONE_GUID
                        + "\",\"pointName\":\"Moose River\",\"state\":\"ON\",\"zone\":" + mouthZone + "}]}"));
        JsonNode ok = objectMapper.readTree("{\"updated\":[{\"field\":\"zone\"}],\"ignored\":[],\"protectedFields\":[]}");
        when(linkCommandRepository.patchSource(eq(ZONE_GUID), anyString())).thenReturn(ok);
        when(linkCommandRepository.patchMouth(eq(ZONE_GUID), anyString())).thenReturn(ok);
    }

    @Test
    void assignZoneWritesBothEndsByDefault() throws Exception {
        stubLinks("null", "3");

        mockMvc.perform(patch("/api/v1/river/zone/0C5343A8849C20C3F4D10003EB237498").header(ViewerRole.HEADER, "admin")
                        .contentType("application/json").content("{\"zone\":7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.guid").value(ZONE_GUID))
                .andExpect(jsonPath("$.data.zone").value(7))
                .andExpect(jsonPath("$.data.ends[0].end").value("source"))
                .andExpect(jsonPath("$.data.ends[0].previousZone").isEmpty())
                .andExpect(jsonPath("$.data.ends[1].end").value("mouth"))
                .andExpect(jsonPath("$.data.ends[1].previousZone").value(3))
                .andExpect(jsonPath("$.data.ends[1].state").value("ON"));
        verify(linkCommandRepository).patchSource(ZONE_GUID, "{\"zone\":7}");
        verify(linkCommandRepository).patchMouth(ZONE_GUID, "{\"zone\":7}");
    }

    @Test
    void assignZoneOneEndAndClear() throws Exception {
        stubLinks("5", "5");

        mockMvc.perform(patch("/api/v1/river/zone/" + ZONE_GUID).header(ViewerRole.HEADER, "admin")
                        .contentType("application/json").content("{\"zone\":null,\"end\":\"Mouth\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ends.length()").value(1))
                .andExpect(jsonPath("$.data.ends[0].end").value("mouth"));
        verify(linkCommandRepository).patchMouth(ZONE_GUID, "{\"zone\":null}");
        verify(linkCommandRepository, never()).patchSource(anyString(), anyString());
    }

    @Test
    void assignZoneNeedsAdmin() throws Exception {
        mockMvc.perform(patch("/api/v1/river/zone/" + ZONE_GUID).header(ViewerRole.HEADER, "user")
                        .contentType("application/json").content("{\"zone\":7}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/river/zone/" + ZONE_GUID)
                        .contentType("application/json").content("{\"zone\":7}"))
                .andExpect(status().isForbidden());
        verify(linkCommandRepository, never()).patchSource(anyString(), anyString());
    }

    @Test
    void assignZoneRejectsBadArguments() throws Exception {
        for (String body : new String[] {"{\"zone\":0}", "{\"zone\":10000}", "{\"zone\":2.5}", "{\"zone\":\"7\"}",
                "{\"end\":\"source\"}", "{\"zone\":7,\"end\":\"middle\"}", "{\"zone\":7,\"state\":\"ON\"}"}) {
            mockMvc.perform(patch("/api/v1/river/zone/" + ZONE_GUID).header(ViewerRole.HEADER, "admin")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(patch("/api/v1/river/zone/not-a-guid").header(ViewerRole.HEADER, "admin")
                        .contentType("application/json").content("{\"zone\":7}"))
                .andExpect(status().isBadRequest());
        verify(linkCommandRepository, never()).patchSource(anyString(), anyString());
        verify(linkCommandRepository, never()).patchMouth(anyString(), anyString());
    }

    @Test
    void assignZoneUnknownWaterBodyReturns404() throws Exception {
        when(queryRepository.source(ZONE_GUID)).thenReturn(null);
        mockMvc.perform(patch("/api/v1/river/zone/" + ZONE_GUID).header(ViewerRole.HEADER, "admin")
                        .contentType("application/json").content("{\"zone\":7}"))
                .andExpect(status().isNotFound());
    }
}
