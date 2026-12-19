package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.FishQueryRepository;
import com.fishfind.docapi.repo.NewsQueryRepository;
import com.fishfind.docapi.web.NewsController.NewsFishPage;
import com.fishfind.docapi.web.NewsController.NewsRefItem;
import com.fishfind.docapi.service.FishDocumentService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(FishController.class)
class FishControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private FishDocumentService service;

    @MockBean
    private FishQueryRepository queryRepository;

    @MockBean
    private NewsQueryRepository newsRepository;

    // ---- GET /{guid}: the species document (dbo.fn_fish_info_json, 1.28.0) ----

    private static final String WALLEYE = "2CFFB500-3E59-4120-9460-055856E9AC5C";

    @Test
    void getReturnsTheSpeciesDocumentForALowerCasedGuid() throws Exception {
        when(queryRepository.info(WALLEYE.toLowerCase())).thenReturn(objectMapper.readTree(
                "{\"fishId\":\"" + WALLEYE + "\",\"name\":\"Walleye\",\"zoology\":{\"maxLengthCm\":104.00}}"));

        mockMvc.perform(get("/api/v1/fish/" + WALLEYE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Walleye"))
                .andExpect(jsonPath("$.data.zoology.maxLengthCm").value(104.0))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
        verify(service, never()).get(any());
    }

    @Test
    void getUnknownSpeciesReturns404WithErrorEnvelope() throws Exception {
        when(queryRepository.info(any())).thenReturn(null);

        mockMvc.perform(get("/api/v1/fish/" + WALLEYE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void getMalformedIdReturns400AndNeverQueries() throws Exception {
        mockMvc.perform(get("/api/v1/fish/walleye"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).info(any());
        verify(service, never()).get(any());
    }

    // ---- GET /page/{guid}: the app's fish page (1.32.0, envfish-droid P0-09) ----

    private void stubPage() throws Exception {
        String id = WALLEYE.toLowerCase();
        when(queryRepository.info(id)).thenReturn(objectMapper.readTree(
                "{\"fishId\":\"" + WALLEYE + "\",\"name\":\"Walleye\",\"latin\":\"Sander vitreus\"}"));
        when(queryRepository.photos(id)).thenReturn(objectMapper.readTree(
                "[{\"imageId\":7,\"isDefault\":true,\"male\":false,\"juvenile\":false,\"author\":\"A\"}]"));
        when(queryRepository.waterBodies(eq(id), isNull(), isNull(), isNull(), eq(0), anyInt())).thenReturn(
                objectMapper.readTree("{\"total\":1,\"limit\":20,\"items\":[{\"lakeName\":\"Lake Erie\"}]}"));
    }

    @Test
    void pageCombinesSpeciesPhotosWatersAndTheLastFiveNews() throws Exception {
        stubPage();
        String id = WALLEYE.toLowerCase();
        when(newsRepository.fishNews(id, 5)).thenReturn(new NewsFishPage(id, 5,
                List.of(new NewsRefItem("n1", "Big walleye", "src", "2026-11-01", "CA"))));

        mockMvc.perform(get("/api/v1/fish/page/" + WALLEYE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fish.latin").value("Sander vitreus"))
                .andExpect(jsonPath("$.data.photos[0].imageId").value(7))
                .andExpect(jsonPath("$.data.photos[0].url").value("/api/v1/fish/photo/" + id + "/7"))
                .andExpect(jsonPath("$.data.waters.items[0].lakeName").value("Lake Erie"))
                .andExpect(jsonPath("$.data.news.limit").value(5))
                .andExpect(jsonPath("$.data.news.items[0].title").value("Big walleye"));
        verify(queryRepository).waterBodies(id, null, null, null, 0, FishController.PAGE_WATERS_DEFAULT);
    }

    @Test
    void pageClampsWatersAndSurvivesANewsFailure() throws Exception {
        stubPage();
        when(newsRepository.fishNews(anyString(), anyInt())).thenThrow(new RuntimeException("mysql down"));

        mockMvc.perform(get("/api/v1/fish/page/" + WALLEYE + "?waters=999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fish.name").value("Walleye"))
                .andExpect(jsonPath("$.data.news").isEmpty());
        verify(queryRepository).waterBodies(WALLEYE.toLowerCase(), null, null, null, 0, FishController.PAGE_WATERS_MAX);
    }

    @Test
    void pageUnknownSpeciesIs404AndMalformedIs400WithoutSql() throws Exception {
        when(queryRepository.info(any())).thenReturn(null);
        mockMvc.perform(get("/api/v1/fish/page/" + WALLEYE)).andExpect(status().isNotFound());
        verify(queryRepository, never()).photos(any());

        mockMvc.perform(get("/api/v1/fish/page/walleye")).andExpect(status().isBadRequest());
        verify(newsRepository, never()).fishNews(any(), anyInt());
    }

    // ---- GET /photo/{guid}/{imageId}: one photo's bytes (1.32.0) ----

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01, 0x02};

    @Test
    void photoServesSniffedBytesWithCacheHeadersAnd304() throws Exception {
        String id = WALLEYE.toLowerCase();
        when(queryRepository.photo(id, 7)).thenReturn(JPEG);
        String etag = "\"" + id + "-7-5\"";

        mockMvc.perform(get("/api/v1/fish/photo/" + WALLEYE + "/7"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("ETag", etag))
                .andExpect(content().bytes(JPEG));
        mockMvc.perform(get("/api/v1/fish/photo/" + WALLEYE + "/7").header("If-None-Match", etag))
                .andExpect(status().isNotModified());
    }

    @Test
    void photoMissingIs404AndMalformedGuidIs400WithoutSql() throws Exception {
        when(queryRepository.photo(any(), anyInt())).thenReturn(null);
        mockMvc.perform(get("/api/v1/fish/photo/" + WALLEYE + "/8")).andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/fish/photo/walleye/8")).andExpect(status().isBadRequest());
        verify(queryRepository, never()).photo(eq("walleye"), anyInt());
    }

    // ---- GET /list and /list/search: the website's Editor/FishList.aspx grid (1.63.0) ----

    private static final String GRID =
            "{\"items\":[{\"num\":1,\"fish_name\":\"Walleye\",\"fish_latin\":\"Sander vitreus\","
            + "\"fish_id\":\"" + WALLEYE + "\",\"has_image\":true}]}";

    @Test
    void speciesListWithoutTypeAsksForEverySpecies() throws Exception {
        when(queryRepository.speciesList(isNull())).thenReturn(objectMapper.readTree(GRID));

        mockMvc.perform(get("/api/v1/fish/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].num").value(1))
                .andExpect(jsonPath("$.data.items[0].fish_name").value("Walleye"))
                .andExpect(jsonPath("$.data.items[0].has_image").value(true));
        verify(queryRepository).speciesList(null);
    }

    @Test
    void speciesListPassesTheTypeIncludingNegative() throws Exception {
        when(queryRepository.speciesList(any())).thenReturn(objectMapper.readTree("{\"items\":[]}"));

        mockMvc.perform(get("/api/v1/fish/list").param("type", "4")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/fish/list").param("type", "-1")).andExpect(status().isOk());
        verify(queryRepository).speciesList(4);
        verify(queryRepository).speciesList(-1);
    }

    @Test
    void speciesListRejectsANonIntegerTypeWithoutSql() throws Exception {
        mockMvc.perform(get("/api/v1/fish/list").param("type", "1;DROP"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
        verify(queryRepository, never()).speciesList(any());
    }

    @Test
    void speciesListIsNotMistakenForASpeciesGuid() throws Exception {
        when(queryRepository.speciesList(any())).thenReturn(objectMapper.readTree(GRID));

        mockMvc.perform(get("/api/v1/fish/list")).andExpect(status().isOk());
        verify(queryRepository, never()).info(any());
    }

    @Test
    void speciesSearchTrimsAndPassesTheTerm() throws Exception {
        when(queryRepository.speciesSearch("o'pike")).thenReturn(objectMapper.readTree(GRID));

        mockMvc.perform(get("/api/v1/fish/list/search").param("q", "  o'pike "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].fish_id").value(WALLEYE));
        verify(queryRepository).speciesSearch("o'pike");
    }

    @Test
    void speciesSearchAllowsABlankTerm() throws Exception {
        when(queryRepository.speciesSearch("")).thenReturn(objectMapper.readTree(GRID));

        mockMvc.perform(get("/api/v1/fish/list/search")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/fish/list/search").param("q", "   ")).andExpect(status().isOk());
        verify(queryRepository, org.mockito.Mockito.times(2)).speciesSearch("");
    }

    @Test
    void speciesSearchCapsTheTermAt64Characters() throws Exception {
        when(queryRepository.speciesSearch(anyString())).thenReturn(objectMapper.readTree("{\"items\":[]}"));
        String longTerm = "a".repeat(80);

        mockMvc.perform(get("/api/v1/fish/list/search").param("q", longTerm)).andExpect(status().isOk());
        verify(queryRepository).speciesSearch("a".repeat(64));
    }

    // ---- species-catalogue search (delegated to FishQueryRepository) ----

    @Test
    void searchMapsRepositoryResultsIntoTheEnvelope() throws Exception {
        FishController.FishSearchItem item = new FishController.FishSearchItem(
                "f-id", "Bluegill", "Lepomis macrochirus", 0);
        when(queryRepository.search("rosefish"))
                .thenReturn(new FishController.FishSearchPage(List.of(item), 1, "rosefish"));

        mockMvc.perform(get("/api/v1/fish/search").param("q", "rosefish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.query").value("rosefish"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].fishId").value("f-id"))
                .andExpect(jsonPath("$.data.items[0].name").value("Bluegill"))
                .andExpect(jsonPath("$.data.items[0].latin").value("Lepomis macrochirus"))
                .andExpect(jsonPath("$.data.items[0].rank").value(0));
    }

    @Test
    void searchTrimsTheTermBeforeQuerying() throws Exception {
        when(queryRepository.search("pike"))
                .thenReturn(new FishController.FishSearchPage(List.of(), 0, "pike"));

        mockMvc.perform(get("/api/v1/fish/search").param("q", "  pike  "))
                .andExpect(status().isOk());
        // verified via the stub: the controller must have passed the trimmed term
        verify(queryRepository).search("pike");
    }

    @Test
    void searchWithEmptyRepositoryReturnsEmptyPageEchoingTheQuery() throws Exception {
        when(queryRepository.search("nothing"))
                .thenReturn(new FishController.FishSearchPage(List.of(), 0, "nothing"));

        mockMvc.perform(get("/api/v1/fish/search").param("q", "nothing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.query").value("nothing"));
    }

    @Test
    void searchWithBlankTermReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/fish/search").param("q", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void searchWithMissingTermReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/fish/search"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    // ---- code -> latin lookup (?province= & ?codes=) ----
    //
    // These use .param(...) rather than a query string baked into the path: MockMvc does not
    // URL-decode an embedded query string, whereas .param supplies the already-decoded value the
    // servlet container hands the controller. Several values below (braces, quotes, commas) are
    // exactly the characters that would otherwise arrive percent-encoded and never be parsed.

    /** Captures the code list the controller parsed out of the given raw {@code codes} value(s). */
    private List<String> capturedCodes(String... codes) throws Exception {
        ArgumentCaptor<List<String>> captor = captorOfList();
        when(queryRepository.codesToLatin(any(), any(), any())).thenReturn(objectMapper.createArrayNode());

        mockMvc.perform(get("/api/v1/fish").param("province", "AB").param("codes", codes))
                .andExpect(status().isOk());

        verify(queryRepository).codesToLatin(any(), any(), captor.capture());
        return captor.getValue();
    }

    @Test
    void codesLookupReturnsTheArrayNestedInTheEnvelope() throws Exception {
        when(queryRepository.codesToLatin(null, "AB", List.of("BURB", "WALL")))
                .thenReturn(objectMapper.readTree(
                        "[{\"code\":\"BURB\",\"latin\":\"Lota lota\"},"
                        + "{\"code\":\"WALL\",\"latin\":\"Stizostedion vitreum\"}]"));

        mockMvc.perform(get("/api/v1/fish").param("province", "AB").param("codes", "BURB,WALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].code").value("BURB"))
                .andExpect(jsonPath("$.data[0].latin").value("Lota lota"))
                .andExpect(jsonPath("$.data[1].code").value("WALL"))
                .andExpect(jsonPath("$.data[1].latin").value("Stizostedion vitreum"))
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.meta.timestamp").exists());
    }

    /**
     * The literal the endpoint is documented with — braces and quotes around the list. Both are
     * structural and must not survive into the codes themselves.
     */
    @Test
    void codesAcceptTheBraceAndQuoteLiteral() throws Exception {
        assertThat(capturedCodes("{\"BURB\", \"WALL\"}")).containsExactly("BURB", "WALL");
    }

    @Test
    void codesAcceptABracketWrappedListAndSemicolons() throws Exception {
        assertThat(capturedCodes("[BURB;WALL]")).containsExactly("BURB", "WALL");
    }

    /**
     * A repeated parameter is the unambiguous form: each value is one entry verbatim, with no comma
     * splitting. This is what lets an entry that itself contains a comma be passed unquoted.
     */
    @Test
    void repeatedCodesParameterIsNotCommaSplit() throws Exception {
        assertThat(capturedCodes("BURB", "WALL")).containsExactly("BURB", "WALL");
    }

    @Test
    void blankCodeEntriesAreDropped() throws Exception {
        assertThat(capturedCodes("BURB,,  ,WALL")).containsExactly("BURB", "WALL");
    }

    @Test
    void provinceAndCountryArePassedThroughTrimmed() throws Exception {
        when(queryRepository.codesToLatin("US", "AB", List.of("BURB")))
                .thenReturn(objectMapper.createArrayNode());

        mockMvc.perform(get("/api/v1/fish")
                        .param("province", "  AB ").param("country", " US ").param("codes", "BURB"))
                .andExpect(status().isOk());
        verify(queryRepository).codesToLatin("US", "AB", List.of("BURB"));
    }

    /** No codes at all means "publish the whole province" — the repository is called with a null list. */
    @Test
    void provinceWithoutCodesRequestsTheWholeProvince() throws Exception {
        when(queryRepository.codesToLatin(null, "AB", null)).thenReturn(objectMapper.createArrayNode());

        mockMvc.perform(get("/api/v1/fish").param("province", "AB"))
                .andExpect(status().isOk());
        verify(queryRepository).codesToLatin(null, "AB", null);
    }

    /**
     * A regional code has no meaning without its jurisdiction — dbo.fish_code is keyed on
     * country+state+code, and the same code names different species in different provinces. So this is
     * a 400 rather than a guess or an empty result.
     */
    @Test
    void codesWithoutProvinceReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/fish").param("codes", "BURB"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void noLookupParameterAtAllReturns400() throws Exception {
        mockMvc.perform(get("/api/v1/fish"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @Test
    void codeBatchOverTheLimitReturns400() throws Exception {
        String tooMany = String.join(",", Collections.nCopies(FishController.MAX_BATCH + 1, "BURB"));

        mockMvc.perform(get("/api/v1/fish").param("province", "AB").param("codes", tooMany))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    // ---- name -> latin lookup (?fishes=) ----

    @Test
    void fishesLookupEchoesTheQueryAndReturnsLatinNames() throws Exception {
        when(queryRepository.namesToLatin(List.of("Walley", "Burbot")))
                .thenReturn(objectMapper.readTree(
                        "[{\"query\":\"Walley\",\"name\":\"Walleye\",\"latin\":\"Stizostedion vitreum\"},"
                        + "{\"query\":\"Burbot\",\"name\":\"Burbot\",\"latin\":\"Lota lota\"}]"));

        mockMvc.perform(get("/api/v1/fish").param("fishes", "{\"Walley\", \"Burbot\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].query").value("Walley"))
                .andExpect(jsonPath("$.data[0].name").value("Walleye"))
                .andExpect(jsonPath("$.data[0].latin").value("Stizostedion vitreum"))
                .andExpect(jsonPath("$.data[1].query").value("Burbot"));
    }

    /**
     * 762 of the 1041 species names contain a comma, so a quoted entry must survive the split intact —
     * otherwise most of the catalogue is unreachable by name.
     */
    @Test
    void aQuotedNameKeepsItsComma() throws Exception {
        ArgumentCaptor<List<String>> captor = captorOfList();
        when(queryRepository.namesToLatin(any())).thenReturn(objectMapper.createArrayNode());

        mockMvc.perform(get("/api/v1/fish").param("fishes", "\"Bass, Guadalupe\",Burbot"))
                .andExpect(status().isOk());

        verify(queryRepository).namesToLatin(captor.capture());
        assertThat(captor.getValue()).containsExactly("Bass, Guadalupe", "Burbot");
    }

    /** A repeated parameter passes each name verbatim, commas and all, with no quoting needed. */
    @Test
    void repeatedFishesParameterKeepsCommasInNames() throws Exception {
        ArgumentCaptor<List<String>> captor = captorOfList();
        when(queryRepository.namesToLatin(any())).thenReturn(objectMapper.createArrayNode());

        mockMvc.perform(get("/api/v1/fish").param("fishes", "Bass, Guadalupe", "Burbot"))
                .andExpect(status().isOk());

        verify(queryRepository).namesToLatin(captor.capture());
        assertThat(captor.getValue()).containsExactly("Bass, Guadalupe", "Burbot");
    }

    /** fishes is its own mode: it wins outright, and province/codes are not consulted. */
    @Test
    void fishesTakesPrecedenceOverTheCodeLookup() throws Exception {
        when(queryRepository.namesToLatin(List.of("Burbot"))).thenReturn(objectMapper.createArrayNode());

        mockMvc.perform(get("/api/v1/fish").param("fishes", "Burbot").param("province", "AB"))
                .andExpect(status().isOk());

        verify(queryRepository).namesToLatin(List.of("Burbot"));
        verify(queryRepository, never()).codesToLatin(any(), any(), any());
    }

    @Test
    void fishBatchOverTheLimitReturns400() throws Exception {
        String tooMany = String.join(",", Collections.nCopies(FishController.MAX_BATCH + 1, "Burbot"));

        mockMvc.perform(get("/api/v1/fish").param("fishes", tooMany))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<String>> captorOfList() {
        return ArgumentCaptor.forClass(List.class);
    }

    @Test
    void watersPassesTheFiltersNormalizedAndEchoesThem() throws Exception {
        String id = "0d012b12-849c-20c3-8532-2f7a21cfcc58";
        when(queryRepository.waterBodies(id, "CA", "ON", 3, 50, FishController.WATERS_MAX))
                .thenReturn(objectMapper.readTree("{\"total\":7,\"limit\":50,\"items\":[]}"));

        mockMvc.perform(get("/api/v1/fish/" + id.toUpperCase() + "/waters").param("country", "ca").param("state", "on")
                        .param("locType", "3").param("minProbability", "50").param("limit", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(7))
                .andExpect(jsonPath("$.data.query.fishId").value(id))
                .andExpect(jsonPath("$.data.query.locType").value(3));
    }

    @Test
    void watersRefusesBadFiltersBeforeAnySql() throws Exception {
        String id = "0d012b12-849c-20c3-8532-2f7a21cfcc58";
        mockMvc.perform(get("/api/v1/fish/not-a-guid/waters")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fish/" + id + "/waters").param("country", "FR")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fish/" + id + "/waters").param("state", "ONT")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fish/" + id + "/waters").param("locType", "0")).andExpect(status().isBadRequest());
        verify(queryRepository, never()).waterBodies(anyString(), any(), any(), any(), anyInt(), anyInt());
    }
    @Test
    void nearRoundsThePointClampsAndCachesPrivately() throws Exception {
        String id = "2cffb500-3e59-4120-9460-055856e9ac5c";
        when(queryRepository.watersNear(id, 43.46, -80.52, FishController.NEAR_RADIUS_MAX, FishController.NEAR_MAX))
                .thenReturn(objectMapper.readTree("{\"total\":1,\"items\":[{\"lakeName\":\"Conestogo River\","
                        + "\"distanceKm\":12.3,\"probability\":100,\"sids\":[263855]}]}"));

        mockMvc.perform(get("/api/v1/fish/" + id.toUpperCase() + "/near").param("lat", "43.4643")
                        .param("lon", "-80.5204").param("radius", "999").param("limit", "999"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=300, private"))
                .andExpect(jsonPath("$.data.items[0].lakeName").value("Conestogo River"))
                .andExpect(jsonPath("$.data.items[0].sids[0]").value(263855));
    }

    @Test
    void nearUsesTheDefaultsForMissingOrGarbageRadiusAndLimit() throws Exception {
        String id = "2cffb500-3e59-4120-9460-055856e9ac5c";
        when(queryRepository.watersNear(anyString(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenReturn(objectMapper.readTree("{\"total\":0,\"items\":[]}"));

        mockMvc.perform(get("/api/v1/fish/" + id + "/near").param("lat", "43.45").param("lon", "-80.49")
                        .param("radius", "x"))
                .andExpect(status().isOk());
        verify(queryRepository).watersNear(id, 43.45, -80.49, FishController.NEAR_RADIUS_DEFAULT,
                FishController.NEAR_DEFAULT);
    }

    @Test
    void nearRefusesABadFishOrPointBeforeAnySql() throws Exception {
        String id = "2cffb500-3e59-4120-9460-055856e9ac5c";
        mockMvc.perform(get("/api/v1/fish/not-a-guid/near").param("lat", "43").param("lon", "-80"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fish/" + id + "/near").param("lon", "-80")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fish/" + id + "/near").param("lat", "91").param("lon", "-80"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/fish/" + id + "/near").param("lat", "43").param("lon", "abc"))
                .andExpect(status().isBadRequest());
        verify(queryRepository, never()).watersNear(anyString(), anyDouble(), anyDouble(), anyInt(), anyInt());
    }
    // ---- GET /viewer/{guid}: Resources/wfFishViewer.aspx (dbo.fn_fish_viewer_json, 1.65.0) ----

    @Test
    void viewerReturnsTheDocumentForTheNormalizedGuidAndIsNotCached() throws Exception {
        when(queryRepository.viewer(anyString())).thenReturn(objectMapper.readTree(
                "{\"general\":{\"fish_name\":\"Walleye\"},\"images\":[{\"fish_image_id\":7}],\"has_document\":true}"));
        mockMvc.perform(get("/api/v1/fish/viewer/" + WALLEYE.replace("-", "").toLowerCase()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.general.fish_name").value("Walleye"))
                .andExpect(jsonPath("$.data.images[0].fish_image_id").value(7))
                .andExpect(jsonPath("$.data.has_document").value(true));
        ArgumentCaptor<String> id = ArgumentCaptor.forClass(String.class);
        verify(queryRepository).viewer(id.capture());
        assertThat(id.getValue()).isEqualToIgnoringCase(WALLEYE);
    }

    @Test
    void viewerOfAnUnknownGuidIs404AndOfAMalformedOne400WithoutSql() throws Exception {
        when(queryRepository.viewer(anyString())).thenReturn(null);
        mockMvc.perform(get("/api/v1/fish/viewer/00000000-0000-0000-0000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("not_found"));

        mockMvc.perform(get("/api/v1/fish/viewer/not-a-guid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_document"));
        verify(queryRepository, never()).viewer(eq("not-a-guid"));
    }
}
