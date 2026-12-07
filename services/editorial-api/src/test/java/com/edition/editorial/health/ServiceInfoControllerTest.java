package com.edition.editorial.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ServiceInfoControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void reportsPublicReaderAndInternalCommandsWithoutClaimingDatabaseReadiness() throws Exception {
        mockMvc.perform(get("/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("alive"))
                .andExpect(jsonPath("$.service").value("edition-editorial-api"))
                .andExpect(jsonPath("$.mode").value("public-reader-and-internal-commands"));
    }

    @Test
    void exposesOnlyNonSensitiveServiceInformation() throws Exception {
        mockMvc.perform(get("/v1/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("edition-editorial-api"))
                .andExpect(jsonPath("$.editorialCommands").value("internal-bff-only"));
    }

    @Test
    void exposesSeparateLivenessAndReadinessProbes() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
