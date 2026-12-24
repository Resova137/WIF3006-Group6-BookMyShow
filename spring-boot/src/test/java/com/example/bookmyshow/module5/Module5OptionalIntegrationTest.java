package com.example.bookmyshow.module5;

import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Optional wiring check (CONTRIBUTING Rule 1): with the Module 5 peer adapter withdrawn, the application still
 * starts, Module 4 degrades gracefully (503 LOYALTY_SERVICE_UNAVAILABLE only when points are requested, and
 * checkout without points still succeeds), and Module 5's own REST API keeps working.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:bmsdb_module5_optional;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "bms.module5.peer-service.enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Module5OptionalIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private ObjectProvider<AuthLoyaltyService> authLoyaltyProvider;

    @Test
    void withoutPeerAdapter_applicationStarts_module4Degrades_andModule5ApiStillWorks() throws Exception {
        assertThat(authLoyaltyProvider.getIfAvailable()).isNull();

        String holdToken = objectMapper.readTree(mockMvc.perform(post("/api/v1/module4/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "userId", 1, "showId", 1, "seatNumbers", List.of("1A")))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("holdToken").asText();

        mockMvc.perform(post("/api/v1/module4/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "holdToken", holdToken, "paymentMethod", "CARD",
                                "paymentDetails", "4242-4242", "pointsToRedeem", 100))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_SERVICE_UNAVAILABLE"));

        mockMvc.perform(post("/api/v1/module4/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "holdToken", holdToken, "paymentMethod", "CARD", "paymentDetails", "4242-4242"))))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/module5/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Still Works", "email", "optional@module5.test", "password", "Customer123"))))
                .andExpect(status().isCreated());
    }
}
