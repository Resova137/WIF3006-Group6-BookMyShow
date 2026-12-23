package com.example.bookmyshow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Module 3 (Lim Qian Hui, 22091617) — End-to-end MockMvc integration tests
 * covering M3.1 to M3.5 against H2 database.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class Module3IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void tcM301_dispatchSimulatedNotification_returnsSandboxSent() throws Exception {
        Map<String, Object> body = Map.of(
                "userId", 1,
                "channel", "EMAIL",
                "eventType", "NOW_SHOWING",
                "message", "Dune is now showing!"
        );

        mockMvc.perform(post("/api/v1/module3/notifications/dispatch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SIMULATED_SENT"))
                .andExpect(jsonPath("$.channel").value("EMAIL"))
                .andExpect(jsonPath("$.eventType").value("NOW_SHOWING"))
                .andExpect(jsonPath("$.message").value(containsString("[SIMULATED / SANDBOX]")));
    }

    @Test
    void tcM302_joinWaitlistAndNotifyRelease_dispatchesSeatReleaseAlert() throws Exception {
        // 1. Join waitlist for show 999
        mockMvc.perform(post("/api/v1/module3/waitlist/join")
                        .param("userId", "2")
                        .param("showId", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.alreadyEnrolled").value(false));

        // 2. Duplicate join should report alreadyEnrolled = true
        mockMvc.perform(post("/api/v1/module3/waitlist/join")
                        .param("userId", "2")
                        .param("showId", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyEnrolled").value(true));

        // 3. Trigger seat release alert
        mockMvc.perform(post("/api/v1/module3/waitlist/notify-release")
                        .param("showId", "999")
                        .param("releasedSeatCount", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].eventType").value("SEAT_RELEASE"))
                .andExpect(jsonPath("$[0].status").value("SIMULATED_SENT"));
    }

    @Test
    void tcM303_getBoxOfficeAnalytics_returnsOkAndMetrics() throws Exception {
        mockMvc.perform(get("/api/v1/module3/analytics/box-office"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.totalOrders").exists())
                .andExpect(jsonPath("$.totalRevenue").exists());
    }

    @Test
    void tcM304_getDemandAndCancellationTrends_returnsOkAndPeakHour() throws Exception {
        mockMvc.perform(get("/api/v1/module3/analytics/trends"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.peakHour").exists())
                .andExpect(jsonPath("$.cancellationRatePercent").exists());
    }

    @Test
    void tcM305_exportBoxOfficeReport_csvAndPdfDownload() throws Exception {
        mockMvc.perform(get("/api/v1/module3/reports/export").param("format", "csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("box-office-report.csv")))
                .andExpect(content().string(containsString("FromDate,ToDate,Status")));

        mockMvc.perform(get("/api/v1/module3/reports/export").param("format", "pdf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("box-office-report.pdf")))
                .andExpect(content().string(startsWith("%PDF-1.4")));
    }
}