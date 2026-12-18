package com.fishfind.docapi.web;

import com.fishfind.docapi.repo.IpBlockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@link IpBlockController} (1.59.0). */
@WebMvcTest(IpBlockController.class)
class IpBlockControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private IpBlockRepository repository;

    @Test
    void cloudModeIsTheDefaultAndTheAddressIsNormalized() throws Exception {
        when(repository.blocked("203.0.113.7", true)).thenReturn(true);
        mockMvc.perform(get("/api/v1/ip-block").param("ip", " 203.0.113.7 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(true));
    }

    @Test
    void cloudFalseChecksTheBanListOnlyAndIpv6IsAccepted() throws Exception {
        when(repository.blocked("2001:db8::1", false)).thenReturn(false);
        mockMvc.perform(get("/api/v1/ip-block").param("ip", "2001:DB8::1").param("cloud", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(false));
    }

    @Test
    void anEmptyAddressIsNotBlockedAndReadsNothing() throws Exception {
        mockMvc.perform(get("/api/v1/ip-block")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(false));
        verifyNoInteractions(repository);
    }

    @Test
    void badArgumentsAreA400WithoutTouchingTheDatabase() throws Exception {
        String[][] bad = {{"ip", "1.2.3.4'--"}, {"ip", "abc"}, {"ip", "1.2.3.4; drop"}, {"cloud", "maybe"}};
        for (String[] b : bad) {
            var req = get("/api/v1/ip-block").param(b[0], b[1]);
            if (!b[0].equals("ip")) {
                req = req.param("ip", "1.2.3.4");
            }
            mockMvc.perform(req).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
    }
}
