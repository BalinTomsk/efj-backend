package com.fishfind.docapi.web;

import com.fishfind.docapi.repo.PushDeviceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PushDeviceController.class)
@ExtendWith(OutputCaptureExtension.class)
class PushDeviceControllerTest {

    private static final String ME = "0190aaaa-0000-7000-8000-000000000001";
    private static final String SET = "/api/v1/push/device";
    private static final String REMOVE = "/api/v1/push/device/remove";
    /** The shape of an FCM token, made up. */
    private static final String TOKEN = "test_Device-0123456789:" + "APA91b_Test-".repeat(11);

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PushDeviceRepository repository;

    private ResultActions send(String path, String body) throws Exception {
        return mockMvc.perform(post(path).header("X-Fish-User", ME).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String json(String token) {
        return "{\"token\":\"" + token + "\"}";
    }

    @Test
    void needsTheAccountTheProxyNames() throws Exception {
        for (String path : new String[]{SET, REMOVE}) {
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json(TOKEN)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("sign_in_required"));
            mockMvc.perform(post(path).header("X-Fish-User", "not-a-guid").contentType(MediaType.APPLICATION_JSON)
                    .content(json(TOKEN))).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void registersTheTokenForTheCallerAndNoOneElse() throws Exception {
        when(repository.set(ME, TOKEN)).thenReturn(PushDeviceRepository.REGISTERED);
        send(SET, "{\"token\":\"" + TOKEN + "\",\"userId\":\"0190bbbb-0000-7000-8000-000000000002\"}")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.registered").value(true))
                .andExpect(content().string(not(containsString(TOKEN))));
        verify(repository).set(ME, TOKEN);
    }

    @Test
    void removesTheCallersToken() throws Exception {
        send(REMOVE, json(TOKEN)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.registered").value(false));
        verify(repository).remove(ME, TOKEN);
    }

    @Test
    void anEmptyOrBadTokenIsRefusedBeforeTheDatabase() throws Exception {
        String[] bodies = {"", "{}", "[]", "null", "\"" + TOKEN + "\"", "{\"token\":null}", "{\"token\":12345}", json(""),
                json("short"), json(" ".repeat(150)), json(TOKEN + " x"), json(TOKEN + "\\n"), json(TOKEN + "é"),
                json("x".repeat(4097))};
        for (String path : new String[]{SET, REMOVE}) {
            for (String body : bodies) {
                send(path, body).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error.code").value("invalid_document"));
            }
        }
        verifyNoInteractions(repository);
    }

    @Test
    void theLongestTokenPasses() throws Exception {
        String longest = "x".repeat(4096);
        when(repository.set(ME, longest)).thenReturn(PushDeviceRepository.REGISTERED);
        send(SET, json(longest)).andExpect(status().isOk());
    }

    @Test
    void aDeletedAccountIsSignedOut() throws Exception {
        when(repository.set(ME, TOKEN)).thenReturn(PushDeviceRepository.NO_ACCOUNT);
        send(SET, json(TOKEN)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("sign_in_required"));
    }

    @Test
    void theTokenIsInNoLogAndNoErrorAnswer(CapturedOutput output) throws Exception {
        when(repository.set(any(), any())).thenThrow(new RuntimeException("database down"));
        doThrow(new RuntimeException("database down")).when(repository).remove(any(), any());
        String[] broken = {json(TOKEN).replace("}", ""), "{\"token\":" + TOKEN + "}", TOKEN, json(TOKEN + " ")};
        for (String path : new String[]{SET, REMOVE}) {
            send(path, json(TOKEN)).andExpect(status().isInternalServerError())
                    .andExpect(content().string(not(containsString("APA91b"))));
            for (String body : broken) {
                send(path, body).andExpect(status().isBadRequest())
                        .andExpect(content().string(not(containsString("APA91b"))))
                        .andExpect(content().string(not(containsString("test_Device"))));
            }
        }
        assertThat(output.getAll()).contains("database down").doesNotContain("APA91b").doesNotContain("test_Device");
    }
}
