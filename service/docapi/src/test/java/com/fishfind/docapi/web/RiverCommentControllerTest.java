package com.fishfind.docapi.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.RiverCommentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RiverCommentController.class)
class RiverCommentControllerTest {

    private static final String ME = "0190aaaa-0000-7000-8000-000000000001";
    private static final String GUELPH = "0c61747e-849c-20c3-5ba4-2c626455a57a";
    private static final String COMMENT = "01a2574c-95e6-7b51-b2fb-6dda254b9540";
    private static final String BASE = "/api/v1/river/comments/";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private RiverCommentRepository repository;

    private String fixture() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/river-comments-guelph-lake.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void everyRouteNeedsTheAccountCproxyNames() throws Exception {
        mockMvc.perform(get(BASE + GUELPH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("sign_in_required"));
        mockMvc.perform(post(BASE + GUELPH).contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"hi\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(BASE + GUELPH + "/" + COMMENT + "/delete")).andExpect(status().isUnauthorized());
        verifyNoInteractions(repository);
    }

    @Test
    void listAnswersTheRealFunctionOutputUncached() throws Exception {
        when(repository.list(GUELPH, ME, 50)).thenReturn(objectMapper.readTree(fixture()));
        mockMvc.perform(get(BASE + "0C61747E-849C-20C3-5BA4-2C626455A57A").header("X-Fish-User", ME))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.lakeName").value("Guelph Lake"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.comments[1].author").value("lake_tester"))
                .andExpect(jsonPath("$.data.comments[1].mine").value(true));
    }

    @Test
    void listLimitIsCheckedAndAnUnknownWaterBodyIs404() throws Exception {
        mockMvc.perform(get(BASE + GUELPH).param("limit", "0").header("X-Fish-User", ME)).andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + GUELPH).param("limit", "101").header("X-Fish-User", ME)).andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + GUELPH).param("limit", "x").header("X-Fish-User", ME)).andExpect(status().isBadRequest());
        when(repository.list(GUELPH, ME, 10)).thenReturn(null);
        mockMvc.perform(get(BASE + GUELPH).param("limit", "10").header("X-Fish-User", ME))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("not_found"));
    }

    @Test
    void postTrimsTheTextAndAnswersTheNewId() throws Exception {
        when(repository.add(GUELPH, ME, "Ice is off.")).thenReturn(new RiverCommentRepository.Added(1, COMMENT));
        mockMvc.perform(post(BASE + GUELPH).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"  Ice is off.\\n\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commentId").value(COMMENT))
                .andExpect(jsonPath("$.data.guid").value(GUELPH));
    }

    @Test
    void postRefusesBadTextBeforeTheDatabase() throws Exception {
        for (String body : new String[] {"{}", "{\"text\":5}", "{\"text\":\"   \"}", "[]",
                "{\"text\":\"" + "x".repeat(2001) + "\"}"}) {
            mockMvc.perform(post(BASE + GUELPH).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verify(repository, never()).add(anyString(), anyString(), anyString());
    }

    @Test
    void postMapsTheProcedureResults() throws Exception {
        when(repository.add(GUELPH, ME, "a")).thenReturn(new RiverCommentRepository.Added(-1, null));
        mockMvc.perform(post(BASE + GUELPH).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"a\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.error.code").value("too_many_comments"));
        when(repository.add(GUELPH, ME, "b")).thenReturn(new RiverCommentRepository.Added(-3, null));
        mockMvc.perform(post(BASE + GUELPH).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"b\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteIsTheAuthorsOrAnAdmins() throws Exception {
        when(repository.delete(GUELPH, COMMENT, ME, false)).thenReturn(RiverCommentRepository.NOT_YOURS);
        mockMvc.perform(post(BASE + GUELPH + "/" + COMMENT + "/delete").header("X-Fish-User", ME))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("not_your_comment"));

        when(repository.delete(GUELPH, COMMENT, ME, true)).thenReturn(RiverCommentRepository.DELETED);
        mockMvc.perform(post(BASE + GUELPH + "/" + COMMENT.toUpperCase() + "/delete")
                        .header("X-Fish-User", ME).header("X-Fish-Role", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.commentId").value(COMMENT));
    }

    @Test
    void deletingAMissingCommentIs404() throws Exception {
        when(repository.delete(anyString(), anyString(), anyString(), anyBoolean())).thenReturn(RiverCommentRepository.NOT_FOUND);
        mockMvc.perform(post(BASE + GUELPH + "/" + COMMENT + "/delete").header("X-Fish-User", ME))
                .andExpect(status().isNotFound());
        verify(repository, never()).list(anyString(), anyString(), anyInt());
    }
}
