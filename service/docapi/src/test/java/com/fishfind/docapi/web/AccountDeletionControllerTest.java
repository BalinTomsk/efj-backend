package com.fishfind.docapi.web;

import com.fishfind.docapi.repo.AccountSafetyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AccountDeletionController.class)
class AccountDeletionControllerTest {

    private static final String ME = "0190aaaa-0000-7000-8000-000000000001";
    private static final String PATH = "/api/v1/account/deletion";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AccountSafetyRepository repository;

    private ResultActions ask(String body) throws Exception {
        return mockMvc.perform(post(PATH).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void needsTheAccountCproxyNames() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("sign_in_required"));
        verifyNoInteractions(repository);
    }

    @Test
    void nothingHappensWithoutAnExplicitConfirm() throws Exception {
        for (String body : new String[]{"{}", "{\"confirm\":false}", "{\"confirm\":\"true\"}", "[]"}) {
            ask(body).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void queuesTheCallersOwnAccount() throws Exception {
        when(repository.requestDeletion(ME)).thenReturn(1);
        ask("{\"confirm\":true,\"userId\":\"0190bbbb-0000-7000-8000-000000000002\"}")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.requested").value(true))
                .andExpect(jsonPath("$.data.completeWithinDays").value(30));
    }

    @Test
    void anAdministratorAccountIsRefused() throws Exception {
        when(repository.requestDeletion(ME)).thenReturn(-2);
        ask("{\"confirm\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("admin_account"));
    }

    @Test
    void anAccountThatIsNoLongerLiveIsSignedOut() throws Exception {
        when(repository.requestDeletion(ME)).thenReturn(-3);
        ask("{\"confirm\":true}").andExpect(status().isUnauthorized());
    }
}
