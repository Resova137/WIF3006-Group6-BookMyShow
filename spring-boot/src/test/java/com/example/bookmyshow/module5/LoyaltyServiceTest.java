package com.example.bookmyshow.module5;

import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.repository.BookingOrderRepository;
import com.example.bookmyshow.module5.config.LoyaltyPolicyProperties;
import com.example.bookmyshow.module5.dto.AccrualRequest;
import com.example.bookmyshow.module5.dto.RedemptionRequest;
import com.example.bookmyshow.module5.dto.RedemptionResponse;
import com.example.bookmyshow.module5.enums.*;
import com.example.bookmyshow.module5.exception.AccountDeactivatedException;
import com.example.bookmyshow.module5.exception.DuplicateResourceException;
import com.example.bookmyshow.module5.exception.LoyaltyValidationException;
import com.example.bookmyshow.module5.model.LoyaltyAccount;
import com.example.bookmyshow.module5.model.LoyaltyTransaction;
import com.example.bookmyshow.module5.model.UserAccount;
import com.example.bookmyshow.module5.repository.LoyaltyAccountRepository;
import com.example.bookmyshow.module5.repository.LoyaltyTransactionRepository;
import com.example.bookmyshow.module5.repository.UserAccountRepository;
import com.example.bookmyshow.module5.service.LoyaltyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Unit tests for M5.3 accrual, duplicate prevention and tier upgrades, and M5.4 redemption. */
class LoyaltyServiceTest {

    private static final int USER_ID = 3;

    private LoyaltyAccountRepository loyaltyAccountRepository;
    private LoyaltyTransactionRepository loyaltyTransactionRepository;
    private UserAccountRepository userAccountRepository;
    private BookingOrderRepository bookingOrderRepository;
    private FixedObjectProvider<BookingOrderRepository> bookingProvider;
    private RecordingAuditLog audit;
    private LoyaltyService service;
    private LoyaltyAccount account;
    private final Set<String> usedReferences = new HashSet<>();
    private final List<BookingOrder> bookings = new ArrayList<>();

