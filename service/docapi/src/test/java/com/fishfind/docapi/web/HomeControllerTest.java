package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fishfind.docapi.repo.HomeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@link HomeController} (1.61.0). */
@WebMvcTest(HomeController.class)
class HomeControllerTest {

    private static final String LAKE = "4D00FE4C-BA20-11D8-92E2-080020A0F4C9";
    private static final String FISH_A = "11111111-2222-3333-4444-555555555555";
    private static final String FISH_B = "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HomeRepository repository;

    @Test
    void namesCardsAndTheCatchInTheOrderAskedUnknownsLeftOut() throws Exception {
        ObjectNode fish = JsonNodeFactory.instance.objectNode().put("fish_id", FISH_A).put("fish_name", "Walleye");
        ObjectNode card = JsonNodeFactory.instance.objectNode().put("lake_name", "St. Lawrence River");
        when(repository.lakeName(LAKE)).thenReturn(Optional.of("St. Lawrence River"));
        when(repository.fish(FISH_A)).thenReturn(Optional.of(fish));
        when(repository.fish(FISH_B)).thenReturn(Optional.empty());
        when(repository.latestCatch()).thenReturn(Optional.of(card));

        mockMvc.perform(get("/api/v1/home")
                        .param("lakes", "{" + LAKE.toLowerCase() + "}")
                        .param("fish", FISH_B + ", " + FISH_A.toLowerCase() + "," + FISH_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakes[0].lake_id").value(LAKE))
                .andExpect(jsonPath("$.data.lakes[0].lake_name").value("St. Lawrence River"))
                .andExpect(jsonPath("$.data.fish.length()").value(1))
                .andExpect(jsonPath("$.data.fish[0].fish_name").value("Walleye"))
                .andExpect(jsonPath("$.data.latestCatch.lake_name").value("St. Lawrence River"));
        verify(repository, times(1)).fish(FISH_A);
    }

    @Test
    void noIdsStillAnswersTheCatchAndAMissingCatchIsNull() throws Exception {
        when(repository.latestCatch()).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/v1/home"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lakes.length()").value(0))
                .andExpect(jsonPath("$.data.fish.length()").value(0))
                .andExpect(jsonPath("$.data.latestCatch").isEmpty());
        verify(repository, never()).lakeName(anyString());
        verify(repository, never()).fish(anyString());
    }

    @Test
    void badIdsAreA400WithoutTouchingTheDatabase() throws Exception {
        StringBuilder tooMany = new StringBuilder();
        for (int i = 0; i <= HomeController.MAX_LAKES; i++) {
            tooMany.append(String.format("00000000-0000-0000-0000-%012d,", i));
        }
        String[][] bad = {{"lakes", "abc"}, {"fish", FISH_A + ",1;drop"}, {"lakes", "1-2-3-4-5"},
                {"lakes", tooMany.toString()}};
        for (String[] b : bad) {
            mockMvc.perform(get("/api/v1/home").param(b[0], b[1])).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
    }
}
