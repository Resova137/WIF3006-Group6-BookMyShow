package com.example.bookmyshow;

import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.module4.dto.CheckoutRequest;
import com.example.bookmyshow.module4.dto.SeatHoldRequest;
import com.example.bookmyshow.module4.dto.SeatHoldResponse;
import com.example.bookmyshow.module4.enums.DiscountType;
import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.model.PromoCode;
import com.example.bookmyshow.module4.repository.PromoCodeRepository;
import com.example.bookmyshow.module4.repository.ShowSeatRepository;
import com.example.bookmyshow.module4.service.BookingLifecycleService;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.enums.LoyaltyTransactionType;
import com.example.bookmyshow.module5.model.LoyaltyAccount;
import com.example.bookmyshow.module5.repository.AuditLogRepository;
import com.example.bookmyshow.module5.repository.LoyaltyAccountRepository;
import com.example.bookmyshow.module5.repository.LoyaltyTransactionRepository;
import com.example.bookmyshow.module5.service.LoyaltyService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Live cross-module integration tests pairing the real Module 4 (BookingLifecycleServiceImpl)
 * and real Module 5 (AuthLoyaltyServiceImpl / LoyaltyService / AuditLogService) beans on an isolated H2 database:
 * - Over-sized loyalty redemption rolls back M5 balance, REDEEM ledger row, POINTS_REDEEMED audit row,
 *   and promo usage atomically while keeping the Module 4 seat hold ACTIVE for retry.
 * - Exact-match loyalty redemption (discount == payable) succeeds with totalPaid = RM 0.00.
 * - Declined simulated payment never calls M5 redemption or accrual, while approved retry redeems & accrues.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:bmsdb_m4m5_live;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "bms.hall.dynamic-pricing-enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class Module4Module5LiveIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BookingLifecycleService bookingService;

    @Autowired
    private ShowSeatRepository showSeatRepository;

    @Autowired
    private PromoCodeRepository promoCodeRepository;

    @Autowired
    private LoyaltyService loyaltyService;

    @Autowired
    private LoyaltyAccountRepository loyaltyAccountRepository;

    @Autowired
    private LoyaltyTransactionRepository loyaltyTransactionRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void overSizedRedemptionRollsBackModule5LedgerAndAuditThenExactMatchSucceeds() throws Exception {
        int userId = registerCustomer("overredeem");
        setBalance(userId, 5000);

        // Show 3 seat 1A is Classic RM 18.00; 2000 points = RM 20.00 > RM 18.00
        SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(userId).showId(3).seatNumbers(List.of("1A")).build());

        CheckoutRequest overSized = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(2000)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(overSized)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));

        // Spring transaction rollback must undo M5 balance deduction, REDEEM ledger row, and POINTS_REDEEMED audit row
        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(5000);
        assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId)).isEmpty();
        assertThat(auditLogRepository.findByTargetUserIdOrderByCreatedAtDescIdDesc(userId))
                .noneMatch(log -> log.getAction() == AuditAction.POINTS_REDEEMED || log.getAction() == AuditAction.POINTS_ACCRUED);
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);
        ShowSeat seat1A = showSeatRepository.findByShowIdOrderBySeatNoAsc(3).stream()
                .filter(s -> s.getSeatNo().equals("1A")).findFirst().orElseThrow();
        assertThat(seat1A.isAvailable()).isTrue();

        // Retrying the SAME hold with exact-match 1800 points (RM 18.00) succeeds with totalPaid = RM 0.00
        CheckoutRequest exactMatch = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(1800)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(exactMatch)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pointsRedeemed").value(1800))
                .andExpect(jsonPath("$.loyaltyDiscountAmount").value(18.00))
                .andExpect(jsonPath("$.totalPaid").value(0.00));

        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(3200);
        assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId))
                .filteredOn(t -> t.getType() == LoyaltyTransactionType.REDEEM)
                .hasSize(1);
        assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId))
                .filteredOn(t -> t.getType() == LoyaltyTransactionType.EARN)
                .hasSize(1);
    }

    @Test
    void promoPlusLoyaltyOverRedemptionRollsBackPromoUsageAndPointsThenValidRetrySucceeds() throws Exception {
        int userId = registerCustomer("promoover");
        setBalance(userId, 5000);

        PromoCode welcome = promoCodeRepository.findByCodeIgnoreCase("WELCOME10").orElseThrow();
        int usedBefore = welcome.getUsedCount();

        // Show 3 seat 2B is Premium RM 28.00; WELCOME10 (-10% = -RM 2.80, min RM 20) leaves RM 25.20 payable
        SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(userId).showId(3).seatNumbers(List.of("2B")).build());

        // 2600 points = RM 26.00 > RM 25.20 after-promo payable -> 400 LOYALTY_DISCOUNT_EXCEEDS_PAYABLE
        CheckoutRequest overAfterPromo = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.FPX)
                .paymentDetails("FPX-MBB-1234")
                .promoCode("WELCOME10")
                .pointsToRedeem(2600)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(overAfterPromo)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));

        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(5000);
        assertThat(promoCodeRepository.findByCodeIgnoreCase("WELCOME10").orElseThrow().getUsedCount()).isEqualTo(usedBefore);
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Retry with 2500 points (RM 25.00 <= RM 25.20) -> succeeds with RM 0.20 payable
        CheckoutRequest validRetry = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.FPX)
                .paymentDetails("FPX-MBB-1234")
                .promoCode("WELCOME10")
                .pointsToRedeem(2500)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRetry)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pointsRedeemed").value(2500))
                .andExpect(jsonPath("$.loyaltyDiscountAmount").value(25.00))
                .andExpect(jsonPath("$.totalPaid").value(0.20));

        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(2500);
        assertThat(promoCodeRepository.findByCodeIgnoreCase("WELCOME10").orElseThrow().getUsedCount()).isEqualTo(usedBefore + 1);
    }

    @Test
    void declinedSandboxPaymentNeverDeductsLiveModule5PointsAndApprovedRetryRedeemsAndAccrues() throws Exception {
        int userId = registerCustomer("decline");
        setBalance(userId, 1000);

        // Show 3 seat 2A is Premium RM 28.00
        SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                .userId(userId).showId(3).seatNumbers(List.of("2A")).build());

        // Declined card ending 0000 with 500 points -> 402 SIMULATED_PAYMENT_DECLINED, zero M5 deduction
        CheckoutRequest declined = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-0000")
                .pointsToRedeem(500)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(declined)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.errorCode").value("SIMULATED_PAYMENT_DECLINED"));

        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(1000);
        assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId)).isEmpty();
        assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

        // Approved retry with 500 points (RM 5.00 discount -> RM 23.00 paid -> +23 pts accrued post-commit -> balance 523)
        CheckoutRequest approved = CheckoutRequest.builder()
                .holdToken(hold.getHoldToken())
                .paymentMethod(PaymentMethod.CARD)
                .paymentDetails("VISA-4242")
                .pointsToRedeem(500)
                .build();
        mockMvc.perform(post("/api/v1/module4/checkout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approved)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pointsRedeemed").value(500))
                .andExpect(jsonPath("$.loyaltyDiscountAmount").value(5.00))
                .andExpect(jsonPath("$.totalPaid").value(23.00));

        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(523);
        assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getLifetimePoints()).isEqualTo(23);
    }

    @Test
    void hundredPercentPromoRejectsLoyaltyRedemptionWithoutTouchingModule5ThenZeroPointRetrySucceeds() throws Exception {
        int userId = registerCustomer("free100");
        setBalance(userId, 5000);

        PromoCode free100 = promoCodeRepository.save(PromoCode.builder()
                .code("FREE100_LIVE")
                .description("100% live test promo")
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
            // Show 3 seat 1B is Classic RM 18.00; FREE100_LIVE brings afterPromo to RM 0.00
            SeatHoldResponse hold = bookingService.createSeatHold(SeatHoldRequest.builder()
                    .userId(userId).showId(3).seatNumbers(List.of("1B")).build());

            CheckoutRequest withPoints = CheckoutRequest.builder()
                    .holdToken(hold.getHoldToken())
                    .paymentMethod(PaymentMethod.EWALLET)
                    .paymentDetails("TNG-8888")
                    .promoCode("FREE100_LIVE")
                    .pointsToRedeem(100)
                    .build();
            mockMvc.perform(post("/api/v1/module4/checkout")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(withPoints)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE"));

            assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(5000);
            assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId)).isEmpty();
            assertThat(auditLogRepository.findByTargetUserIdOrderByCreatedAtDescIdDesc(userId))
                    .noneMatch(log -> log.getAction() == AuditAction.POINTS_REDEEMED || log.getAction() == AuditAction.POINTS_ACCRUED);
            assertThat(promoCodeRepository.findByCodeIgnoreCase("FREE100_LIVE").orElseThrow().getUsedCount()).isEqualTo(0);
            assertThat(bookingService.getSeatHold(hold.getHoldToken()).getStatus()).isEqualTo(HoldStatus.ACTIVE);

            // Retrying the same hold with pointsToRedeem=0 succeeds cleanly with RM 0.00 paid and 0-pt EARN record
            CheckoutRequest zeroPoints = CheckoutRequest.builder()
                    .holdToken(hold.getHoldToken())
                    .paymentMethod(PaymentMethod.EWALLET)
                    .paymentDetails("TNG-8888")
                    .promoCode("FREE100_LIVE")
                    .pointsToRedeem(0)
                    .build();
            mockMvc.perform(post("/api/v1/module4/checkout")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(zeroPoints)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.pointsRedeemed").value(0))
                    .andExpect(jsonPath("$.loyaltyDiscountAmount").value(0.00))
                    .andExpect(jsonPath("$.discountAmount").value(18.00))
                    .andExpect(jsonPath("$.totalPaid").value(0.00));

            assertThat(loyaltyAccountRepository.findByUserId(userId).orElseThrow().getPointsBalance()).isEqualTo(5000);
            assertThat(promoCodeRepository.findByCodeIgnoreCase("FREE100_LIVE").orElseThrow().getUsedCount()).isEqualTo(1);
            assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId))
                    .filteredOn(t -> t.getType() == LoyaltyTransactionType.REDEEM)
                    .isEmpty();
            assertThat(loyaltyTransactionRepository.findByUserIdOrderByCreatedAtDescIdDesc(userId))
                    .filteredOn(t -> t.getType() == LoyaltyTransactionType.EARN)
                    .hasSize(1);
        } finally {
            promoCodeRepository.deleteById(free100.getId());
        }
    }

    private int registerCustomer(String prefix) throws Exception {
        String email = prefix + "-" + UUID.randomUUID() + "@m4m5live.test";
        String body = mockMvc.perform(post("/api/v1/module5/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Live Customer " + prefix,
                                "email", email,
                                "password", "Customer123",
                                "age", 25))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(body);
        return json.get("userId").asInt();
    }

    private void setBalance(int userId, int points) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            LoyaltyAccount account = loyaltyService.openAccountIfAbsent(userId);
            account.setPointsBalance(points);
            loyaltyAccountRepository.save(account);
        });
    }
}
