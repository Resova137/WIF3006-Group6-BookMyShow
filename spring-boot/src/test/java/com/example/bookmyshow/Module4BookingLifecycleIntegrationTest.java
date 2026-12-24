package com.example.bookmyshow;

import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.module4.dto.*;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.exception.BookingConflictException;
import com.example.bookmyshow.module4.repository.ShowSeatRepository;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Comprehensive verification suite for Module 4 (Niu Bingkun, 22090512):
 * M4.1 Timed seat hold + expiry + 2-thread concurrency guard
 * M4.2 Promo code validation engine (positive & negative rules)
 * M4.3 Simulated sandbox checkout (CARD/FPX/EWALLET) + decline retry + offline ZXing QR
 * M4.4 Policy-based tiered refund cancellation (80% / 50% / 0% on total paid incl. F&B) + atomic seat release
 * M4.5 F&B combo add-on bundling updating ShowSeat.isFoodAttached
 * UAT-03 End-to-end acceptance workflow
 */
@SpringBootTest
@AutoConfigureMockMvc
// Runs Module 4 standalone with fixed seat prices and without the Module 5 peer adapter.
@TestPropertySource(properties = {
        "bms.hall.dynamic-pricing-enabled=false",
        "bms.module5.peer-service.enabled=false"
})
class Module4BookingLifecycleIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private ShowSeatRepository showSeatRepository;

    @Test
    void tcM401_timedSeatHoldManualReleaseAndAutoExpiry() throws Exception {
        // Create hold and release manually (Alternative Flow A1)
        SeatHoldRequest holdReq = SeatHoldRequest.builder()
                .userId(1)
                .showId(1)
                .seatNumbers(List.of("1B"))
                .ttlSecondsOverride(120L)
                .build();

        MvcResult created = mockMvc.perform(post("/api/v1/module4/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(holdReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.seatSubtotal").value(18.00))
                .andReturn();
        SeatHoldResponse holdResp = objectMapper.readValue(created.getResponse().getContentAsString(), SeatHoldResponse.class);

        // Duplicate hold on same seat must return HTTP 409 Conflict without partial lock
        SeatHoldRequest conflictReq = SeatHoldRequest.builder()
                .userId(2)
                .showId(1)
                .seatNumbers(List.of("1B", "1C"))
                .build();
        mockMvc.perform(post("/api/v1/module4/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(conflictReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SEAT_CONFLICT"));

        // Manual release restores 1B
        mockMvc.perform(delete("/api/v1/module4/holds/" + holdResp.getHoldToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED"));

        // Short 1-second TTL hold expires automatically and frees seat for next customer
        SeatHoldRequest shortHold = SeatHoldRequest.builder()
                .userId(1)
                .showId(1)
                .seatNumbers(List.of("1B"))
                .ttlSecondsOverride(1L)
                .build();
        SeatHoldResponse shortResp = bookingService.createSeatHold(shortHold);
        Thread.sleep(1200);

        int expiredCount = bookingService.expireStaleHolds();
        assertThat(expiredCount).isGreaterThanOrEqualTo(1);
        assertThat(bookingService.getSeatHold(shortResp.getHoldToken()).getStatus()).isEqualTo(HoldStatus.EXPIRED);

        // User 2 can now acquire 1B cleanly
        SeatHoldResponse reacquired = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(2).showId(1).seatNumbers(List.of("1B")).build());
        assertThat(reacquired.getStatus()).isEqualTo(HoldStatus.ACTIVE);
        bookingService.releaseSeatHold(reacquired.getHoldToken());
    }

    @Test
    void tcM401_concurrentTwoThreadRaceOnSameSeatAllowsExactlyOneWinner() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);
        List<String> winningTokens = new CopyOnWriteArrayList<>();

        Callable<Void> task1 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                SeatHoldResponse r = bookingService.createSeatHold(
                        SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1F")).build());
                successes.incrementAndGet();
                winningTokens.add(r.getHoldToken());
            } catch (BookingConflictException ex) {
                conflicts.incrementAndGet();
            }
            return null;
        };

        Callable<Void> task2 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            try {
                SeatHoldResponse r = bookingService.createSeatHold(
                        SeatHoldRequest.builder().userId(2).showId(1).seatNumbers(List.of("1F")).build());
                successes.incrementAndGet();
                winningTokens.add(r.getHoldToken());
            } catch (BookingConflictException ex) {
                conflicts.incrementAndGet();
            }
            return null;
        };

        List<Future<Void>> futures = new ArrayList<>();
        futures.add(pool.submit(task1));
        futures.add(pool.submit(task2));

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        for (Future<Void> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        // Deterministic concurrency assertion: strictly 1 winner, strictly 1 conflict
        assertThat(successes.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);

        // Cleanup hold for other tests
        for (String token : winningTokens) {
            bookingService.releaseSeatHold(token);
        }
    }

    @Test
    void tcM402_promoCodeValidationPositiveAndNegativeRules() throws Exception {
        // Valid WELCOME10 (10% on RM 50 -> RM 5.00 off)
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("WELCOME10").subtotal(new BigDecimal("50.00")).hasCombo(false).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.discountAmount").value(5.00))
                .andExpect(jsonPath("$.netPayable").value(45.00));

        // Valid WEEKEND20 (20% on RM 60 -> RM 12.00 off)
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("WEEKEND20").subtotal(new BigDecimal("60.00")).hasCombo(false).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.discountAmount").value(12.00));

        // COMBO15 without combo -> rejected with COMBO_REQUIRED
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("COMBO15").subtotal(new BigDecimal("36.00")).hasCombo(false).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errorCode").value("COMBO_REQUIRED"));

        // COMBO15 with combo -> valid RM 5.00 off
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("COMBO15").subtotal(new BigDecimal("33.00")).hasCombo(true).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.discountAmount").value(5.00));

        // EXPIRED50 -> PROMO_EXPIRED
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("EXPIRED50").subtotal(new BigDecimal("50.00")).hasCombo(false).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errorCode").value("PROMO_EXPIRED"));

        // LIMIT0 -> PROMO_QUOTA_EXHAUSTED
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("LIMIT0").subtotal(new BigDecimal("50.00")).hasCombo(false).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errorCode").value("PROMO_QUOTA_EXHAUSTED"));

        // Below min spend for WEEKEND20 (RM 40 min)
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                PromoValidationRequest.builder().code("WEEKEND20").subtotal(new BigDecimal("18.00")).hasCombo(false).build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errorCode").value("MIN_SPEND_NOT_MET"));
    }

    @Test
    void tcM403_and_tcM405_sandboxCheckoutDeclineRetryAndOfflineQrWithComboFlag() throws Exception {
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2A")).build());

        // Deterministic sandbox decline (ends with 0000) returns HTTP 402 and preserves ACTIVE hold
        CheckoutRequest declinedReq = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-0000")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_POPCORN").quantity(1).build()))
                .promoCode("COMBO15")
                .build();

        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(declinedReq)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.errorCode").value("SIMULATED_PAYMENT_DECLINED"));

        // Hold must still be ACTIVE after failed payment
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Deterministic sandbox decline (containing DECLINE) also returns HTTP 402 and preserves ACTIVE hold
        CheckoutRequest declinedKeywordReq = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("CARD-DECLINE")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_POPCORN").quantity(1).build()))
                .promoCode("COMBO15")
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(declinedKeywordReq)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.errorCode").value("SIMULATED_PAYMENT_DECLINED"));
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Retry with FPX approved -> succeeds, RM 28 (seat 2A) + RM 15 (COMBO_POPCORN) - RM 5 (COMBO15) = RM 38.00
        CheckoutRequest okReq = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.FPX)
                .paymentDetails("FPX-MBB-8899")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_POPCORN").quantity(1).build()))
                .promoCode("COMBO15")
                .build();

        MvcResult okRes = mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(okReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentMethod").value("FPX"))
                .andExpect(jsonPath("$.paymentStatus").value("SIMULATED_SUCCESS"))
                .andExpect(jsonPath("$.seatSubtotal").value(28.00))
                .andExpect(jsonPath("$.comboTotal").value(15.00))
                .andExpect(jsonPath("$.discountAmount").value(5.00))
                .andExpect(jsonPath("$.totalPaid").value(38.00))
                .andExpect(jsonPath("$.foodAttached").value(true))
                .andExpect(jsonPath("$.sandboxNotice", containsString("SIMULATED / SANDBOX")))
                .andExpect(jsonPath("$.qrImageBase64", startsWith("data:image/png;base64,")))
                .andReturn();

        CheckoutResponse checkoutResp = objectMapper.readValue(okRes.getResponse().getContentAsString(), CheckoutResponse.class);

        // Verify upstream ShowSeat.isFoodAttached is persisted true and isAvailable is false
        ShowSeat bookedSeat = showSeatRepository.findByShowIdOrderBySeatNoAsc(1).stream()
                .filter(s -> s.getSeatNo().equals("2A")).findFirst().orElseThrow();
        assertThat(bookedSeat.isAvailable()).isFalse();
        assertThat(bookedSeat.isFoodAttached()).isTrue();

        // Clean up by cancelling (also exercises 80% tier on Show #1 +48h)
        CancelBookingResponse cancel = bookingService.cancelBooking(checkoutResp.getBookingReference(), new CancelBookingRequest("cleanup"));
        assertThat(cancel.getRefundPercent()).isEqualTo(80);
        assertThat(cancel.getRefundAmount()).isEqualByComparingTo(new BigDecimal("30.40"));
    }

    @Test
    void tcM404_allThreeRefundTiersAndAtomicSeatRelease() throws Exception {
        // Tier 1: Show #1 (+48h >= 24h) -> 80% refund on total paid incl. F&B
        SeatHoldResponse h1 = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2B")).build());
        CheckoutResponse b1 = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(h1.getHoldToken())
                .paymentMethod(PaymentMethod.EWALLET)
                .paymentDetails("TNG-9911")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_COUPLE").quantity(1).build()))
                .build()); // 28 + 28 = 56.00
        CancelBookingResponse c1 = bookingService.cancelBooking(b1.getBookingReference(), new CancelBookingRequest("Tier 80% test"));
        assertThat(c1.getRefundPercent()).isEqualTo(80);
        assertThat(c1.getTotalPaidBasis()).isEqualByComparingTo("56.00");
        assertThat(c1.getRefundAmount()).isEqualByComparingTo("44.80");

        // Double cancel rejected with HTTP 409
        mockMvc.perform(post("/api/v1/module4/bookings/" + b1.getBookingReference() + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BOOKING_ALREADY_CANCELLED"));

        // Tier 2: Show #2 (+6h in 2-24h) -> 50% refund
        SeatHoldResponse h2 = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(2).seatNumbers(List.of("1A")).build());
        CheckoutResponse b2 = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(h2.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build()); // 18.00
        CancelBookingResponse c2 = bookingService.cancelBooking(b2.getBookingReference(), new CancelBookingRequest("Tier 50% test"));
        assertThat(c2.getRefundPercent()).isEqualTo(50);
        assertThat(c2.getRefundAmount()).isEqualByComparingTo("9.00");

        // Tier 3: Show #3 (+1h < 2h) -> 0% refund, seats still released atomically
        SeatHoldResponse h3 = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(2).showId(3).seatNumbers(List.of("1A")).build());
        CheckoutResponse b3 = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(h3.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("MC-5100")
                .build()); // 18.00
        CancelBookingResponse c3 = bookingService.cancelBooking(b3.getBookingReference(), new CancelBookingRequest("Tier 0% test"));
        assertThat(c3.getRefundPercent()).isEqualTo(0);
        assertThat(c3.getRefundAmount()).isEqualByComparingTo("0.00");

        ShowSeat releasedSeat3 = showSeatRepository.findByShowIdOrderBySeatNoAsc(3).stream()
                .filter(s -> s.getSeatNo().equals("1A")).findFirst().orElseThrow();
        assertThat(releasedSeat3.isAvailable()).isTrue();
        assertThat(releasedSeat3.isFoodAttached()).isFalse();
    }

    @Test
    void uat03_endToEndModule4CustomerJourney() throws Exception {
        // Step 1: Acquire timed seat hold on 2C & 2D (Premium RM28 x 2 = RM56) for Show #1 (+48h)
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2C", "2D")).build());
        assertThat(hold.getSeatSubtotal()).isEqualByComparingTo("56.00");

        // Step 2: Validate WEEKEND20 with COMBO_FAMILY (RM56 + RM48 = RM104 -> 20% = RM20.80 -> Net RM83.20)
        PromoValidationResponse promo = bookingService.validatePromo(
                PromoValidationRequest.builder().code("WEEKEND20").subtotal(new BigDecimal("104.00")).hasCombo(true).build());
        assertThat(promo.isValid()).isTrue();
        assertThat(promo.getDiscountAmount()).isEqualByComparingTo("20.80");
        assertThat(promo.getNetPayable()).isEqualByComparingTo("83.20");

        // Step 2b: Deterministic sandbox CARD decline (0000) preserves ACTIVE hold for retry
        CheckoutRequest declinedUat = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-0000")
                .promoCode("WEEKEND20")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_FAMILY").quantity(1).build()))
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(declinedUat)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.errorCode").value("SIMULATED_PAYMENT_DECLINED"));
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Step 3: Checkout via simulated CARD with COMBO_FAMILY + WEEKEND20
        CheckoutResponse booking = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .promoCode("WEEKEND20")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_FAMILY").quantity(1).build()))
                .build());
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getTotalPaid()).isEqualByComparingTo("83.20");
        assertThat(booking.isFoodAttached()).isTrue();
        assertThat(booking.getQrImageBase64()).startsWith("data:image/png;base64,");
        assertThat(booking.getQrPayload()).contains(booking.getBookingReference(), "2C,2D", "COMBO_FAMILY x1");

        // Step 4: Verify both seats are booked with isFoodAttached=true
        List<ShowSeat> afterBook = showSeatRepository.findByShowIdOrderBySeatNoAsc(1).stream()
                .filter(s -> s.getSeatNo().equals("2C") || s.getSeatNo().equals("2D")).toList();
        assertThat(afterBook).hasSize(2).allSatisfy(s -> {
            assertThat(s.isAvailable()).isFalse();
            assertThat(s.isFoodAttached()).isTrue();
        });

        // Step 5: Cancel booking (>=24h tier -> 80% of RM83.20 = RM66.56) and confirm atomic seat + food flag release
        CancelBookingResponse cancel = bookingService.cancelBooking(booking.getBookingReference(),
                new CancelBookingRequest("UAT-03 acceptance verification"));
        assertThat(cancel.getRefundPercent()).isEqualTo(80);
        assertThat(cancel.getRefundAmount()).isEqualByComparingTo("66.56");
        assertThat(cancel.getReleasedSeats()).containsExactly("2C", "2D");

        List<ShowSeat> afterCancel = showSeatRepository.findByShowIdOrderBySeatNoAsc(1).stream()
                .filter(s -> s.getSeatNo().equals("2C") || s.getSeatNo().equals("2D")).toList();
        assertThat(afterCancel).hasSize(2).allSatisfy(s -> {
            assertThat(s.isAvailable()).isTrue();
            assertThat(s.isFoodAttached()).isFalse();
        });
    }

    @Test
    void edgeCases_malformedJsonNegativeInputsAndExpiredCheckoutRejected() throws Exception {
        // 1. Malformed JSON -> structured HTTP 400 MALFORMED_JSON
        mockMvc.perform(post("/api/v1/module4/holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_JSON"));

        // 2. Unsupported PaymentMethod enum -> structured HTTP 400 MALFORMED_JSON
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdToken\":\"HOLD-1234\",\"paymentMethod\":\"CRYPTO\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_JSON"));

        // 3. Negative combo quantity -> structured HTTP 400 INVALID_REQUEST
        CheckoutRequest negCombo = CheckoutRequest.builder()
                .holdToken("HOLD-TEST")
                .paymentMethod(PaymentMethod.CARD)
                .combos(List.of(ComboOrderItem.builder().code("COMBO_POPCORN").quantity(-2).build()))
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(negCombo)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // 4. Negative promo subtotal -> structured HTTP 400 INVALID_REQUEST
        PromoValidationRequest negSubtotal = PromoValidationRequest.builder()
                .code("WELCOME10")
                .subtotal(new BigDecimal("-10.00"))
                .hasCombo(false)
                .build();
        mockMvc.perform(post("/api/v1/module4/promos/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(negSubtotal)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // 5. Checking out an expired hold returns HTTP 409 HOLD_EXPIRED
        SeatHoldResponse shortHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1D")).ttlSecondsOverride(1L).build());
        Thread.sleep(1150);
        CheckoutRequest expiredCheckout = CheckoutRequest.builder()
                .holdToken(shortHold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(expiredCheckout)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("HOLD_EXPIRED"));
    }

    @Test
    void standaloneMissingModulesDegradeSafelyAndCinemaInitiatedCancellationGivesFullRefund() throws Exception {
        // Without M1/M2 registered: hold degrades safely to base seat price (RM 18.00) and age-not-checked log
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(3).seatNumbers(List.of("1B")).build());
        assertThat(hold.getSeatSubtotal()).isEqualByComparingTo("18.00");

        // Negative pointsToRedeem rejected with HTTP 400 INVALID_REQUEST
        CheckoutRequest negativePoints = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(-50)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(negativePoints)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        // Requesting pointsToRedeem > 0 when Module 5 is absent returns HTTP 503 LOYALTY_SERVICE_UNAVAILABLE and preserves ACTIVE hold
        CheckoutRequest unavailablePoints = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(200)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unavailablePoints)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_SERVICE_UNAVAILABLE"));
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Retrying without points (pointsToRedeem = 0) succeeds cleanly even when M5 is absent
        CheckoutRequest noPointsCheckout = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build();
        MvcResult checkoutRes = mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(noPointsCheckout)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pointsRedeemed").value(0))
                .andExpect(jsonPath("$.loyaltyDiscountAmount").value(0.00))
                .andExpect(jsonPath("$.totalPaid").value(18.00))
                .andReturn();
        CheckoutResponse confirmed = objectMapper.readValue(
                checkoutRes.getResponse().getContentAsString(), CheckoutResponse.class);

        // Gap 4: Show #3 is +1h (< 2h, normally 0% customer refund), but cinemaInitiated=true grants 100% full refund!
        CancelBookingRequest cinemaCancel = CancelBookingRequest.builder()
                .reason("Projector malfunction — cinema cancelled show")
                .cinemaInitiated(true)
                .build();
        mockMvc.perform(post("/api/v1/module4/bookings/" + confirmed.getBookingReference() + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cinemaCancel)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cinemaInitiated").value(true))
                .andExpect(jsonPath("$.refundPercent").value(100))
                .andExpect(jsonPath("$.refundAmount").value(18.00));

        // Verify seat 1B on Show #3 was atomically released
        ShowSeat releasedSeat = showSeatRepository.findByShowIdOrderBySeatNoAsc(3).stream()
                .filter(s -> s.getSeatNo().equals("1B")).findFirst().orElseThrow();
        assertThat(releasedSeat.isAvailable()).isTrue();
        assertThat(releasedSeat.isFoodAttached()).isFalse();
    }
}
