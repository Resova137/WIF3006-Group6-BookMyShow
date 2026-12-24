package com.example.bookmyshow;

import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.module1.api.MovieDiscoveryService;
import com.example.bookmyshow.module2.api.HallOperationsService;
import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module4.dto.*;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.DiscountType;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.model.PromoCode;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;
import com.example.bookmyshow.module4.repository.PromoCodeRepository;
import com.example.bookmyshow.module4.repository.ShowSeatRepository;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real Spring Boot cross-module integration tests verifying all Module
 * Connections agreements:
 * - Rule 1: ObjectProvider optional wiring prevents circular-dependency startup
 * crashes
 * - Link 1: M1.checkAgeEligibility (and legacy isAgeEligible default bridge)
 * - Gap 7 & Link 2: M2.isSeatBlocked and M2.calculateDynamicPrice (with
 * base-price fallback)
 * - Rule 3 & Link 3a: M5.redeemPointsForDiscount called strictly AFTER payment
 * validation (declined never deducts points)
 * - Rule 2 & Link 3b/4: M5.accrueLoyaltyPoints & M3.notifyWaitlistOnSeatRelease
 * execute post-commit in a new transaction
 * so even a failing @Transactional peer bean never triggers
 * UnexpectedRollbackException or undoes saved bookings/cancellations
 * - Gap 4: cinemaInitiated=true grants 100% full refund without sending
 * spurious waitlist seat-release alerts
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(Module4CrossModuleIntegrationTest.CrossModuleStubConfig.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:bmsdb_crossmod;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Module4CrossModuleIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private BookingOrderRepository bookingOrderRepository;

    @Autowired
    private PromoCodeRepository promoCodeRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ShowSeatRepository showSeatRepository;

    @Autowired
    private StubMovieDiscoveryService stubM1;

    @Autowired
    private StubHallOperationsService stubM2;

    @Autowired
    private StubNotificationAnalyticsService stubM3;

    @Autowired
    private StubAuthLoyaltyService stubM5;

    @BeforeEach
    void resetStubs() {
        stubM1.reset();
        stubM2.reset();
        stubM3.reset();
        stubM5.reset();
    }

    @Test
    void rule1AndSharedContracts_noCircularDependencyAndInterfaceUpdatesAlign() {
        // Stub M1/M2/M3 directly constructor-inject BookingLifecycleService; Spring
        // context started cleanly via ObjectProvider.
        assertThat(stubM1.getBookingService()).isNotNull();
        assertThat(stubM2.detectAffectedBookings(1)).isInstanceOf(List.class);

        // MovieDiscoveryService legacy isAgeEligible delegates to checkAgeEligibility
        stubM1.setEligibility(Map.of("eligible", true, "reason", "Customer meets P12 rating"));
        assertThat(stubM1.isAgeEligible(1, 1)).isTrue();
        stubM1.setEligibility(Map.of("eligible", false, "reason", "Rated 18"));
        assertThat(stubM1.isAgeEligible(1, 1)).isFalse();

        // NotificationAnalyticsService.joinWaitlist contract (Gap 5)
        Map<String, Object> waitlistResp = stubM3.joinWaitlist(1, 1);
        assertThat(waitlistResp).containsEntry("status", "WAITLISTED");
    }

    @Test
    void link1AgeCheck_gap7BlockedSeats_andLink2DynamicPricingWithFallback() throws Exception {
        // 1. Link 1: M1 rejects underage user -> HTTP 400 AGE_NOT_ELIGIBLE with M1
        // reason, zero seats held
        stubM1.setEligibility(Map.of("eligible", false, "reason", "Movie is rated 18; customer age is 16."));
        SeatHoldRequest blockedByAge = SeatHoldRequest.builder()
                .userId(1).showId(1).seatNumbers(List.of("1A")).build();
        mockMvc.perform(post("/api/v1/module4/holds")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(blockedByAge)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("AGE_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.message").value("Movie is rated 18; customer age is 16."));
        assertThat(stubM1.getLastCheckedMovieId()).isEqualTo(1);

        // 2. Link 1 approved + Gap 7: M2 blocks seat 1A -> atomic HTTP 409 SEAT_BLOCKED
        // (1B NOT partially held!)
        stubM1.setEligibility(Map.of("eligible", true, "reason", "Eligible"));
        stubM2.blockSeat(1, "1A");
        SeatHoldRequest blockedSeatReq = SeatHoldRequest.builder()
                .userId(1).showId(1).seatNumbers(List.of("1A", "1B")).build();
        mockMvc.perform(post("/api/v1/module4/holds")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(blockedSeatReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SEAT_BLOCKED"));

        // Confirm 1B was NOT partially locked and can now be held with Link 2 dynamic
        // pricing (RM 35.50 vs base RM 18)
        stubM2.setDynamicPrice(1, "1B", new BigDecimal("35.50"));
        SeatHoldResponse dynamicHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1B")).build());
        assertThat(dynamicHold.getSeatSubtotal()).isEqualByComparingTo("35.50");
        bookingService.releaseSeatHold(dynamicHold.getHoldToken());

        // 3. Link 2 fallback: M2 returns null -> falls back to ShowSeat base price RM
        // 18.00
        stubM2.setDynamicPrice(1, "1C", null);
        SeatHoldResponse nullFallbackHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1C")).build());
        assertThat(nullFallbackHold.getSeatSubtotal()).isEqualByComparingTo("18.00");
        bookingService.releaseSeatHold(nullFallbackHold.getHoldToken());

        // 4. Link 2 exception fallback: @Transactional M2 throws RuntimeException ->
        // falls back to base price RM 18.00
        // without triggering UnexpectedRollbackException!
        stubM2.setThrowOnDynamicPrice(true);
        SeatHoldResponse exFallbackHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1D")).build());
        assertThat(exFallbackHold.getSeatSubtotal()).isEqualByComparingTo("18.00");
        bookingService.releaseSeatHold(exFallbackHold.getHoldToken());

        // 5. Link 2 re-entrant read: M2 dynamic pricing reads M4 listShows() after an
        // expired hold exists -> zero lock timeout!
        stubM2.reset();
        SeatHoldResponse staleHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(2).showId(1).seatNumbers(List.of("1E")).ttlSecondsOverride(1L)
                        .build());
        Thread.sleep(1150);
        stubM2.setReadShowsOnDynamicPrice(true);
        stubM2.setDynamicPrice(1, "1D", new BigDecimal("31.00"));
        SeatHoldResponse reentrantHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1D")).build());
        assertThat(reentrantHold.getSeatSubtotal()).isEqualByComparingTo("31.00");
        assertThat(bookingService.getSeatHold(staleHold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.EXPIRED);
        bookingService.releaseSeatHold(reentrantHold.getHoldToken());

        // 6. Link 1 edge cases: empty map {} rejects with default reason; explicit null
        // map degrades open (age not checked)
        stubM1.setEligibility(Map.of());
        mockMvc.perform(post("/api/v1/module4/holds")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1D")).build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("AGE_NOT_ELIGIBLE"));

        stubM1.setEligibility(null);
        SeatHoldResponse nullAgeHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1D")).build());
        assertThat(nullAgeHold.getStatus()).isEqualTo(HoldStatus.ACTIVE);
        bookingService.releaseSeatHold(nullAgeHold.getHoldToken());
    }

    @Test
    void rule3DeclinedPaymentNeverDeductsPoints_approvedRedeems_insufficientPointsRollsBack() throws Exception {
        // Hold seat 2A (RM 28)
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2A")).build());

        // 1. Declined payment (0000) with pointsToRedeem=500 -> HTTP 402, hold stays
        // ACTIVE, ZERO points redeemed/accrued
        CheckoutRequest declineZero = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-0000")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_COUPLE").quantity(1).build()))
                .promoCode("COMBO15")
                .pointsToRedeem(500)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(declineZero)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.errorCode").value("SIMULATED_PAYMENT_DECLINED"));
        assertThat(stubM5.getRedeemCalls()).isEqualTo(0);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // 2. Declined payment (DECLINE keyword) with pointsToRedeem=500 -> STILL ZERO
        // points redeemed
        CheckoutRequest declineKeyword = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("CARD-DECLINE")
                .pointsToRedeem(500)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(declineKeyword)))
                .andExpect(status().isPaymentRequired());
        assertThat(stubM5.getRedeemCalls()).isEqualTo(0);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);

        // 3. Approved payment details, but M5 rejects redemption (insufficient points)
        // -> HTTP 400 & rollback!
        stubM5.setThrowOnRedeem(true);
        CheckoutRequest insufficientPts = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(99999)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(insufficientPts)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_REDEMPTION_FAILED"));
        assertThat(stubM5.getRedeemCalls()).isEqualTo(1);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // 3b. M5 throws a custom RuntimeException (not
        // IllegalArgumentException/IllegalStateException) -> still HTTP 400
        // LOYALTY_REDEMPTION_FAILED!
        stubM5.reset();
        stubM5.setThrowCustomRuntimeOnRedeem(true);
        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(insufficientPts)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_REDEMPTION_FAILED"));
        assertThat(stubM5.getRedeemCalls()).isEqualTo(1);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // 4. Approved payment + valid 500 points (RM 10.00 discount) + COMBO_COUPLE (RM
        // 28) + COMBO15 (-RM 5)
        // Gross = 28 + 28 = 56.00; Promo = 5.00; Loyalty = 10.00; Total Discount =
        // 15.00; Total Paid = 41.00
        stubM5.reset();
        stubM5.setRedeemDiscount(new BigDecimal("10.00"));
        CheckoutRequest approved = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.FPX)
                .paymentDetails("FPX-MBB-7788")
                .combos(List.of(ComboOrderItem.builder().code("COMBO_COUPLE").quantity(1).build()))
                .promoCode("COMBO15")
                .pointsToRedeem(500)
                .build();
        MvcResult okRes = mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(approved)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pointsRedeemed").value(500))
                .andExpect(jsonPath("$.loyaltyDiscountAmount").value(10.00))
                .andExpect(jsonPath("$.discountAmount").value(15.00))
                .andExpect(jsonPath("$.totalPaid").value(41.00))
                .andReturn();
        CheckoutResponse receipt = objectMapper.readValue(okRes.getResponse().getContentAsString(),
                CheckoutResponse.class);

        assertThat(stubM5.getRedeemCalls()).isEqualTo(1);
        assertThat(stubM5.getLastRedeemedPoints()).isEqualTo(500);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(1);
        assertThat(stubM5.getLastAccruedAmount()).isEqualByComparingTo("41.00");

        // Cleanup
        bookingService.cancelBooking(receipt.getBookingReference(), new CancelBookingRequest("cleanup"));

        // 5. Points discount exceeding payable amount is rejected with 400
        // LOYALTY_DISCOUNT_EXCEEDS_PAYABLE
        // so Spring rolls back M5's joined redemption and keeps the seat hold ACTIVE
        // (zero wasted points).
        stubM5.reset();
        stubM5.setRedeemDiscount(new BigDecimal("999.00"));
        SeatHoldResponse capHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2C")).build());
        CheckoutRequest overRedeemReq = CheckoutRequest.builder()
                .holdToken(capHold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(5000)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(overRedeemReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));
        assertThat(stubM5.getRedeemCalls()).isEqualTo(1);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
        assertThat(bookingService.getSeatHold(capHold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // 5a2. Sub-cent over-redemption (RM 28.004 > RM 28.00) must report exact RM
        // 28.004 instead of self-contradictory RM 28.00
        stubM5.reset();
        stubM5.setRedeemDiscount(new BigDecimal("28.004"));
        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(overRedeemReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"))
                .andExpect(jsonPath("$.message", containsString("RM 28.004")))
                .andExpect(jsonPath("$.message", containsString("RM 28.00")));
        assertThat(stubM5.getRedeemCalls()).isEqualTo(1);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
        assertThat(bookingService.getSeatHold(capHold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // 5b. Exact-match loyalty discount (RM 28.00 on RM 28.00 seat 2C) succeeds with
        // totalPaid = RM 0.00
        stubM5.reset();
        stubM5.setRedeemDiscount(new BigDecimal("28.00"));
        CheckoutResponse exactMatchReceipt = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(capHold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(2800)
                .build());
        assertThat(exactMatchReceipt.getLoyaltyDiscountAmount()).isEqualByComparingTo("28.00");
        assertThat(exactMatchReceipt.getDiscountAmount()).isEqualByComparingTo("28.00");
        assertThat(exactMatchReceipt.getTotalPaid()).isEqualByComparingTo("0.00");
        assertThat(exactMatchReceipt.getPointsRedeemed()).isEqualTo(2800);
        assertThat(stubM5.getRedeemCalls()).isEqualTo(1);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(1);
        bookingService.cancelBooking(exactMatchReceipt.getBookingReference(), new CancelBookingRequest("cleanup"));

        // 5c. 100%-discount promo (afterPromo == RM 0.00) with pointsToRedeem > 0
        // rejects BEFORE invoking M5!
        PromoCode free100 = promoCodeRepository.save(PromoCode.builder()
                .code("FREE100_STUB")
                .description("100% test promo")
                .discountType(DiscountType.PERCENTAGE)
                .discountValue(new BigDecimal("100.00"))
                .minSpend(BigDecimal.ZERO)
                .requiresCombo(false)
                .validFrom(LocalDateTime.now().minusDays(1))
                .validUntil(LocalDateTime.now().plusDays(7))
                .maxUses(10)
                .usedCount(0)
                .active(true)
                .build());
        try {
            stubM5.reset();
            stubM5.setRedeemDiscount(new BigDecimal("1.00"));
            SeatHoldResponse freeHold = bookingService.createSeatHold(
                    SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2C")).build());
            CheckoutRequest freeWithPts = CheckoutRequest.builder()
                    .holdToken(freeHold.getHoldToken())
                    .paymentMethod(PaymentMethod.CARD)
                    .paymentDetails("VISA-4242")
                    .promoCode("FREE100_STUB")
                    .pointsToRedeem(100)
                    .build();
            mockMvc.perform(post("/api/v1/module4/checkout")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(freeWithPts)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));
            assertThat(stubM5.getRedeemCalls()).isEqualTo(0);
            assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
            assertThat(bookingService.getSeatHold(freeHold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);
            assertThat(promoCodeRepository.findByCodeIgnoreCase("FREE100_STUB").orElseThrow().getUsedCount())
                    .isEqualTo(0);

            // Retrying with pointsToRedeem=0 succeeds cleanly with totalPaid=0.00
            CheckoutResponse freeReceipt = bookingService.checkout(CheckoutRequest.builder()
                    .holdToken(freeHold.getHoldToken())
                    .paymentMethod(PaymentMethod.CARD)
                    .paymentDetails("VISA-4242")
                    .promoCode("FREE100_STUB")
                    .pointsToRedeem(0)
                    .build());
            assertThat(freeReceipt.getTotalPaid()).isEqualByComparingTo("0.00");
            assertThat(freeReceipt.getPointsRedeemed()).isEqualTo(0);
            assertThat(freeReceipt.getLoyaltyDiscountAmount()).isEqualByComparingTo("0.00");
            assertThat(stubM5.getRedeemCalls()).isEqualTo(0);
            assertThat(stubM5.getAccrueCalls()).isEqualTo(1);
            bookingService.cancelBooking(freeReceipt.getBookingReference(), new CancelBookingRequest("cleanup"));
        } finally {
            promoCodeRepository.deleteById(free100.getId());
        }

        // 6. When M5 is present but pointsToRedeem=0, redeemPointsForDiscount is NOT
        // called while accrueLoyaltyPoints IS called
        stubM5.reset();
        SeatHoldResponse zeroPtsHold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2D")).build());
        CheckoutResponse zeroPtsReceipt = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(zeroPtsHold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(0)
                .build());
        assertThat(stubM5.getRedeemCalls()).isEqualTo(0);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(1);
        assertThat(zeroPtsReceipt.getPointsRedeemed()).isEqualTo(0);
        bookingService.cancelBooking(zeroPtsReceipt.getBookingReference(), new CancelBookingRequest("cleanup"));
    }

    @Test
    void rule2PostCommitSideEffectsRunAfterCommitAndTransactionalFailuresNeverRollbackOrderOrCancellation()
            throws Exception {
        // Hold seat 2B (RM 28)
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2B")).build());

        // Configure @Transactional M5 stub to verify order is ALREADY committed in DB,
        // then throw RuntimeException!
        stubM5.setThrowOnAccrue(true);

        CheckoutRequest req = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build();
        MvcResult res = mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.totalPaid").value(28.00))
                .andReturn();
        CheckoutResponse receipt = objectMapper.readValue(res.getResponse().getContentAsString(),
                CheckoutResponse.class);

        // Verify M5 accrual WAS invoked post-commit, saw the committed booking, failed
        // inside its own @Transactional,
        // yet did NOT roll back the saved booking or seat lock!
        assertThat(stubM5.getAccrueCalls()).isEqualTo(1);
        assertThat(stubM5.isOrderVisibleDuringAccrual()).isTrue();
        BookingOrder persisted = bookingOrderRepository.findByBookingReference(receipt.getBookingReference())
                .orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        ShowSeat bookedSeat = showSeatRepository.findByShowIdOrderBySeatNoAsc(1).stream()
                .filter(s -> s.getSeatNo().equals("2B")).findFirst().orElseThrow();
        assertThat(bookedSeat.isAvailable()).isFalse();

        // Now configure @Transactional M3 stub to verify cancellation is ALREADY
        // committed, then throw RuntimeException!
        stubM3.setThrowOnNotify(true);

        mockMvc.perform(post("/api/v1/module4/bookings/" + receipt.getBookingReference() + "/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CancelBookingRequest("Customer cancel"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.refundPercent").value(80))
                .andExpect(jsonPath("$.refundAmount").value(22.40));

        // Verify M3 waitlist notification WAS called post-commit, saw CANCELLED order +
        // released seat, failed inside
        // its own @Transactional, yet did NOT roll back the cancellation or re-lock
        // seat 2B!
        assertThat(stubM3.getNotifyCalls()).isEqualTo(1);
        assertThat(stubM3.getLastNotifiedShowId()).isEqualTo(1);
        assertThat(stubM3.getLastReleasedSeatCount()).isEqualTo(1);
        assertThat(stubM3.isSeatAlreadyReleasedDuringNotify()).isTrue();

        BookingOrder cancelled = bookingOrderRepository.findByBookingReference(receipt.getBookingReference())
                .orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        ShowSeat releasedSeat = showSeatRepository.findByShowIdOrderBySeatNoAsc(1).stream()
                .filter(s -> s.getSeatNo().equals("2B")).findFirst().orElseThrow();
        assertThat(releasedSeat.isAvailable()).isTrue();
    }

    @Test
    void gap4CinemaInitiatedCancellationGives100PercentRefundAndSkipsWaitlistAlert() throws Exception {
        // Show #3 is +1h (normally 0% customer refund)
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(2).showId(3).seatNumbers(List.of("1E")).build());
        CheckoutResponse booking = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.EWALLET)
                .paymentDetails("TNG-8888")
                .build());

        CancelBookingRequest cinemaReq = CancelBookingRequest.builder()
                .reason("Hall power outage — cinema cancelled screening")
                .cinemaInitiated(true)
                .build();
        mockMvc.perform(post("/api/v1/module4/bookings/" + booking.getBookingReference() + "/cancel")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(cinemaReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cinemaInitiated").value(true))
                .andExpect(jsonPath("$.refundPercent").value(100))
                .andExpect(jsonPath("$.refundAmount").value(18.00));

        // Cinema-initiated show cancellation must not spam waitlist users that seats
        // opened up
        assertThat(stubM3.getNotifyCalls()).isEqualTo(0);
    }

    @Test
    void rule2NestedOuterTransactionDefersPostCommitSideEffectsUntilOuterCommitAndSurvivesDownstreamFailure() {
        // Simulates a peer module (e.g. M2) invoking M4 inside its own @Transactional
        // method.
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("2E")).build());
        CheckoutResponse booking = bookingService.checkout(CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .build());

        stubM3.reset();
        stubM3.setThrowOnNotify(true);
        TransactionTemplate outerTx = new TransactionTemplate(transactionManager);
        outerTx.executeWithoutResult(status -> {
            bookingService.cancelBooking(booking.getBookingReference(), new CancelBookingRequest("Nested tx cancel"));
            // Must NOT fire before outer transaction commits!
            assertThat(stubM3.getNotifyCalls()).isEqualTo(0);
        });

        // After outer transaction commits, M3 fires in REQUIRES_NEW and its
        // RuntimeException does NOT undo the cancellation!
        assertThat(stubM3.getNotifyCalls()).isEqualTo(1);
        BookingOrder cancelled = bookingOrderRepository.findByBookingReference(booking.getBookingReference())
                .orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(BookingStatus.CANCELLED);

        // Also verify nested outer TX invoking createSeatHold survives a throwing
        // @Transactional M2.calculateDynamicPrice!
        stubM2.reset();
        stubM2.setThrowOnDynamicPrice(true);
        SeatHoldResponse nestedDynamicFallbackHold = outerTx
                .execute(status -> bookingService.createSeatHold(SeatHoldRequest.builder()
                        .userId(1).showId(1).seatNumbers(List.of("2F")).build()));
        assertThat(nestedDynamicFallbackHold).isNotNull();
        assertThat(nestedDynamicFallbackHold.getSeatSubtotal()).isEqualByComparingTo("28.00");
        assertThat(bookingService.getSeatHold(nestedDynamicFallbackHold.getHoldToken()).getStatus())
                .isEqualTo(HoldStatus.ACTIVE);
        bookingService.releaseSeatHold(nestedDynamicFallbackHold.getHoldToken());
    }

    @Test
    void checkoutRejectsActiveHoldWhenM2BlocksSeatOrCancelsShowWithoutChargingOrDeductingPoints() throws Exception {
        // Acquire a valid active hold on seat 1F before M2 blocks the seat / cancels
        // the show
        SeatHoldResponse hold = bookingService.createSeatHold(
                SeatHoldRequest.builder().userId(1).showId(1).seatNumbers(List.of("1F")).build());
        assertThat(hold.getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Simulate M2 blocking the seat or cancelling the show while the hold is still
        // active
        stubM2.blockSeat(1, "1F");
        stubM5.setRedeemDiscount(new BigDecimal("5.00"));
        long existingOrders = bookingOrderRepository.count();

        CheckoutRequest checkoutReq = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(250)
                .build();

        mockMvc.perform(post("/api/v1/module4/checkout")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(checkoutReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SEAT_BLOCKED"));

        // Neither payment confirmation, loyalty point redemption/accrual, nor
        // BookingOrder creation may occur
        assertThat(stubM5.getRedeemCalls()).isEqualTo(0);
        assertThat(stubM5.getAccrueCalls()).isEqualTo(0);
        assertThat(bookingOrderRepository.count()).isEqualTo(existingOrders);
        ShowSeat seat1F = showSeatRepository.findByShowIdOrderBySeatNoAsc(1).stream()
                .filter(s -> s.getSeatNo().equals("1F")).findFirst().orElseThrow();
        assertThat(seat1F.isAvailable()).isTrue();

        bookingService.releaseSeatHold(hold.getHoldToken());
    }

    @TestConfiguration
    static class CrossModuleStubConfig {

        @Bean
        @Primary
        StubMovieDiscoveryService stubMovieDiscoveryService(BookingLifecycleService bookingService) {
            return new StubMovieDiscoveryService(bookingService);
        }

        @Bean
        @Primary
        StubHallOperationsService stubHallOperationsService(BookingOrderRepository bookingOrderRepository,
                BookingLifecycleService bookingService) {
            return new StubHallOperationsService(bookingOrderRepository, bookingService);
        }

        @Bean
        @Primary
        StubNotificationAnalyticsService stubNotificationAnalyticsService(ShowSeatRepository showSeatRepository) {
            return new StubNotificationAnalyticsService(showSeatRepository);
        }

        @Bean
        @Primary
        StubAuthLoyaltyService stubAuthLoyaltyService(BookingOrderRepository bookingOrderRepository) {
            return new StubAuthLoyaltyService(bookingOrderRepository);
        }
    }

    static class StubMovieDiscoveryService implements MovieDiscoveryService {
        private final BookingLifecycleService bookingService;
        private final AtomicReference<Map<String, Object>> eligibility = new AtomicReference<>(
                Map.of("eligible", true, "reason", "Eligible"));
        private final AtomicInteger lastCheckedMovieId = new AtomicInteger(-1);

        StubMovieDiscoveryService(BookingLifecycleService bookingService) {
            this.bookingService = bookingService;
        }

        BookingLifecycleService getBookingService() {
            return bookingService;
        }

        void reset() {
            eligibility.set(Map.of("eligible", true, "reason", "Eligible"));
            lastCheckedMovieId.set(-1);
        }

        void setEligibility(Map<String, Object> result) {
            eligibility.set(result);
        }

        int getLastCheckedMovieId() {
            return lastCheckedMovieId.get();
        }

        @Override
        public List<Map<String, Object>> searchMovies(String genre, String language, Double minRating,
                String releaseStatus) {
            return List.of();
        }

        @Override
        public Map<String, Object> submitVerifiedReview(int userId, int movieId, int rating, String comment) {
            return Map.of();
        }

        @Override
        public List<Map<String, Object>> recommendMovies(int userId, int limit) {
            return List.of();
        }

        @Override
        public Map<String, Object> manageWatchlist(int userId, int movieId, boolean add) {
            return Map.of();
        }

        @Override
        public Map<String, Object> checkAgeEligibility(int userId, int movieId) {
            lastCheckedMovieId.set(movieId);
            return eligibility.get();
        }
    }

    static class StubHallOperationsService implements HallOperationsService {
        private final BookingOrderRepository bookingOrderRepository;
        private final BookingLifecycleService bookingService;
        private final Set<String> blockedKeys = ConcurrentHashMap.newKeySet();
        private final Map<String, Optional<BigDecimal>> dynamicPrices = new ConcurrentHashMap<>();
        private final AtomicBoolean throwOnDynamicPrice = new AtomicBoolean(false);
        private final AtomicBoolean readShowsOnDynamicPrice = new AtomicBoolean(false);

        StubHallOperationsService(BookingOrderRepository bookingOrderRepository,
                BookingLifecycleService bookingService) {
            this.bookingOrderRepository = bookingOrderRepository;
            this.bookingService = bookingService;
        }

        void reset() {
            blockedKeys.clear();
            dynamicPrices.clear();
            throwOnDynamicPrice.set(false);
            readShowsOnDynamicPrice.set(false);
        }

        void blockSeat(int showId, String seatNo) {
            blockedKeys.add(showId + ":" + seatNo);
        }

        void setDynamicPrice(int showId, String seatNo, BigDecimal price) {
            dynamicPrices.put(showId + ":" + seatNo, Optional.ofNullable(price));
        }

        void setThrowOnDynamicPrice(boolean shouldThrow) {
            throwOnDynamicPrice.set(shouldThrow);
        }

        void setReadShowsOnDynamicPrice(boolean shouldRead) {
            readShowsOnDynamicPrice.set(shouldRead);
        }

        @Override
        public boolean hasSchedulingConflict(int theaterId, LocalDateTime startTime, int durationMinutes,
                int bufferMinutes) {
            return false;
        }

        @Override
        public Map<String, Object> updateSeatBlockStatus(int showId, List<String> seatNos, String blockReason,
                boolean blocked) {
            for (String seat : seatNos) {
                if (blocked)
                    blockedKeys.add(showId + ":" + seat);
                else
                    blockedKeys.remove(showId + ":" + seat);
            }
            return Map.of("showId", showId, "blocked", blocked);
        }

        @Override
        public boolean isSeatBlocked(int showId, String seatNo) {
            return blockedKeys.contains(showId + ":" + seatNo);
        }

        @Override
        @Transactional
        public BigDecimal calculateDynamicPrice(int showId, String seatNo, LocalDateTime bookingTime) {
            if (readShowsOnDynamicPrice.get()) {
                bookingService.listShows();
            }
            if (throwOnDynamicPrice.get()) {
                throw new RuntimeException("Simulated @Transactional dynamic pricing engine error");
            }
            Optional<BigDecimal> configured = dynamicPrices.get(showId + ":" + seatNo);
            return configured != null ? configured.orElse(null) : null;
        }

        @Override
        public List<String> detectAffectedBookings(int showId) {
            return bookingOrderRepository.findAllByOrderByCreatedAtDesc().stream()
                    .filter(o -> Objects.equals(o.getShowId(), showId) && o.getStatus() == BookingStatus.CONFIRMED)
                    .map(BookingOrder::getBookingReference)
                    .toList();
        }

        @Override
        public double calculateHallOccupancyRate(int showId) {
            return 0.0;
        }
    }

    static class StubNotificationAnalyticsService implements NotificationAnalyticsService {
        private final ShowSeatRepository showSeatRepository;
        private final AtomicInteger notifyCalls = new AtomicInteger(0);
        private final AtomicInteger lastNotifiedShowId = new AtomicInteger(-1);
        private final AtomicInteger lastReleasedSeatCount = new AtomicInteger(-1);
        private final AtomicBoolean throwOnNotify = new AtomicBoolean(false);
        private final AtomicBoolean seatAlreadyReleasedDuringNotify = new AtomicBoolean(false);

        StubNotificationAnalyticsService(ShowSeatRepository showSeatRepository) {
            this.showSeatRepository = showSeatRepository;
        }

        void reset() {
            notifyCalls.set(0);
            lastNotifiedShowId.set(-1);
            lastReleasedSeatCount.set(-1);
            throwOnNotify.set(false);
            seatAlreadyReleasedDuringNotify.set(false);
        }

        void setThrowOnNotify(boolean shouldThrow) {
            throwOnNotify.set(shouldThrow);
        }

        int getNotifyCalls() {
            return notifyCalls.get();
        }

        int getLastNotifiedShowId() {
            return lastNotifiedShowId.get();
        }

        int getLastReleasedSeatCount() {
            return lastReleasedSeatCount.get();
        }

        boolean isSeatAlreadyReleasedDuringNotify() {
            return seatAlreadyReleasedDuringNotify.get();
        }

        @Override
        public Map<String, Object> dispatchSimulatedNotification(int userId, String channel, String eventType,
                String message) {
            return Map.of("dispatched", true);
        }

        @Override
        public Map<String, Object> joinWaitlist(int userId, int showId) {
            return Map.of("userId", userId, "showId", showId, "status", "WAITLISTED");
        }

        @Override
        @Transactional
        public List<Map<String, Object>> notifyWaitlistOnSeatRelease(int showId, int releasedSeatCount) {
            notifyCalls.incrementAndGet();
            lastNotifiedShowId.set(showId);
            lastReleasedSeatCount.set(releasedSeatCount);
            boolean seatReleased = showSeatRepository.findByShowIdOrderBySeatNoAsc(showId).stream()
                    .filter(s -> s.getSeatNo().equals("2B"))
                    .findFirst()
                    .map(ShowSeat::isAvailable)
                    .orElse(false);
            seatAlreadyReleasedDuringNotify.set(seatReleased);
            if (throwOnNotify.get()) {
                throw new RuntimeException("Simulated @Transactional M3 waitlist notification failure");
            }
            return List.of(Map.of("showId", showId, "releasedSeatCount", releasedSeatCount));
        }

        @Override
        public boolean checkStaffRoleOptional(int userId, String role) {
            return true;
        }

        @Override
        public Map<String, Object> getBoxOfficeAnalytics(LocalDate fromDate, LocalDate toDate, Integer movieId,
                Integer theaterId) {
            return Map.of();
        }

        @Override
        public Map<String, Object> getDemandAndCancellationTrends(LocalDate fromDate, LocalDate toDate) {
            return Map.of();
        }

        @Override
        public byte[] exportBoxOfficeReport(String format, LocalDate fromDate, LocalDate toDate) {
            return new byte[0];
        }
    }

    static class StubAuthLoyaltyService implements AuthLoyaltyService {
        private final BookingOrderRepository bookingOrderRepository;
        private final AtomicInteger redeemCalls = new AtomicInteger(0);
        private final AtomicInteger accrueCalls = new AtomicInteger(0);
        private final AtomicInteger lastRedeemedPoints = new AtomicInteger(0);
        private final AtomicReference<BigDecimal> redeemDiscount = new AtomicReference<>(BigDecimal.ZERO);
        private final AtomicReference<BigDecimal> lastAccruedAmount = new AtomicReference<>(BigDecimal.ZERO);
        private final AtomicBoolean throwOnRedeem = new AtomicBoolean(false);
        private final AtomicBoolean throwCustomRuntimeOnRedeem = new AtomicBoolean(false);
        private final AtomicBoolean throwOnAccrue = new AtomicBoolean(false);
        private final AtomicBoolean orderVisibleDuringAccrual = new AtomicBoolean(false);
        private final List<String> auditLog = new CopyOnWriteArrayList<>();

        StubAuthLoyaltyService(BookingOrderRepository bookingOrderRepository) {
            this.bookingOrderRepository = bookingOrderRepository;
        }

        void reset() {
            redeemCalls.set(0);
            accrueCalls.set(0);
            lastRedeemedPoints.set(0);
            redeemDiscount.set(BigDecimal.ZERO);
            lastAccruedAmount.set(BigDecimal.ZERO);
            throwOnRedeem.set(false);
            throwCustomRuntimeOnRedeem.set(false);
            throwOnAccrue.set(false);
            orderVisibleDuringAccrual.set(false);
            auditLog.clear();
        }

        void setRedeemDiscount(BigDecimal discount) {
            redeemDiscount.set(discount);
        }

        void setThrowOnRedeem(boolean shouldThrow) {
            throwOnRedeem.set(shouldThrow);
        }

        void setThrowCustomRuntimeOnRedeem(boolean shouldThrow) {
            throwCustomRuntimeOnRedeem.set(shouldThrow);
        }

        void setThrowOnAccrue(boolean shouldThrow) {
            throwOnAccrue.set(shouldThrow);
        }

        int getRedeemCalls() {
            return redeemCalls.get();
        }

        int getAccrueCalls() {
            return accrueCalls.get();
        }

        int getLastRedeemedPoints() {
            return lastRedeemedPoints.get();
        }

        BigDecimal getLastAccruedAmount() {
            return lastAccruedAmount.get();
        }

        boolean isOrderVisibleDuringAccrual() {
            return orderVisibleDuringAccrual.get();
        }

        @Override
        public Map<String, Object> authenticateAndIssueToken(String email, String rawPassword) {
            return Map.of();
        }

        @Override
        public boolean hasRole(int userId, String requiredRole) {
            return true;
        }

        @Override
        @Transactional
        public Map<String, Object> accrueLoyaltyPoints(int userId, BigDecimal amountPaid) {
            accrueCalls.incrementAndGet();
            lastAccruedAmount.set(amountPaid);
            boolean visible = bookingOrderRepository.findAllByOrderByCreatedAtDesc().stream()
                    .anyMatch(o -> Objects.equals(o.getUserId(), userId)
                            && o.getStatus() == BookingStatus.CONFIRMED
                            && o.getTotalPaid().compareTo(amountPaid) == 0);
            orderVisibleDuringAccrual.set(visible);
            if (throwOnAccrue.get()) {
                throw new RuntimeException("Simulated @Transactional M5 loyalty accrual failure");
            }
            return Map.of("userId", userId, "pointsEarned", amountPaid.intValue());
        }

        @Override
        @Transactional
        public BigDecimal redeemPointsForDiscount(int userId, int pointsToRedeem) {
            redeemCalls.incrementAndGet();
            lastRedeemedPoints.set(pointsToRedeem);
            if (throwOnRedeem.get()) {
                throw new IllegalArgumentException("Insufficient loyalty points balance");
            }
            if (throwCustomRuntimeOnRedeem.get()) {
                throw new CustomLoyaltyPointsException("Custom M5 insufficient points error");
            }
            return redeemDiscount.get();
        }

        static class CustomLoyaltyPointsException extends RuntimeException {
            CustomLoyaltyPointsException(String message) {
                super(message);
            }
        }

        @Override
        public List<Map<String, Object>> setAccountActiveAndGetAudit(int userId, boolean active, String reason) {
            auditLog.add(userId + ":" + active + ":" + reason);
            return List.of();
        }
    }
}