    @BeforeEach
    void setUp() {
        loyaltyAccountRepository = mock(LoyaltyAccountRepository.class);
        loyaltyTransactionRepository = mock(LoyaltyTransactionRepository.class);
        userAccountRepository = mock(UserAccountRepository.class);
        bookingOrderRepository = mock(BookingOrderRepository.class);


        UserRepository userRepository = mock(UserRepository.class);

        bookingProvider = new FixedObjectProvider<>(bookingOrderRepository);
        when(userRepository.existsById(USER_ID)).thenReturn(true);

        account = LoyaltyAccount.builder().id(1L).userId(USER_ID).pointsBalance(0).lifetimePoints(0)
                .tier(MembershipTier.BRONZE).build();
        when(loyaltyAccountRepository.findByUserId(USER_ID)).thenAnswer(inv -> Optional.of(account));
        when(loyaltyAccountRepository.findByUserIdForUpdate(USER_ID)).thenAnswer(inv -> Optional.of(account));
        when(loyaltyAccountRepository.save(any(LoyaltyAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(loyaltyTransactionRepository.existsByReference(anyString()))
                .thenAnswer(inv -> usedReferences.contains(inv.<String>getArgument(0)));
        when(loyaltyTransactionRepository.save(any(LoyaltyTransaction.class))).thenAnswer(inv -> {
            LoyaltyTransaction tx = inv.getArgument(0);
            usedReferences.add(tx.getReference());
            return tx;
        });
        // In-memory equivalent of the JPQL query (the real query is exercised by Module5ApiIntegrationTest).
        when(loyaltyTransactionRepository.findUnaccruedBookingReferences(anyInt(), any(), any(), any()))
                .thenAnswer(inv -> bookings.stream()
                        .filter(b -> b.getUserId().equals(inv.getArgument(0)))
                        .filter(b -> b.getStatus() == inv.getArgument(1))
                        .filter(b -> b.getTotalPaid().compareTo(inv.getArgument(2)) == 0)
                        .filter(b -> !usedReferences.contains(b.getBookingReference()))
                        .map(BookingOrder::getBookingReference)
                        .limit(1)
                        .toList());
        when(bookingOrderRepository.findByBookingReference(anyString())).thenAnswer(inv ->
                bookings.stream().filter(b -> b.getBookingReference().equals(inv.getArgument(0))).findFirst());

        Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneId.of("UTC"));
        audit = new RecordingAuditLog(clock);
        service = new LoyaltyService(loyaltyAccountRepository, loyaltyTransactionRepository, userAccountRepository,
                userRepository, bookingProvider, audit.service, new LoyaltyPolicyProperties(), clock);
    }

    private BookingOrder booking(String ref, String totalPaid, BookingStatus status) {
        BookingOrder order = BookingOrder.builder().bookingReference(ref).userId(USER_ID)
                .totalPaid(new BigDecimal(totalPaid)).status(status)
                .createdAt(LocalDateTime.of(2026, 12, 1, 9, bookings.size())).build();
        bookings.add(0, order); // newest first, like the repository query's ordering
        return order;
    }

    @Test
    void accrual_onConfirmedBooking_earnsFlooredPointsAndRecordsLedgerEntry() {
        booking("BMS-A", "38.90", BookingStatus.CONFIRMED);

        LoyaltyService.AccrualResult result = service.accrueForCheckout(USER_ID, new BigDecimal("38.90"));

        assertThat(result.pointsEarned()).isEqualTo(38);
        assertThat(result.bookingReference()).isEqualTo("BMS-A");
        assertThat(account.getPointsBalance()).isEqualTo(38);
        ArgumentCaptor<LoyaltyTransaction> tx = ArgumentCaptor.forClass(LoyaltyTransaction.class);
        verify(loyaltyTransactionRepository).save(tx.capture());
        assertThat(tx.getValue().getType()).isEqualTo(LoyaltyTransactionType.EARN);
        assertThat(tx.getValue().getSource()).isEqualTo(LoyaltyTransactionSource.MODULE4_CHECKOUT);
        assertThat(tx.getValue().getBalanceAfter()).isEqualTo(38);
        assertThat(audit.hasActionContaining(USER_ID, AuditAction.POINTS_ACCRUED, "BMS-A")).isTrue();
    }

    @Test
    void accrual_isNeverRepeatedForTheSameBooking() {
        booking("BMS-A", "50.00", BookingStatus.CONFIRMED);
        service.accrueForCheckout(USER_ID, new BigDecimal("50.00"));

        assertThatThrownBy(() -> service.accrueForCheckout(USER_ID, new BigDecimal("50.00")))
                .isInstanceOf(LoyaltyValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "NO_ELIGIBLE_BOOKING");
        assertThatThrownBy(() -> service.accrueForBooking(new AccrualRequest(USER_ID, "BMS-A"), 1))
                .isInstanceOf(DuplicateResourceException.class)
                .hasFieldOrPropertyWithValue("errorCode", "POINTS_ALREADY_ACCRUED");
        assertThat(account.getPointsBalance()).isEqualTo(50);
    }

    @Test
    void accrual_twoBookingsWithSameAmount_eachEarnOnce() {
        booking("BMS-OLD", "28.00", BookingStatus.CONFIRMED);
        booking("BMS-NEW", "28.00", BookingStatus.CONFIRMED);

        assertThat(service.accrueForCheckout(USER_ID, new BigDecimal("28.00")).bookingReference()).isEqualTo("BMS-NEW");
        assertThat(service.accrueForCheckout(USER_ID, new BigDecimal("28.00")).bookingReference()).isEqualTo("BMS-OLD");
        assertThat(account.getPointsBalance()).isEqualTo(56);
    }

    @Test
    void accrual_isRefusedForCancelledOrUnknownBookings() {
        booking("BMS-C", "40.00", BookingStatus.CANCELLED);

        assertThatThrownBy(() -> service.accrueForCheckout(USER_ID, new BigDecimal("40.00")))
                .hasFieldOrPropertyWithValue("errorCode", "NO_ELIGIBLE_BOOKING");
        assertThatThrownBy(() -> service.accrueForBooking(new AccrualRequest(USER_ID, "BMS-C"), 1))
                .hasFieldOrPropertyWithValue("errorCode", "BOOKING_NOT_CONFIRMED");
        assertThatThrownBy(() -> service.accrueForBooking(new AccrualRequest(USER_ID, "BMS-NONE"), 1))
                .hasFieldOrPropertyWithValue("errorCode", "BOOKING_NOT_FOUND");
        assertThatThrownBy(() -> service.accrueForCheckout(USER_ID, new BigDecimal("-1")))
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_AMOUNT");
        verify(loyaltyTransactionRepository, never()).save(any());
    }

    @Test
    void staffAccrual_rejectsBookingOfAnotherUser() {
        BookingOrder other = booking("BMS-X", "30.00", BookingStatus.CONFIRMED);
        other.setUserId(99);

        assertThatThrownBy(() -> service.accrueForBooking(new AccrualRequest(USER_ID, "BMS-X"), 1))
                .hasFieldOrPropertyWithValue("errorCode", "BOOKING_USER_MISMATCH");
    }

    @Test
    void accrual_withoutModule4_failsSafely() {
        bookingProvider.set(null);

        assertThatThrownBy(() -> service.accrueForCheckout(USER_ID, new BigDecimal("10.00")))
                .hasFieldOrPropertyWithValue("errorCode", "BOOKING_VERIFICATION_UNAVAILABLE");
    }

    @Test
    void accrual_forDeactivatedAccount_isRefused() {
        booking("BMS-D", "10.00", BookingStatus.CONFIRMED);
        when(userAccountRepository.findById(USER_ID))
                .thenReturn(Optional.of(UserAccount.builder().userId(USER_ID).active(false).role(Role.CUSTOMER).build()));

        assertThatThrownBy(() -> service.accrueForCheckout(USER_ID, new BigDecimal("10.00")))
                .isInstanceOf(AccountDeactivatedException.class);
    }

    @Test
    void tier_upgradesBronzeToSilverToGold_andRedemptionNeverDowngrades() {
        booking("BMS-1", "499.99", BookingStatus.CONFIRMED);
        assertThat(service.accrueForCheckout(USER_ID, new BigDecimal("499.99")).tier()).isEqualTo(MembershipTier.BRONZE);

        booking("BMS-2", "1.00", BookingStatus.CONFIRMED);
        LoyaltyService.AccrualResult silver = service.accrueForCheckout(USER_ID, new BigDecimal("1.00"));
        assertThat(silver.tier()).isEqualTo(MembershipTier.SILVER);
        assertThat(silver.tierUpgraded()).isTrue();
        assertThat(silver.previousTier()).isEqualTo(MembershipTier.BRONZE);

        booking("BMS-3", "1500.00", BookingStatus.CONFIRMED);
        assertThat(service.accrueForCheckout(USER_ID, new BigDecimal("1500.00")).tier()).isEqualTo(MembershipTier.GOLD);

        service.redeemForCheckout(USER_ID, 1900);
        assertThat(account.getPointsBalance()).isEqualTo(100);
        assertThat(account.getTier()).isEqualTo(MembershipTier.GOLD);
    }

    @Test
    void redemption_deductsPointsAndReturnsDiscount() {
        account.setPointsBalance(450);

        RedemptionResponse response = service.redeemForCustomer(USER_ID, new RedemptionRequest(300, "req-0001-abc"));

        assertThat(response.getDiscountAmount()).isEqualByComparingTo("3.00");
        assertThat(response.getRemainingBalance()).isEqualTo(150);
        ArgumentCaptor<LoyaltyTransaction> tx = ArgumentCaptor.forClass(LoyaltyTransaction.class);
        verify(loyaltyTransactionRepository).save(tx.capture());
        assertThat(tx.getValue().getType()).isEqualTo(LoyaltyTransactionType.REDEEM);
        assertThat(tx.getValue().getDiscountAmount()).isEqualByComparingTo("3.00");
        assertThat(audit.has(USER_ID, USER_ID, AuditAction.POINTS_REDEEMED, null)).isTrue();
    }

    @Test
    void redemption_withInsufficientPoints_isRejectedAndDeductsNothing() {
        account.setPointsBalance(150);

        assertThatThrownBy(() -> service.redeemForCheckout(USER_ID, 200))
                .isInstanceOf(LoyaltyValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INSUFFICIENT_POINTS");
        assertThat(account.getPointsBalance()).isEqualTo(150);
        verify(loyaltyTransactionRepository, never()).save(any());
    }

    @Test
    void redemption_rejectsInvalidAmountsAndDuplicateRequests() {
        account.setPointsBalance(1000);

        assertThatThrownBy(() -> service.redeemForCheckout(USER_ID, 50))
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_REDEMPTION_POINTS");
        assertThatThrownBy(() -> service.redeemForCheckout(USER_ID, 150))
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_REDEMPTION_POINTS");

        service.redeemForCustomer(USER_ID, new RedemptionRequest(100, "same-request-1"));
        assertThatThrownBy(() -> service.redeemForCustomer(USER_ID, new RedemptionRequest(100, "same-request-1")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasFieldOrPropertyWithValue("errorCode", "DUPLICATE_REDEMPTION");
        assertThat(account.getPointsBalance()).isEqualTo(900);
    }

    @Test
    void redemption_forDeactivatedAccount_isRefusedAndDeductsNothing() {
        account.setPointsBalance(500);
        when(userAccountRepository.findById(USER_ID))
                .thenReturn(Optional.of(UserAccount.builder().userId(USER_ID).active(false).role(Role.CUSTOMER).build()));

        assertThatThrownBy(() -> service.redeemForCheckout(USER_ID, 100))
                .isInstanceOf(AccountDeactivatedException.class);
        assertThat(account.getPointsBalance()).isEqualTo(500);
        verify(loyaltyTransactionRepository, never()).save(any());
    }

    @Test
    void accrual_onFullyDiscountedBooking_recordsZeroPointsSoItIsNeverMatchedAgain() {
        booking("BMS-FREE", "0.00", BookingStatus.CONFIRMED);

        assertThat(service.accrueForCheckout(USER_ID, BigDecimal.ZERO).pointsEarned()).isZero();
        assertThat(usedReferences).contains("BMS-FREE");
        assertThatThrownBy(() -> service.accrueForCheckout(USER_ID, BigDecimal.ZERO))
                .hasFieldOrPropertyWithValue("errorCode", "NO_ELIGIBLE_BOOKING");
        assertThat(account.getPointsBalance()).isZero();
    }

    @Test
    void policy_rejectsInconsistentThresholds() {
        LoyaltyPolicyProperties bad = new LoyaltyPolicyProperties();
        bad.setGoldThreshold(100);
        bad.setSilverThreshold(500);

        assertThatThrownBy(bad::validate).isInstanceOf(IllegalStateException.class);
    }
}
