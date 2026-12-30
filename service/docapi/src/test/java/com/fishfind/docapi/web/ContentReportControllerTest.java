package com.fishfind.docapi.web;

import com.fishfind.docapi.repo.AccountSafetyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ContentReportController.class)
class ContentReportControllerTest {

    private static final String ME = "0190aaaa-0000-7000-8000-000000000001";
    private static final String ITEM = "01a2574c-95e6-7b51-b2fb-6dda254b9540";
    private static final String PATH = "/api/v1/report";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AccountSafetyRepository repository;

    private ResultActions send(String body) throws Exception {
        return mockMvc.perform(post(PATH).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String body(String kind) {
        return "{\"kind\":\"" + kind + "\",\"id\":\"" + ITEM + "\"}";
    }

    @Test
    void needsTheAccountCproxyNames() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body("comment")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("sign_in_required"));
        verifyNoInteractions(repository);
    }

    @Test
    void kindIdAndReasonAreChecked() throws Exception {
        send(body("photo")).andExpect(status().isBadRequest());
        send("{\"kind\":\"comment\"}").andExpect(status().isBadRequest());
        send("{\"kind\":\"comment\",\"id\":\"nope\"}").andExpect(status().isBadRequest());
        send("{\"kind\":\"comment\",\"id\":\"" + ITEM + "\",\"reason\":7}").andExpect(status().isBadRequest());
        send("{\"kind\":\"comment\",\"id\":\"" + ITEM + "\",\"reason\":\"" + "x".repeat(501) + "\"}")
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    @Test
    void aCommentIsQueuedWithItsTrimmedReason() throws Exception {
        when(repository.report(1, ITEM, ME, "spam", false)).thenReturn(1);
        send("{\"kind\":\"comment\",\"id\":\"" + ITEM.toUpperCase() + "\",\"reason\":\"  spam \"}")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.reported").value(true));
        verify(repository).report(1, ITEM, ME, "spam", false);
    }

    @Test
    void aCatchIsQueuedWithoutAReason() throws Exception {
        when(repository.report(2, ITEM, ME, null, false)).thenReturn(1);
        send(body("catch")).andExpect(status().isOk());
        verify(repository).report(2, ITEM, ME, null, false);
    }

    @Test
    void theAuthorOfAnItemIsReportedByNamingTheItem() throws Exception {
        when(repository.report(2, ITEM, ME, "rude", true)).thenReturn(1);
        send("{\"kind\":\"catch\",\"id\":\"" + ITEM + "\",\"about\":\"author\",\"reason\":\"rude\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reported").value(true));
        verify(repository).report(2, ITEM, ME, "rude", true);
    }

    @Test
    void aboutIsTheItemUnlessItSaysAuthor() throws Exception {
        when(repository.report(1, ITEM, ME, null, false)).thenReturn(1);
        send("{\"kind\":\"comment\",\"id\":\"" + ITEM + "\",\"about\":\"item\"}").andExpect(status().isOk());
        send("{\"kind\":\"comment\",\"id\":\"" + ITEM + "\",\"about\":\"lake\"}").andExpect(status().isBadRequest());
        send("{\"kind\":\"comment\",\"id\":\"" + ITEM + "\",\"about\":null}").andExpect(status().isOk());
        verify(repository, times(2)).report(1, ITEM, ME, null, false);
    }

    @Test
    void theDailyCapIs429() throws Exception {
        when(repository.report(anyInt(), anyString(), anyString(), any(), anyBoolean())).thenReturn(-1);
        send(body("comment")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("too_many_reports"));
    }

    @Test
    void anItemOthersCannotSeeIs404() throws Exception {
        when(repository.report(anyInt(), anyString(), anyString(), any(), anyBoolean())).thenReturn(-3);
        send(body("catch")).andExpect(status().isNotFound());
    }

    @Test
    void ownContentIs409() throws Exception {
        when(repository.report(anyInt(), anyString(), anyString(), any(), anyBoolean())).thenReturn(-4);
        send(body("comment")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("own_content"));
    }
}
