package com.example.bookmyshow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import java.io.ByteArrayInputStream;

import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Repository.ShowRepository;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.Map;
import java.util.List;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;
import java.time.LocalDate;
import java.util.HashMap;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.bookmyshow.module3.model.NotificationLog;
import com.example.bookmyshow.module3.model.WaitlistEntry;
import com.example.bookmyshow.module3.repository.NotificationLogRepository;
import com.example.bookmyshow.module3.repository.WaitlistEntryRepository;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.enums.PaymentStatus;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;

import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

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

        @Autowired
        private NotificationLogRepository notificationLogRepository;

        @Autowired
        private WaitlistEntryRepository waitlistEntryRepository;

        @Autowired
        private BookingOrderRepository bookingOrderRepository;

        @Autowired
        private ShowRepository showRepository;

        private BookingOrder createTestBooking(
                        int showId,
                        String movieName,
                        String theaterName,
                        BookingStatus bookingStatus,
                        PaymentStatus paymentStatus,
                        String amount) {

                String uniqueId = UUID.randomUUID().toString();
                BigDecimal price = new BigDecimal(amount);
                LocalDateTime now = LocalDateTime.now();

                return BookingOrder.builder()
                                .bookingReference("M3-" + uniqueId.substring(0, 20))
                                .holdToken(uniqueId)
                                .userId(99001)
                                .showId(showId)
                                .movieName(movieName)
                                .theaterName(theaterName)
                                .showDateTime(now.plusDays(7))
                                .seatNumbers("A1")
                                .seatSubtotal(price)
                                .comboTotal(BigDecimal.ZERO)
                                .foodAttached(false)
                                .discountAmount(BigDecimal.ZERO)
                                .pointsRedeemed(0)
                                .loyaltyDiscountAmount(BigDecimal.ZERO)
                                .totalPaid(price)
                                .paymentMethod(PaymentMethod.CARD)
                                .paymentStatus(paymentStatus)
                                .paymentReference("PAY-" + uniqueId)
                                .qrPayload("M3-TEST-QR-" + uniqueId)
                                .status(bookingStatus)
                                .createdAt(now)
                                .build();
        }

        private Show createSoldOutTestShow() {
                Show show = new Show();
                show.setTime(LocalTime.of(19, 0));
                show.setDate(new Date());

                ShowSeat seat = new ShowSeat();
                seat.setSeatNo("A1");
                seat.setAvailable(false);
                seat.setPrice(100);
                seat.setShow(show);

                show.setShowSeatList(new ArrayList<>(List.of(seat)));

                return showRepository.saveAndFlush(show);
        }

        @Test
        void tcM301_dispatchSimulatedNotification_returnsSandboxSent() throws Exception {
                int testUserId = 91001;

                Map<String, Object> body = Map.of(
                                "userId", testUserId,
                                "channel", "EMAIL",
                                "eventType", "NOW_SHOWING",
                                "message", "Dune is now showing!");

                mockMvc.perform(post("/api/v1/module3/notifications/dispatch")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("SIMULATED_SENT"))
                                .andExpect(jsonPath("$.channel").value("EMAIL"))
                                .andExpect(jsonPath("$.eventType").value("NOW_SHOWING"))
                                .andExpect(jsonPath("$.message")
                                                .value(containsString("[SIMULATED / SANDBOX]")));

                // Verify notification was persisted in the database
                List<NotificationLog> logs = notificationLogRepository.findByUserIdOrderByCreatedAtDesc(testUserId);

                assertThat(logs).hasSize(1);
                assertThat(logs.get(0).getChannel()).isEqualTo("EMAIL");
                assertThat(logs.get(0).getEventType()).isEqualTo("NOW_SHOWING");
                assertThat(logs.get(0).getStatus()).isEqualTo("SIMULATED_SENT");
                assertThat(logs.get(0).getMessage())
                                .contains("[SIMULATED / SANDBOX]")
                                .contains("Dune is now showing!");
                assertThat(logs.get(0).getCreatedAt()).isNotNull();
        }

        @Test
        void tcM302_joinWaitlistAndNotifyRelease_dispatchesSeatReleaseAlert() throws Exception {
                int testUserId = 92002;

                Show testShow = createSoldOutTestShow();
                int testShowId = testShow.getId();

                // 1. Join waitlist
                mockMvc.perform(post("/api/v1/module3/waitlist/join")
                                .param("userId", String.valueOf(testUserId))
                                .param("showId", String.valueOf(testShowId)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("WAITING"))
                                .andExpect(jsonPath("$.alreadyEnrolled").value(false));

                // Verify initial database record
                List<WaitlistEntry> waitingEntries = waitlistEntryRepository.findByShowIdAndStatusOrderByJoinedAtAsc(
                                testShowId, "WAITING");

                assertThat(waitingEntries).hasSize(1);
                assertThat(waitingEntries.get(0).getUserId()).isEqualTo(testUserId);
                assertThat(waitingEntries.get(0).getJoinedAt()).isNotNull();

                // 2. Duplicate join should not create another entry
                mockMvc.perform(post("/api/v1/module3/waitlist/join")
                                .param("userId", String.valueOf(testUserId))
                                .param("showId", String.valueOf(testShowId)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.alreadyEnrolled").value(true));

                assertThat(waitlistEntryRepository
                                .findByShowIdAndStatusOrderByJoinedAtAsc(testShowId, "WAITING"))
                                .hasSize(1);

                // 3. Trigger seat release notification
                mockMvc.perform(post("/api/v1/module3/waitlist/notify-release")
                                .param("showId", String.valueOf(testShowId))
                                .param("releasedSeatCount", "1"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.length()").value(1))
                                .andExpect(jsonPath("$[0].eventType").value("SEAT_RELEASE"))
                                .andExpect(jsonPath("$[0].status").value("SIMULATED_SENT"));

                // 4. Verify waitlist entry changed to NOTIFIED
                List<WaitlistEntry> allEntries = waitlistEntryRepository.findAll();

                WaitlistEntry notifiedEntry = allEntries.stream()
                                .filter(entry -> entry.getUserId() == testUserId
                                                && entry.getShowId() == testShowId)
                                .findFirst()
                                .orElseThrow();

                assertThat(notifiedEntry.getStatus()).isEqualTo("NOTIFIED");
                assertThat(notifiedEntry.getNotifiedAt()).isNotNull();

                // 5. Verify seat-release notification was persisted
                List<NotificationLog> logs = notificationLogRepository.findByUserIdOrderByCreatedAtDesc(testUserId);

                assertThat(logs)
                                .anySatisfy(log -> {
                                        assertThat(log.getEventType()).isEqualTo("SEAT_RELEASE");
                                        assertThat(log.getChannel()).isEqualTo("EMAIL");
                                        assertThat(log.getStatus()).isEqualTo("SIMULATED_SENT");
                                        assertThat(log.getCreatedAt()).isNotNull();
                                });
        }

        @Test
        void tcM303_getBoxOfficeAnalytics_returnsOkAndMetrics() throws Exception {

                // 1. Capture existing analytics before inserting test bookings
                String beforeResponse = mockMvc.perform(
                                get("/api/v1/module3/analytics/box-office"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("OK"))
                                .andReturn()
                                .getResponse()
                                .getContentAsString();

                JsonNode before = objectMapper.readTree(beforeResponse);

                // 2. Insert three actual booking records into H2
                bookingOrderRepository.save(createTestBooking(
                                990031, "M3 Test Movie A", "M3 Test Hall A",
                                BookingStatus.CONFIRMED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "100.00"));

                bookingOrderRepository.save(createTestBooking(
                                990032, "M3 Test Movie B", "M3 Test Hall B",
                                BookingStatus.CONFIRMED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "50.00"));

                bookingOrderRepository.save(createTestBooking(
                                990033, "M3 Test Movie C", "M3 Test Hall C",
                                BookingStatus.CANCELLED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "40.00"));

                bookingOrderRepository.flush();

                // 3. Retrieve analytics after inserting test bookings
                String afterResponse = mockMvc.perform(
                                get("/api/v1/module3/analytics/box-office"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("OK"))
                                .andExpect(jsonPath("$.totalOrders").exists())
                                .andExpect(jsonPath("$.totalRevenue").exists())
                                .andReturn()
                                .getResponse()
                                .getContentAsString();

                JsonNode after = objectMapper.readTree(afterResponse);
                System.out.println("BEFORE ANALYTICS: " + before.toPrettyString());
                System.out.println("AFTER ANALYTICS: " + after.toPrettyString());

                // 4. Verify the three additional orders are counted
                assertThat(after.path("totalOrders").asLong()
                                - before.path("totalOrders").asLong())
                                .isEqualTo(3);

                // 5. Verify confirmed and cancelled order counts
                assertThat(after.path("confirmedBookings").asLong()
                                - before.path("confirmedBookings").asLong())
                                .isEqualTo(2);

                assertThat(after.path("cancelledBookings").asLong()
                                - before.path("cancelledBookings").asLong())
                                .isEqualTo(1);

                // 6. Verify only non-cancelled bookings contribute to revenue
                BigDecimal revenueBefore = before.path("totalRevenue").decimalValue();

                BigDecimal revenueAfter = after.path("totalRevenue").decimalValue();

                assertThat(revenueAfter.subtract(revenueBefore))
                                .isEqualByComparingTo("150.00");
        }

        @Test
        void tcM304_getDemandAndCancellationTrends_returnsOkAndPeakHour() throws Exception {

                // Use a dedicated future date to avoid interference from other test data.
                LocalDate testDate = LocalDate.now().plusDays(30);

                // All bookings are created on the same date.
                // Their show times are deliberately arranged to produce a clear peak hour.
                BookingOrder booking1 = createTestBooking(
                                93001,
                                "M3 Demand Movie A",
                                "M3 Demand Hall A",
                                BookingStatus.CONFIRMED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "100.00");

                BookingOrder booking2 = createTestBooking(
                                93002,
                                "M3 Demand Movie B",
                                "M3 Demand Hall B",
                                BookingStatus.CANCELLED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "50.00");

                BookingOrder booking3 = createTestBooking(
                                93003,
                                "M3 Demand Movie C",
                                "M3 Demand Hall C",
                                BookingStatus.CONFIRMED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "80.00");

                // Set booking creation dates for date-range filtering.
                booking1.setCreatedAt(testDate.atTime(10, 0));
                booking2.setCreatedAt(testDate.atTime(11, 0));
                booking3.setCreatedAt(testDate.atTime(12, 0));

                // Set show times to test demand-hour aggregation.
                booking1.setShowDateTime(testDate.atTime(19, 0));
                booking2.setShowDateTime(testDate.atTime(19, 30));
                booking3.setShowDateTime(testDate.atTime(20, 0));

                bookingOrderRepository.saveAll(List.of(booking1, booking2, booking3));
                bookingOrderRepository.flush();

                // Request trends for the test date only.
                String response = mockMvc.perform(get("/api/v1/module3/analytics/trends")
                                .param("fromDate", testDate.toString())
                                .param("toDate", testDate.toString()))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("OK"))
                                .andReturn()
                                .getResponse()
                                .getContentAsString();

                JsonNode result = objectMapper.readTree(response);

                // Verify date filters.
                assertEquals(testDate.toString(), result.path("fromDate").asText());
                assertEquals(testDate.toString(), result.path("toDate").asText());

                // Verify booking totals.
                assertEquals(3, result.path("totalOrdersAnalyzed").asInt());
                assertEquals(1, result.path("cancelledOrders").asInt());

                // 1 cancelled out of 3 bookings = 33.33%.
                assertEquals(33.33, result.path("cancellationRatePercent").asDouble(), 0.01);

                // Verify peak-hour calculation.
                assertEquals("19:00", result.path("peakHour").asText());

                // Verify hourly demand distribution.
                JsonNode demandByHour = result.path("demandByHour");

                assertEquals(2, demandByHour.path("19:00").asInt());
                assertEquals(1, demandByHour.path("20:00").asInt());
        }

        @Test
        void tcM305_exportBoxOfficeReport_csvAndPdfDownload() throws Exception {

                LocalDate testDate = LocalDate.now().plusDays(31);

                BookingOrder booking1 = createTestBooking(
                                94001,
                                "M3 Export Movie A",
                                "M3 Export Hall A",
                                BookingStatus.CONFIRMED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "120.00");

                BookingOrder booking2 = createTestBooking(
                                94002,
                                "M3 Export Movie B",
                                "M3 Export Hall B",
                                BookingStatus.CANCELLED,
                                PaymentStatus.SIMULATED_SUCCESS,
                                "60.00");

                booking1.setCreatedAt(testDate.atTime(10, 0));
                booking2.setCreatedAt(testDate.atTime(11, 0));

                booking1.setShowDateTime(testDate.atTime(19, 0));
                booking2.setShowDateTime(testDate.atTime(19, 30));

                bookingOrderRepository.saveAll(List.of(booking1, booking2));
                bookingOrderRepository.flush();

                // Test CSV export.
                MvcResult csvResult = mockMvc.perform(get("/api/v1/module3/reports/export")
                                .param("format", "CSV")
                                .param("fromDate", testDate.toString())
                                .param("toDate", testDate.toString()))
                                .andExpect(status().isOk())
                                .andReturn();

                String csv = csvResult.getResponse().getContentAsString();

                assertTrue(csv.contains("FromDate,ToDate,Status"));
                assertTrue(csv.contains("ConfirmedBookings"));
                assertTrue(csv.contains("CancelledBookings"));
                assertTrue(csv.contains("TotalRevenueRM"));
                assertTrue(csv.contains("PeakHour"));
                assertTrue(csv.contains("CancellationRatePercent"));

                assertTrue(csv.contains(testDate.toString()));
                assertTrue(csv.contains("2")); // Confirmed + cancelled total
                assertTrue(csv.contains("1")); // Confirmed bookings
                assertTrue(csv.contains("1")); // Cancelled bookings
                assertTrue(csv.contains("120.0")); // Revenue from confirmed booking
                assertTrue(csv.contains("19:00")); // Peak hour
                assertTrue(csv.contains("50.0")); // Cancellation rate

                // Test PDF export.
                MvcResult pdfResult = mockMvc.perform(get("/api/v1/module3/reports/export")
                                .param("format", "PDF")
                                .param("fromDate", testDate.toString())
                                .param("toDate", testDate.toString()))
                                .andExpect(status().isOk())
                                .andReturn();

                byte[] pdf = pdfResult.getResponse().getContentAsByteArray();

                // Verify that the downloaded file has a valid PDF header.
                assertTrue(
                                new String(pdf, 0, Math.min(pdf.length, 8), StandardCharsets.US_ASCII)
                                                .startsWith("%PDF-"));

                // Load the generated PDF and extract its actual text.
                try (PDDocument document = PDDocument.load(
                                new ByteArrayInputStream(pdf))) {

                        assertFalse(document.isEncrypted());
                        assertTrue(document.getNumberOfPages() >= 1);

                        String pdfContent = new PDFTextStripper().getText(document);

                        assertTrue(pdfContent.contains("BookMyShow M3 Box-Office Report"));
                        assertTrue(pdfContent.contains("Confirmed: 1"));
                        assertTrue(pdfContent.contains("Cancelled: 1"));
                        assertTrue(pdfContent.contains("Revenue: RM 120.0"));
                        assertTrue(pdfContent.contains("Peak Hour: 19:00"));
                        assertTrue(pdfContent.contains("Cancel Rate: 50.0%"));
                }
        }

        @Test
        void tcM306_dispatchWithNullUserId_usesDefaultUserId() throws Exception {
                Map<String, Object> body = new HashMap<>();
                body.put("userId", null);
                body.put("channel", "EMAIL");
                body.put("eventType", "GENERAL");
                body.put("message", "Test notification with null userId");

                mockMvc.perform(post("/api/v1/module3/notifications/dispatch")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.userId").value(1))
                                .andExpect(jsonPath("$.status").value("SIMULATED_SENT"));

                List<NotificationLog> logs = notificationLogRepository.findByUserIdOrderByCreatedAtDesc(1);

                assertThat(logs).isNotEmpty();
                assertThat(logs.get(0).getMessage())
                                .contains("Test notification with null userId");
        }

        @Test
        void tcM307_dispatchWithLongMessage_truncatesToDatabaseLimit()
                        throws Exception {

                int testUserId = 97007;
                String longMessage = "X".repeat(2000);

                Map<String, Object> body = Map.of(
                                "userId", testUserId,
                                "channel", "EMAIL",
                                "eventType", "GENERAL",
                                "message", longMessage);

                MvcResult result = mockMvc.perform(
                                post("/api/v1/module3/notifications/dispatch")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(objectMapper.writeValueAsString(body)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("SIMULATED_SENT"))
                                .andReturn();

                JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());

                String returnedMessage = response.path("message").asText();

                assertEquals(1000, returnedMessage.length());
                assertThat(returnedMessage).startsWith("[SIMULATED / SANDBOX] ");

                List<NotificationLog> logs = notificationLogRepository.findByUserIdOrderByCreatedAtDesc(
                                testUserId);

                assertThat(logs).hasSize(1);
                assertEquals(1000, logs.get(0).getMessage().length());
        }

        @Test
        void tcM308_exportPdfWithWhitespace_trimsFormatCorrectly()
                        throws Exception {

                MvcResult result = mockMvc.perform(
                                get("/api/v1/module3/reports/export")
                                                .param("format", " PDF "))
                                .andExpect(status().isOk())
                                .andReturn();

                assertThat(result.getResponse().getContentType())
                                .isEqualTo(MediaType.APPLICATION_PDF_VALUE);

                assertThat(result.getResponse().getHeader("Content-Disposition"))
                                .contains("box-office-report.pdf");

                byte[] pdf = result.getResponse().getContentAsByteArray();

                assertTrue(
                                new String(
                                                pdf,
                                                0,
                                                Math.min(pdf.length, 8),
                                                StandardCharsets.US_ASCII).startsWith("%PDF-"));

                try (PDDocument document = PDDocument.load(new ByteArrayInputStream(pdf))) {
                        assertTrue(document.getNumberOfPages() >= 1);
                }
        }

        @Test
        void tcM309_exportUnsupportedFormat_returnsBadRequest()
                        throws Exception {

                mockMvc.perform(
                                get("/api/v1/module3/reports/export")
                                                .param("format", "xlsx"))
                                .andExpect(status().isBadRequest());
        }
}