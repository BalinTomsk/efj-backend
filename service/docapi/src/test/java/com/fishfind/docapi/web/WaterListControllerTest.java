package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.WaterListQueryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(WaterListController.class)
class WaterListControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private WaterListQueryRepository repository;

    @Test
    void pageNormalizesItsArgumentsAndReturnsTheDocument() throws Exception {
        when(repository.page("CA", "ON", 2, "A", 1))
                .thenReturn(objectMapper.readTree("{\"items\":[{\"num\":26,\"lake_name\":\"Ash River\"}]}"));

        mockMvc.perform(get("/api/v1/river/list").param("country", "ca").param("state", " on ")
                        .param("locType", "2").param("letter", "All").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].lake_name").value("Ash River"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void pageDefaultsAreCaOnTypeOneDigitsOnlyFirstPage() throws Exception {
        when(repository.page("CA", "ON", 1, "", 0)).thenReturn(objectMapper.readTree("{\"items\":[]}"));

        mockMvc.perform(get("/api/v1/river/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void badPageArgumentsAreA400WithoutTouchingTheDatabase() throws Exception {
        String[][] bad = {{"country", "C"}, {"state", "O1"}, {"locType", "0"}, {"locType", "x"}, {"letter", "!"},
                {"page", "-1"}, {"page", "1001"}};
        for (String[] b : bad) {
            mockMvc.perform(get("/api/v1/river/list").param(b[0], b[1])).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void lettersAreReturnedForTheNormalizedArguments() throws Exception {
        when(repository.letters("US", "NY", 4)).thenReturn(objectMapper.readTree("{\"letters\":[\"B\",\"K\"]}"));

        mockMvc.perform(get("/api/v1/river/list/letters").param("country", "us").param("state", "ny").param("locType", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.letters[1]").value("K"));
    }

    @Test
    void searchTrimsTheTermAndRefusesBlankOrLongOnes() throws Exception {
        when(repository.search("Tim Lake")).thenReturn(objectMapper.readTree("{\"items\":[{\"num\":1}]}"));

        mockMvc.perform(get("/api/v1/river/list/search").param("q", "  Tim Lake "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].num").value(1));
        mockMvc.perform(get("/api/v1/river/list/search").param("q", " ")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/list/search").param("q", "x".repeat(129))).andExpect(status().isBadRequest());
        verify(repository, never()).search(" ");
    }

    @Test
    void nearRoundsThePointAndDefaultsTheRadius() throws Exception {
        when(repository.near(52.64516, -90.36654, 20.0)).thenReturn(objectMapper.readTree("{\"items\":[]}"));

        mockMvc.perform(get("/api/v1/river/list/near").param("lat", "52.6451606750488").param("lon", "-90.3665390014648"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void badNearArgumentsAreA400WithoutTouchingTheDatabase() throws Exception {
        mockMvc.perform(get("/api/v1/river/list/near").param("lon", "1")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/list/near").param("lat", "91").param("lon", "1")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/list/near").param("lat", "1").param("lon", "1").param("radius", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/list/near").param("lat", "1").param("lon", "1").param("radius", "501"))
                .andExpect(status().isBadRequest());
        verify(repository, never()).near(anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    void latestIsTheLowerCaseLakeIdOrNull() throws Exception {
        when(repository.lastEdited()).thenReturn(objectMapper.readTree("{\"lake_id\":\"0C5210DB-849C-20C3-57F4-21FF96A2047B\"}"));
        mockMvc.perform(get("/api/v1/river/list/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakeId").value("0c5210db-849c-20c3-57f4-21ff96a2047b"));

        when(repository.lastEdited()).thenReturn(null);
        mockMvc.perform(get("/api/v1/river/list/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakeId").doesNotExist());
    }

    @Test
    void browseNormalizesItsArgumentsAndPassesTheFilters() throws Exception {
        when(repository.browse("CA", "ON", 2, "A", false, true, 1200))
                .thenReturn(objectMapper.readTree("{\"items\":[{\"num\":1,\"lake_name\":\"Ash River\",\"itg\":30001}]}"));

        mockMvc.perform(get("/api/v1/river/list/browse").param("country", "ca").param("state", "on")
                        .param("locType", "2").param("letter", "a").param("monitor", "0").param("fish", "1")
                        .param("page", "1200"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].itg").value(30001));
    }

    @Test
    void browseDefaultsAreNoFiltersFirstPage() throws Exception {
        when(repository.browse("CA", "ON", 1, "$", false, false, 0)).thenReturn(objectMapper.readTree("{\"items\":[]}"));

        mockMvc.perform(get("/api/v1/river/list/browse").param("letter", "$"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void badBrowseArgumentsAreA400WithoutTouchingTheDatabase() throws Exception {
        String[][] bad = {{"country", "CAN"}, {"monitor", "2"}, {"fish", "yes"}, {"page", "-1"}, {"page", "100001"},
                {"letter", "%"}};
        for (String[] b : bad) {
            mockMvc.perform(get("/api/v1/river/list/browse").param(b[0], b[1])).andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/river/list/browse/letters").param("fish", "-1")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/river/list/states").param("country", "1")).andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    @Test
    void browseLettersAndStatesAreReturned() throws Exception {
        when(repository.browseLetters("US", "NY", 2, true, false))
                .thenReturn(objectMapper.readTree("{\"letters\":[\"B\",\"K\"]}"));
        when(repository.states("US")).thenReturn(objectMapper.readTree("{\"states\":[\"AK\",\"NY\"]}"));

        mockMvc.perform(get("/api/v1/river/list/browse/letters").param("country", "US").param("state", "NY")
                        .param("locType", "2").param("monitor", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.letters[1]").value("K"));
        mockMvc.perform(get("/api/v1/river/list/states").param("country", "us"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.states[1]").value("NY"));
    }
}
