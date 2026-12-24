package com.example.bookmyshow.module4.service;

import com.example.bookmyshow.Models.Show;
import com.example.bookmyshow.Models.ShowSeat;
import com.example.bookmyshow.Models.Ticket;
import com.example.bookmyshow.Models.User;
import com.example.bookmyshow.Repository.ShowRepository;
import com.example.bookmyshow.Repository.TicketRepository;
import com.example.bookmyshow.Repository.UserRepository;
import com.example.bookmyshow.module1.api.MovieDiscoveryService;
import com.example.bookmyshow.module2.api.HallOperationsService;
import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module4.config.BookingPolicyProperties;
import com.example.bookmyshow.module4.dto.*;
import com.example.bookmyshow.module4.enums.*;
import com.example.bookmyshow.module4.exception.BookingConflictException;
import com.example.bookmyshow.module4.exception.BusinessValidationException;
import com.example.bookmyshow.module4.exception.ResourceNotFoundException;
import com.example.bookmyshow.module4.exception.ServiceUnavailableException;
import com.example.bookmyshow.module4.exception.SimulatedPaymentDeclinedException;
import com.example.bookmyshow.module4.model.BookingOrder;
import com.example.bookmyshow.module4.model.ConcessionItem;
import com.example.bookmyshow.module4.model.PromoCode;
import com.example.bookmyshow.module4.model.SeatHold;
import com.example.bookmyshow.module4.repository.*;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class BookingLifecycleServiceImpl implements BookingLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(BookingLifecycleServiceImpl.class);
    private static final String SANDBOX_NOTICE = "[SIMULATED / SANDBOX] No real financial transaction occurred.";
    private static final DateTimeFormatter REF_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ShowRepository showRepository;
    private final UserRepository userRepository;
    private final TicketRepository ticketRepository;
    private final ShowSeatRepository showSeatRepository;
    private final SeatHoldRepository seatHoldRepository;
    private final PromoCodeRepository promoCodeRepository;
    private final ConcessionItemRepository concessionItemRepository;
    private final BookingOrderRepository bookingOrderRepository;
    private final QrCodeGenerator qrCodeGenerator;
    private final BookingPolicyProperties policy;
    private final Clock clock;
    private final ObjectProvider<MovieDiscoveryService> movieDiscoveryProvider;
    private final ObjectProvider<HallOperationsService> hallOperationsProvider;
    private final ObjectProvider<NotificationAnalyticsService> notificationAnalyticsProvider;
    private final ObjectProvider<AuthLoyaltyService> authLoyaltyProvider;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate readOnlyTransactionTemplate;
    private final TransactionTemplate requiresNewTransactionTemplate;

    public BookingLifecycleServiceImpl(
            ShowRepository showRepository,
            UserRepository userRepository,
            TicketRepository ticketRepository,
            ShowSeatRepository showSeatRepository,
            SeatHoldRepository seatHoldRepository,
            PromoCodeRepository promoCodeRepository,
            ConcessionItemRepository concessionItemRepository,
            BookingOrderRepository bookingOrderRepository,
            QrCodeGenerator qrCodeGenerator,
            BookingPolicyProperties policy,
            Clock clock,
            ObjectProvider<MovieDiscoveryService> movieDiscoveryProvider,
            ObjectProvider<HallOperationsService> hallOperationsProvider,
            ObjectProvider<NotificationAnalyticsService> notificationAnalyticsProvider,
            ObjectProvider<AuthLoyaltyService> authLoyaltyProvider,
            PlatformTransactionManager transactionManager) {
        this.showRepository = showRepository;
        this.userRepository = userRepository;
        this.ticketRepository = ticketRepository;
        this.showSeatRepository = showSeatRepository;
        this.seatHoldRepository = seatHoldRepository;
        this.promoCodeRepository = promoCodeRepository;
        this.concessionItemRepository = concessionItemRepository;
        this.bookingOrderRepository = bookingOrderRepository;
        this.qrCodeGenerator = qrCodeGenerator;
        this.policy = policy;
        this.clock = clock;
        this.movieDiscoveryProvider = movieDiscoveryProvider;
        this.hallOperationsProvider = hallOperationsProvider;
        this.notificationAnalyticsProvider = notificationAnalyticsProvider;
        this.authLoyaltyProvider = authLoyaltyProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.readOnlyTransactionTemplate = new TransactionTemplate(transactionManager);
        this.readOnlyTransactionTemplate.setReadOnly(true);
        this.requiresNewTransactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public SeatHoldResponse createSeatHold(SeatHoldRequest request) {
        List<String> requestedSeats = normaliseSeats(request.getSeatNumbers());

        HoldPrecheck precheck = readOnlyTransactionTemplate.execute(status -> loadHoldPrecheck(request, requestedSeats));
        if (precheck == null) {
            throw new IllegalStateException("Hold precheck returned no result.");
        }

        // Link 1: Optional Module 1 age-rating eligibility check (outside write transaction; degrades safely if M1 is absent).
        MovieDiscoveryService m1 = movieDiscoveryProvider.getIfAvailable();
        if (m1 == null) {
            log.info("Module 1 unavailable; allowing seat hold (age not checked) for userId={} showId={}",
                    request.getUserId(), precheck.showId());
        } else if (precheck.movieId() != null) {
            Map<String, Object> ageResult = m1.checkAgeEligibility(request.getUserId(), precheck.movieId());
            if (ageResult == null) {
                log.warn("Module 1 returned null eligibility for userId={} movieId={}; allowing hold (age not checked).",
                        request.getUserId(), precheck.movieId());
            } else if (!isAgeEligibilityApproved(ageResult)) {
                Object reasonObj = ageResult.get("reason");
                String reason = (reasonObj != null && !String.valueOf(reasonObj).isBlank())
                        ? String.valueOf(reasonObj)
                        : "Customer does not meet the age rating requirement for this movie.";
                throw new BusinessValidationException("AGE_NOT_ELIGIBLE", reason);
            }
        }

        List<String> missingSeats = requestedSeats.stream()
                .filter(s -> !precheck.seatBasePrices().containsKey(s))
                .toList();
        if (!missingSeats.isEmpty()) {
            throw new BusinessValidationException("INVALID_SEAT_NO",
                    "Requested seat(s) do not exist for show " + precheck.showId() + ": " + String.join(", ", missingSeats));
        }

        // Gap 7: Optional Module 2 maintenance/VIP seat blocking check (outside write transaction / lock-free).
        HallOperationsService m2 = hallOperationsProvider.getIfAvailable();
        if (m2 != null) {
            List<String> blockedSeats = new ArrayList<>();
            for (String seatNo : requestedSeats) {
                if (m2.isSeatBlocked(precheck.showId(), seatNo)) {
                    blockedSeats.add(seatNo);
                }
            }
            if (!blockedSeats.isEmpty()) {
                throw new BookingConflictException("SEAT_BLOCKED",
                        "One or more requested seats are blocked for maintenance or VIP use: " + String.join(", ", blockedSeats));
            }
        }

        // Link 2: Optional Module 2 dynamic pricing isolated in REQUIRES_NEW outside our pessimistic write transaction
        // so a @Transactional M2 exception never poisons our hold transaction and re-entrant M2 reads never hit lock timeouts.
        LocalDateTime pricingTime = LocalDateTime.now(clock);
        BigDecimal subtotal = BigDecimal.ZERO;
        for (String seatNo : requestedSeats) {
            subtotal = subtotal.add(resolveSeatPrice(m2, precheck.showId(), seatNo, precheck.seatBasePrices().get(seatNo), pricingTime));
        }
        final BigDecimal resolvedSubtotal = subtotal.setScale(2, RoundingMode.HALF_UP);

        SeatHoldResponse response = transactionTemplate.execute(
                status -> executeCreateSeatHoldInTransaction(request, precheck.showId(), requestedSeats, precheck.ttlSeconds(), resolvedSubtotal));
        if (response == null) {
            throw new IllegalStateException("Seat hold transaction returned no response.");
        }
        return response;
    }

    private HoldPrecheck loadHoldPrecheck(SeatHoldRequest request, List<String> requestedSeats) {
        userRepository.findById(request.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND",
                        "User not found: " + request.getUserId()));

        Show show = showRepository.findById(request.getShowId())
                .orElseThrow(() -> new ResourceNotFoundException("SHOW_NOT_FOUND",
                        "Show not found: " + request.getShowId()));

        if (requestedSeats.isEmpty()) {
            throw new BusinessValidationException("EMPTY_SEATS", "At least one valid seat number is required.");
        }

        long ttlSeconds = policy.getHoldTtlSeconds();
        if (request.getTtlSecondsOverride() != null) {
            long override = request.getTtlSecondsOverride();
            if (override < 1 || override > 1800) {
                throw new BusinessValidationException("INVALID_TTL", "ttlSecondsOverride must be between 1 and 1800 seconds.");
            }
            ttlSeconds = override;
        }

        Map<String, Integer> seatBasePrices = new LinkedHashMap<>();
        for (ShowSeat seat : showSeatRepository.findByShowIdOrderBySeatNoAsc(show.getId())) {
            seatBasePrices.put(seat.getSeatNo(), seat.getPrice());
        }
        Integer movieId = show.getMovie() != null ? show.getMovie().getId() : null;
        return new HoldPrecheck(show.getId(), movieId, ttlSeconds, seatBasePrices);
    }

    private SeatHoldResponse executeCreateSeatHoldInTransaction(
            SeatHoldRequest request, int showId, List<String> requestedSeats, long ttlSeconds, BigDecimal subtotal) {
        Show show = showRepository.findById(showId)
                .orElseThrow(() -> new ResourceNotFoundException("SHOW_NOT_FOUND",
                        "Show not found: " + showId));

        // Acquire pessimistic write locks on requested ShowSeat rows in sorted order to prevent deadlocks and double-booking.
        List<ShowSeat> lockedSeats = showSeatRepository.findByShowIdAndSeatNoInForUpdate(show.getId(), requestedSeats);
        if (lockedSeats.size() != requestedSeats.size()) {
            Set<String> found = lockedSeats.stream().map(ShowSeat::getSeatNo).collect(Collectors.toSet());
            List<String> missing = requestedSeats.stream().filter(s -> !found.contains(s)).toList();
            throw new BusinessValidationException("INVALID_SEAT_NO",
                    "Requested seat(s) do not exist for show " + show.getId() + ": " + String.join(", ", missing));
        }

        LocalDateTime now = LocalDateTime.now(clock);

        // Lazy expiry sweep for this show before checking conflicts.
        List<SeatHold> activeHolds = seatHoldRepository.findByShowIdAndStatus(show.getId(), HoldStatus.ACTIVE);
        Set<String> activelyHeldSeats = new HashSet<>();
        for (SeatHold hold : activeHolds) {
            if (!hold.getExpiresAt().isAfter(now)) {
                hold.setStatus(HoldStatus.EXPIRED);
                seatHoldRepository.save(hold);
            } else {
                activelyHeldSeats.addAll(parseSeats(hold.getSeatNumbers()));
            }
        }

        // Atomic conflict guard: reject entire hold without partial locking if any seat is booked or actively held.
        List<String> conflictingSeats = new ArrayList<>();
        for (ShowSeat seat : lockedSeats) {
            if (!seat.isAvailable() || activelyHeldSeats.contains(seat.getSeatNo())) {
                conflictingSeats.add(seat.getSeatNo());
            }
        }
        if (!conflictingSeats.isEmpty()) {
            throw new BookingConflictException("SEAT_CONFLICT",
                    "One or more requested seats are already booked or held: " + String.join(", ", conflictingSeats));
        }

        String holdToken = "HOLD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        SeatHold hold = SeatHold.builder()
                .holdToken(holdToken)
                .userId(request.getUserId())
                .showId(show.getId())
                .seatNumbers(String.join(",", requestedSeats))
                .seatSubtotal(subtotal)
                .status(HoldStatus.ACTIVE)
                .createdAt(now)
                .expiresAt(now.plusSeconds(ttlSeconds))
                .build();

        seatHoldRepository.saveAndFlush(hold);

        return toHoldResponse(hold, show, now, "Seats locked atomically for " + ttlSeconds + " seconds.");
    }

    @Override
    @Transactional
    public SeatHoldResponse getSeatHold(String holdToken) {
        SeatHold hold = seatHoldRepository.findByHoldToken(holdToken)
                .orElseThrow(() -> new ResourceNotFoundException("HOLD_NOT_FOUND", "Seat hold not found: " + holdToken));
        LocalDateTime now = LocalDateTime.now(clock);
        if (hold.getStatus() == HoldStatus.ACTIVE && !hold.getExpiresAt().isAfter(now)) {
            hold.setStatus(HoldStatus.EXPIRED);
            seatHoldRepository.save(hold);
        }
        Show show = showRepository.findById(hold.getShowId()).orElse(null);
        String msg = hold.getStatus() == HoldStatus.EXPIRED
                ? "Seat hold expired automatically and seats have been released."
                : "Current seat hold status: " + hold.getStatus();
        return toHoldResponse(hold, show, now, msg);
    }

    @Override
    @Transactional
    public SeatHoldResponse releaseSeatHold(String holdToken) {
        SeatHold hold = seatHoldRepository.findByHoldToken(holdToken)
                .orElseThrow(() -> new ResourceNotFoundException("HOLD_NOT_FOUND", "Seat hold not found: " + holdToken));
        LocalDateTime now = LocalDateTime.now(clock);
        if (hold.getStatus() == HoldStatus.CONFIRMED) {
            throw new BookingConflictException("HOLD_ALREADY_CONFIRMED",
                    "Cannot release hold " + holdToken + " because it has already been confirmed into a booking.");
        }
        if (hold.getStatus() == HoldStatus.ACTIVE) {
            hold.setStatus(hold.getExpiresAt().isAfter(now) ? HoldStatus.RELEASED : HoldStatus.EXPIRED);
            seatHoldRepository.save(hold);
        }
        Show show = showRepository.findById(hold.getShowId()).orElse(null);
        return toHoldResponse(hold, show, now, "Seat hold released and seats restored to AVAILABLE.");
    }

    @Override
    @Transactional
    public int expireStaleHolds() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<SeatHold> stale = seatHoldRepository.findByStatusAndExpiresAtLessThanEqual(HoldStatus.ACTIVE, now);
        for (SeatHold hold : stale) {
            hold.setStatus(HoldStatus.EXPIRED);
        }
        if (!stale.isEmpty()) {
            seatHoldRepository.saveAll(stale);
        }
        return stale.size();
    }

    @Override
    @Transactional(readOnly = true)
    public PromoValidationResponse validatePromo(PromoValidationRequest request) {
        BigDecimal subtotal = request.getSubtotal() == null
                ? BigDecimal.ZERO
                : request.getSubtotal().setScale(2, RoundingMode.HALF_UP);
        String code = request.getCode() == null ? "" : request.getCode().trim().toUpperCase(Locale.ROOT);
        LocalDateTime now = LocalDateTime.now(clock);

        Optional<PromoCode> promoOpt = promoCodeRepository.findByCodeIgnoreCase(code);
        if (promoOpt.isEmpty()) {
            return invalidPromo(code, "PROMO_NOT_FOUND", "Promo code '" + code + "' does not exist.", subtotal);
        }
        return evaluatePromo(promoOpt.get(), subtotal, request.isHasCombo(), now);
    }

    @Override
    public CheckoutResponse checkout(CheckoutRequest request) {
        CheckoutResponse response = transactionTemplate.execute(status -> executeCheckoutInTransaction(request));
        if (response == null) {
            throw new IllegalStateException("Checkout transaction returned no response.");
        }
        // Rule 2 & Link 3b: Accrue Module 5 loyalty points strictly after booking commit in a new transaction.
        runAfterCommitInNewTransaction(() -> {
            AuthLoyaltyService m5 = authLoyaltyProvider.getIfAvailable();
            if (m5 == null) {
                log.info("Module 5 unavailable; skipping loyalty points accrual for booking {}", response.getBookingReference());
                return;
            }
            m5.accrueLoyaltyPoints(response.getUserId(), response.getTotalPaid());
        }, "M5.accrueLoyaltyPoints for booking " + response.getBookingReference());
        return response;
    }

    private CheckoutResponse executeCheckoutInTransaction(CheckoutRequest request) {
        int pointsToRedeem = request.getPointsToRedeem() == null ? 0 : request.getPointsToRedeem();
        if (pointsToRedeem < 0) {
            throw new BusinessValidationException("INVALID_POINTS", "pointsToRedeem must be 0 or greater.");
        }

        SeatHold initialHold = seatHoldRepository.findByHoldToken(request.getHoldToken())
                .orElseThrow(() -> new ResourceNotFoundException("HOLD_NOT_FOUND",
                        "Seat hold not found: " + request.getHoldToken()));

        Show show = showRepository.findById(initialHold.getShowId())
                .orElseThrow(() -> new ResourceNotFoundException("SHOW_NOT_FOUND", "Show not found: " + initialHold.getShowId()));

        // Acquire ShowSeat pessimistic write locks FIRST (same lock order as createSeatHold)
        // to eliminate checkout-vs-expiry races where another session claims an expired hold's seats.
        List<String> seats = parseSeats(initialHold.getSeatNumbers());
        List<ShowSeat> lockedSeats = showSeatRepository.findByShowIdAndSeatNoInForUpdate(show.getId(), seats);

        // Re-read hold state and clock strictly under the seat row lock.
        SeatHold hold = seatHoldRepository.findByHoldToken(request.getHoldToken())
                .orElseThrow(() -> new ResourceNotFoundException("HOLD_NOT_FOUND",
                        "Seat hold not found: " + request.getHoldToken()));
        LocalDateTime now = LocalDateTime.now(clock);

        if (hold.getStatus() == HoldStatus.EXPIRED
                || (hold.getStatus() == HoldStatus.ACTIVE && !hold.getExpiresAt().isAfter(now))) {
            throw new BookingConflictException("HOLD_EXPIRED",
                    "Seat hold " + hold.getHoldToken() + " has expired. Please select seats again.");
        }
        if (hold.getStatus() == HoldStatus.RELEASED) {
            throw new BookingConflictException("HOLD_RELEASED",
                    "Seat hold " + hold.getHoldToken() + " was released before checkout.");
        }
        if (hold.getStatus() == HoldStatus.CONFIRMED) {
            throw new BookingConflictException("HOLD_ALREADY_CONFIRMED",
                    "Seat hold " + hold.getHoldToken() + " has already been checked out.");
        }

        User user = userRepository.findById(hold.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User not found: " + hold.getUserId()));

        for (ShowSeat seat : lockedSeats) {
            if (!seat.isAvailable()) {
                throw new BookingConflictException("SEAT_UNAVAILABLE",
                        "Seat " + seat.getSeatNo() + " is no longer available for confirmation.");
            }
        }

        // Gap 7 / M2.4 guard: Re-verify with Module 2 under the seat lock before payment or loyalty redemption
        // so seats blocked or shows cancelled after a hold was created can never be charged or confirmed.
        HallOperationsService m2 = hallOperationsProvider.getIfAvailable();
        if (m2 != null) {
            List<String> blockedSeats = new ArrayList<>();
            for (ShowSeat seat : lockedSeats) {
                if (m2.isSeatBlocked(show.getId(), seat.getSeatNo())) {
                    blockedSeats.add(seat.getSeatNo());
                }
            }
            if (!blockedSeats.isEmpty()) {
                throw new BookingConflictException("SEAT_BLOCKED",
                        "One or more held seats are blocked or the show has been cancelled: "
                                + String.join(", ", blockedSeats));
            }
        }

        // M4.5: Calculate F&B combo bundle total and summary
        BigDecimal comboTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        List<String> comboLabels = new ArrayList<>();
        boolean hasCombo = false;
        if (request.getCombos() != null && !request.getCombos().isEmpty()) {
            for (ComboOrderItem item : request.getCombos()) {
                if (item == null || item.getCode() == null || item.getCode().isBlank()) {
                    throw new BusinessValidationException("INVALID_COMBO", "Combo item code must not be blank.");
                }
                if (item.getQuantity() < 1) {
                    throw new BusinessValidationException("INVALID_COMBO_QTY",
                            "Combo quantity must be at least 1 for " + item.getCode());
                }
                ConcessionItem concession = concessionItemRepository.findByCodeIgnoreCase(item.getCode().trim())
                        .orElseThrow(() -> new BusinessValidationException("COMBO_NOT_FOUND",
                                "Concession combo not found: " + item.getCode()));
                if (!concession.isAvailable()) {
                    throw new BusinessValidationException("COMBO_UNAVAILABLE",
                            "Concession combo is currently unavailable: " + concession.getCode());
                }
                BigDecimal lineTotal = concession.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
                comboTotal = comboTotal.add(lineTotal);
                comboLabels.add(concession.getCode() + " x" + item.getQuantity());
                hasCombo = true;
            }
        }
        comboTotal = comboTotal.setScale(2, RoundingMode.HALF_UP);
        String comboSummary = hasCombo ? String.join(", ", comboLabels) : "None";

        BigDecimal seatSubtotal = hold.getSeatSubtotal().setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossSubtotal = seatSubtotal.add(comboTotal).setScale(2, RoundingMode.HALF_UP);

        // M4.2: Validate & consume promo code if supplied
        String appliedPromoCode = null;
        BigDecimal promoDiscount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        PromoCode promoEntity = null;
        if (request.getPromoCode() != null && !request.getPromoCode().isBlank()) {
            String code = request.getPromoCode().trim().toUpperCase(Locale.ROOT);
            promoEntity = promoCodeRepository.findByCodeIgnoreCase(code)
                    .orElseThrow(() -> new BusinessValidationException("PROMO_NOT_FOUND",
                            "Promo code '" + code + "' does not exist."));
            PromoValidationResponse eval = evaluatePromo(promoEntity, grossSubtotal, hasCombo, now);
            if (!eval.isValid()) {
                throw new BusinessValidationException(eval.getErrorCode(), eval.getMessage());
            }
            appliedPromoCode = promoEntity.getCode();
            promoDiscount = eval.getDiscountAmount();
        }

        BigDecimal afterPromo = grossSubtotal.subtract(promoDiscount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

        // Rule 3 & Link 3a: Only require Module 5 when pointsToRedeem > 0.
        AuthLoyaltyService m5 = pointsToRedeem > 0 ? authLoyaltyProvider.getIfAvailable() : null;
        if (pointsToRedeem > 0 && m5 == null) {
            throw new ServiceUnavailableException("LOYALTY_SERVICE_UNAVAILABLE",
                    "Loyalty points redemption service (Module 5) is currently unavailable. Your seat hold remains active; retry with pointsToRedeem=0.");
        }

        // M4.3 & Rule 3: Validate simulated payment BEFORE redeeming any loyalty points so declined payments never deduct points.
        String details = request.getPaymentDetails() == null ? "" : request.getPaymentDetails().trim();
        if (details.endsWith("0000") || details.toUpperCase(Locale.ROOT).contains("DECLINE")) {
            throw new SimulatedPaymentDeclinedException("SIMULATED_PAYMENT_DECLINED",
                    SANDBOX_NOTICE + " Payment via " + request.getPaymentMethod()
                            + " was declined by the sandbox gateway. Your seat hold remains active for retry.");
        }

        int appliedPointsRedeemed = 0;
        BigDecimal loyaltyDiscount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (pointsToRedeem > 0) {
            if (afterPromo.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessValidationException("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE",
                        "Order payable amount after promo is already RM 0.00; set pointsToRedeem=0 so no loyalty points are wasted. Your seat hold remains active.");
            }
            BigDecimal redeemed;
            try {
                redeemed = m5.redeemPointsForDiscount(user.getId(), pointsToRedeem);
            } catch (BusinessValidationException | BookingConflictException | ResourceNotFoundException
                     | ServiceUnavailableException | SimulatedPaymentDeclinedException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                String message = (ex.getMessage() != null && !ex.getMessage().isBlank())
                        ? ex.getMessage()
                        : "Loyalty points redemption failed.";
                throw new BusinessValidationException("LOYALTY_REDEMPTION_FAILED", message);
            }
            if (redeemed == null) {
                redeemed = BigDecimal.ZERO;
            }
            if (redeemed.compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessValidationException("INVALID_LOYALTY_DISCOUNT",
                        "Loyalty points discount cannot be negative.");
            }
            if (redeemed.compareTo(afterPromo) > 0) {
                throw new BusinessValidationException("LOYALTY_DISCOUNT_EXCEEDS_PAYABLE",
                        "Loyalty discount (RM " + formatDiscountForMessage(redeemed)
                                + " for " + pointsToRedeem + " points) exceeds payable amount (RM "
                                + afterPromo.toPlainString()
                                + "). Reduce pointsToRedeem so no loyalty points are wasted; your seat hold remains active.");
            }
            loyaltyDiscount = redeemed.setScale(2, RoundingMode.HALF_UP);
            appliedPointsRedeemed = pointsToRedeem;
        }

        BigDecimal discountAmount = promoDiscount.add(loyaltyDiscount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalPaid = grossSubtotal.subtract(discountAmount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

        String bookingRef = "BMS-" + now.format(REF_DATE_FMT) + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.ROOT);
        String paymentRef = "SIM-" + request.getPaymentMethod().name() + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

        // Mark seats permanently booked and set exact upstream field ShowSeat.isFoodAttached via setFoodAttached(hasCombo)
        for (ShowSeat seat : lockedSeats) {
            seat.setAvailable(false);
            seat.setFoodAttached(hasCombo);
        }
        showSeatRepository.saveAll(lockedSeats);

        if (promoEntity != null) {
            promoEntity.setUsedCount(promoEntity.getUsedCount() + 1);
            promoCodeRepository.save(promoEntity);
        }

        // Persist upstream Ticket record so existing endpoints (/movie/totalCollection) remain consistent
        Ticket ticket = new Ticket();
        ticket.setTotalTicketsPrice(totalPaid.setScale(0, RoundingMode.HALF_UP).intValue());
        ticket.setBookedSeats(String.join(", ", seats));
        ticket.setShow(show);
        ticket.setUser(user);
        ticket = ticketRepository.save(ticket);

        hold.setStatus(HoldStatus.CONFIRMED);
        seatHoldRepository.save(hold);

        LocalDateTime showDateTime = extractShowDateTime(show);
        String qrPayload = String.format(
                "BOOKMYSHOW-ETICKET|REF=%s|SHOW=%d|MOVIE=%s|SEATS=%s|COMBO=%s|PAID=RM%s|METHOD=%s|SANDBOX=TRUE",
                bookingRef, show.getId(), show.getMovie().getMovieName(),
                String.join(",", seats), comboSummary, totalPaid.toPlainString(), request.getPaymentMethod().name());
        String qrImageBase64 = qrCodeGenerator.generatePngDataUri(qrPayload, 220);

        BookingOrder order = BookingOrder.builder()
                .bookingReference(bookingRef)
                .holdToken(hold.getHoldToken())
                .ticketId(ticket.getId())
                .userId(user.getId())
                .showId(show.getId())
                .movieName(show.getMovie().getMovieName())
                .theaterName(show.getTheater().getName())
                .showDateTime(showDateTime)
                .seatNumbers(String.join(",", seats))
                .seatSubtotal(seatSubtotal)
                .comboSummary(comboSummary)
                .comboTotal(comboTotal)
                .foodAttached(hasCombo)
                .promoCode(appliedPromoCode)
                .discountAmount(discountAmount)
                .pointsRedeemed(appliedPointsRedeemed)
                .loyaltyDiscountAmount(loyaltyDiscount)
                .totalPaid(totalPaid)
                .paymentMethod(request.getPaymentMethod())
                .paymentStatus(PaymentStatus.SIMULATED_SUCCESS)
                .paymentReference(paymentRef)
                .qrPayload(qrPayload)
                .qrImageBase64(qrImageBase64)
                .status(BookingStatus.CONFIRMED)
                .createdAt(now)
                .build();

        bookingOrderRepository.save(order);
        return toCheckoutResponse(order, showDateTime);
    }

    @Override
    public CancelBookingResponse cancelBooking(String bookingReference, CancelBookingRequest request) {
        CancelTransactionResult txResult = transactionTemplate.execute(status -> executeCancelInTransaction(bookingReference, request));
        if (txResult == null) {
            throw new IllegalStateException("Cancellation transaction returned no response.");
        }
        // Rule 2 & Link 4: Notify Module 3 waitlist strictly after cancellation commit in a new transaction.
        // Cinema-initiated show cancellations do not alert waitlists because the show itself is cancelled.
        if (!txResult.cinemaInitiated()) {
            runAfterCommitInNewTransaction(() -> {
                NotificationAnalyticsService m3 = notificationAnalyticsProvider.getIfAvailable();
                if (m3 == null) {
                    log.info("Module 3 unavailable; waitlist seat-release alert not sent for showId={} releasedSeats={}",
                            txResult.showId(), txResult.releasedSeatCount());
                    return;
                }
                m3.notifyWaitlistOnSeatRelease(txResult.showId(), txResult.releasedSeatCount());
            }, "M3.notifyWaitlistOnSeatRelease for showId=" + txResult.showId());
        } else {
            log.info("Cinema-initiated cancellation for booking {}; skipping waitlist seat-release alert for showId={}",
                    bookingReference, txResult.showId());
        }
        return txResult.response();
    }

    private CancelTransactionResult executeCancelInTransaction(String bookingReference, CancelBookingRequest request) {
        BookingOrder order = bookingOrderRepository.findByBookingReference(bookingReference)
                .orElseThrow(() -> new ResourceNotFoundException("BOOKING_NOT_FOUND",
                        "Booking not found: " + bookingReference));

        if (order.getStatus() == BookingStatus.CANCELLED) {
            throw new BookingConflictException("BOOKING_ALREADY_CANCELLED",
                    "Booking " + bookingReference + " has already been cancelled.");
        }

        boolean cinemaInitiated = request != null && request.isCinemaInitiated();
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime effectiveShowDateTime = resolveLiveShowDateTime(order);
        long minutesBeforeShow = Duration.between(now, effectiveShowDateTime).toMinutes();
        long hoursBeforeShow = Math.max(0, minutesBeforeShow / 60);

        int refundPercent;
        String tierLabel;
        if (cinemaInitiated) {
            // Gap 4: Cinema-initiated show cancellations always grant a 100% full refund.
            refundPercent = 100;
            tierLabel = "Cinema-initiated cancellation (100% full refund)";
        } else if (minutesBeforeShow >= policy.getTierHighHours() * 60) {
            refundPercent = policy.getTierHighRefundPercent();
            tierLabel = ">=" + policy.getTierHighHours() + "h (" + refundPercent + "% refund)";
        } else if (minutesBeforeShow >= policy.getTierMidHours() * 60) {
            refundPercent = policy.getTierMidRefundPercent();
            tierLabel = policy.getTierMidHours() + "-" + policy.getTierHighHours() + "h (" + refundPercent + "% refund)";
        } else {
            refundPercent = policy.getTierLowRefundPercent();
            tierLabel = "<" + policy.getTierMidHours() + "h (" + refundPercent + "% refund)";
        }

        // Consistent refund basis across Spring Boot and OSGi: actual total paid including F&B combos.
        // Gap 6 design boundary: Loyalty points accrued during checkout are intentionally not reversed upon cancellation.
        BigDecimal totalPaidBasis = order.getTotalPaid().setScale(2, RoundingMode.HALF_UP);
        BigDecimal refundAmount = totalPaidBasis
                .multiply(BigDecimal.valueOf(refundPercent))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

        String refundRef = "REFUND-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

        List<String> seats = parseSeats(order.getSeatNumbers());
        List<ShowSeat> lockedSeats = showSeatRepository.findByShowIdAndSeatNoInForUpdate(order.getShowId(), seats);
        for (ShowSeat seat : lockedSeats) {
            seat.setAvailable(true);
            seat.setFoodAttached(false);
        }
        showSeatRepository.saveAll(lockedSeats);

        order.setShowDateTime(effectiveShowDateTime);
        order.setStatus(BookingStatus.CANCELLED);
        order.setRefundPercent(refundPercent);
        order.setRefundAmount(refundAmount);
        order.setRefundReference(refundRef);
        order.setCancelledAt(now);
        bookingOrderRepository.save(order);

        CancelBookingResponse response = CancelBookingResponse.builder()
                .bookingReference(order.getBookingReference())
                .status(order.getStatus())
                .hoursBeforeShow(hoursBeforeShow)
                .refundTierLabel(tierLabel)
                .refundPercent(refundPercent)
                .cinemaInitiated(cinemaInitiated)
                .totalPaidBasis(totalPaidBasis)
                .refundAmount(refundAmount)
                .refundReference(refundRef)
                .releasedSeats(seats)
                .seatsFoodFlagReset(true)
                .cancelledAt(now)
                .message(SANDBOX_NOTICE + " Booking cancelled (" + tierLabel + "). Refund RM "
                        + refundAmount.toPlainString() + " issued and seats released.")
                .build();
        return new CancelTransactionResult(response, order.getShowId(), seats.size(), cinemaInitiated);
    }

    @Override
    @Transactional
    public List<ShowSummaryResponse> listShows() {
        expireStaleHolds();
        LocalDateTime now = LocalDateTime.now(clock);
        List<Show> shows = showRepository.findAll();
        List<ShowSummaryResponse> result = new ArrayList<>();

        for (Show show : shows) {
            Set<String> heldSeats = new HashSet<>();
            for (SeatHold hold : seatHoldRepository.findByShowIdAndStatus(show.getId(), HoldStatus.ACTIVE)) {
                if (hold.getExpiresAt().isAfter(now)) {
                    heldSeats.addAll(parseSeats(hold.getSeatNumbers()));
                }
            }

            List<SeatStatusDto> seatDtos = showSeatRepository.findByShowIdOrderBySeatNoAsc(show.getId()).stream()
                    .map(s -> {
                        boolean held = s.isAvailable() && heldSeats.contains(s.getSeatNo());
                        String state = !s.isAvailable() ? "BOOKED" : (held ? "HELD" : "AVAILABLE");
                        return SeatStatusDto.builder()
                                .seatNo(s.getSeatNo())
                                .seatType(s.getSeatType())
                                .price(s.getPrice())
                                .available(s.isAvailable())
                                .held(held)
                                .foodAttached(s.isFoodAttached())
                                .displayState(state)
                                .build();
                    })
                    .toList();

            LocalDateTime showDt = extractShowDateTime(show);
            long minutesUntil = Duration.between(now, showDt).toMinutes();
            long hoursUntil = Math.max(0, minutesUntil / 60);
            String tier = minutesUntil >= policy.getTierHighHours() * 60
                    ? policy.getTierHighRefundPercent() + "% (>=" + policy.getTierHighHours() + "h)"
                    : (minutesUntil >= policy.getTierMidHours() * 60
                    ? policy.getTierMidRefundPercent() + "% (" + policy.getTierMidHours() + "-" + policy.getTierHighHours() + "h)"
                    : policy.getTierLowRefundPercent() + "% (<" + policy.getTierMidHours() + "h)");

            result.add(ShowSummaryResponse.builder()
                    .showId(show.getId())
                    .movieName(show.getMovie().getMovieName())
                    .theaterName(show.getTheater().getName())
                    .location(show.getTheater().getLocation())
                    .showDateTime(showDt)
                    .hoursUntilShow(hoursUntil)
                    .expectedRefundTier(tier)
                    .seats(seatDtos)
                    .build());
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listUsers() {
        return userRepository.findAll().stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.getId());
            m.put("name", u.getName());
            m.put("email", u.getEmail());
            m.put("age", u.getAge());
            return m;
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConcessionItem> listConcessions() {
        return concessionItemRepository.findByAvailableTrueOrderByUnitPriceAsc();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PromoCode> listPromoCodes() {
        return promoCodeRepository.findAll();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CheckoutResponse> listBookings() {
        List<BookingOrder> orders = bookingOrderRepository.findAllByOrderByCreatedAtDesc();
        Set<Integer> activeShowIds = orders.stream()
                .filter(o -> o.getStatus() != BookingStatus.CANCELLED && o.getShowId() != null)
                .map(BookingOrder::getShowId)
                .collect(Collectors.toSet());
        Map<Integer, Show> liveShowsById = activeShowIds.isEmpty()
                ? Map.of()
                : showRepository.findAllById(activeShowIds).stream()
                        .collect(Collectors.toMap(Show::getId, s -> s, (a, b) -> a));
        return orders.stream()
                .map(order -> toCheckoutResponse(order, resolveShowDateTime(order, liveShowsById.get(order.getShowId()))))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public CheckoutResponse getBooking(String bookingReference) {
        BookingOrder order = bookingOrderRepository.findByBookingReference(bookingReference)
                .orElseThrow(() -> new ResourceNotFoundException("BOOKING_NOT_FOUND",
                        "Booking not found: " + bookingReference));
        return toCheckoutResponse(order);
    }

    @Override
    public Map<String, Object> getPolicySummary() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("holdTtlSeconds", policy.getHoldTtlSeconds());
        map.put("holdCleanupIntervalMs", policy.getHoldCleanupIntervalMs());
        map.put("tierHighHours", policy.getTierHighHours());
        map.put("tierHighRefundPercent", policy.getTierHighRefundPercent());
        map.put("tierMidHours", policy.getTierMidHours());
        map.put("tierMidRefundPercent", policy.getTierMidRefundPercent());
        map.put("tierLowRefundPercent", policy.getTierLowRefundPercent());
        map.put("cinemaInitiatedRefundPercent", 100);
        map.put("loyaltyPointsReversedOnCancel", false);
        map.put("refundBasis", "Total amount paid (including F&B concessions after promo and loyalty discounts; 100% if cinema-initiated; accrued loyalty points not reversed on cancellation)");
        return map;
    }

    private PromoValidationResponse evaluatePromo(PromoCode promo, BigDecimal subtotal, boolean hasCombo, LocalDateTime now) {
        if (!promo.isActive()) {
            return invalidPromo(promo.getCode(), "PROMO_INACTIVE", "Promo code is currently disabled.", subtotal);
        }
        if (now.isBefore(promo.getValidFrom()) || now.isAfter(promo.getValidUntil())) {
            return invalidPromo(promo.getCode(), "PROMO_EXPIRED", "Promo code is outside its validity window.", subtotal);
        }
        if (promo.getUsedCount() >= promo.getMaxUses()) {
            return invalidPromo(promo.getCode(), "PROMO_QUOTA_EXHAUSTED", "Promo code usage quota has been reached.", subtotal);
        }
        if (promo.isRequiresCombo() && !hasCombo) {
            return invalidPromo(promo.getCode(), "COMBO_REQUIRED",
                    "Promo code '" + promo.getCode() + "' requires at least one F&B combo add-on.", subtotal);
        }
        if (subtotal.compareTo(promo.getMinSpend()) < 0) {
            return invalidPromo(promo.getCode(), "MIN_SPEND_NOT_MET",
                    "Minimum spend of RM " + promo.getMinSpend().setScale(2, RoundingMode.HALF_UP) + " is required.", subtotal);
        }

        BigDecimal discount;
        if (promo.getDiscountType() == DiscountType.PERCENTAGE) {
            discount = subtotal.multiply(promo.getDiscountValue())
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        } else {
            discount = promo.getDiscountValue().setScale(2, RoundingMode.HALF_UP);
        }
        discount = discount.min(subtotal).setScale(2, RoundingMode.HALF_UP);
        BigDecimal net = subtotal.subtract(discount).setScale(2, RoundingMode.HALF_UP);

        return PromoValidationResponse.builder()
                .code(promo.getCode())
                .valid(true)
                .errorCode(null)
                .message("Promo applied: " + promo.getDescription())
                .originalSubtotal(subtotal)
                .discountAmount(discount)
                .netPayable(net)
                .build();
    }

    private PromoValidationResponse invalidPromo(String code, String errorCode, String message, BigDecimal subtotal) {
        return PromoValidationResponse.builder()
                .code(code)
                .valid(false)
                .errorCode(errorCode)
                .message(message)
                .originalSubtotal(subtotal)
                .discountAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                .netPayable(subtotal)
                .build();
    }

    private SeatHoldResponse toHoldResponse(SeatHold hold, Show show, LocalDateTime now, String message) {
        long remaining = hold.getStatus() == HoldStatus.ACTIVE
                ? Math.max(0, Duration.between(now, hold.getExpiresAt()).getSeconds())
                : 0;
        return SeatHoldResponse.builder()
                .holdToken(hold.getHoldToken())
                .userId(hold.getUserId())
                .showId(hold.getShowId())
                .movieName(show != null ? show.getMovie().getMovieName() : null)
                .theaterName(show != null ? show.getTheater().getName() : null)
                .seatNumbers(parseSeats(hold.getSeatNumbers()))
                .seatSubtotal(hold.getSeatSubtotal())
                .status(hold.getStatus())
                .createdAt(hold.getCreatedAt())
                .expiresAt(hold.getExpiresAt())
                .remainingSeconds(remaining)
                .message(message)
                .build();
    }

    private CheckoutResponse toCheckoutResponse(BookingOrder order) {
        return toCheckoutResponse(order, resolveLiveShowDateTime(order));
    }

    private CheckoutResponse toCheckoutResponse(BookingOrder order, LocalDateTime effectiveShowDateTime) {
        return CheckoutResponse.builder()
                .bookingReference(order.getBookingReference())
                .holdToken(order.getHoldToken())
                .ticketId(order.getTicketId())
                .userId(order.getUserId())
                .showId(order.getShowId())
                .movieName(order.getMovieName())
                .theaterName(order.getTheaterName())
                .showDateTime(effectiveShowDateTime)
                .seatNumbers(parseSeats(order.getSeatNumbers()))
                .seatSubtotal(order.getSeatSubtotal())
                .comboSummary(order.getComboSummary())
                .comboTotal(order.getComboTotal())
                .foodAttached(order.isFoodAttached())
                .promoCode(order.getPromoCode())
                .discountAmount(order.getDiscountAmount())
                .pointsRedeemed(order.getPointsRedeemed())
                .loyaltyDiscountAmount(order.getLoyaltyDiscountAmount() != null
                        ? order.getLoyaltyDiscountAmount()
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                .totalPaid(order.getTotalPaid())
                .paymentMethod(order.getPaymentMethod())
                .paymentStatus(order.getPaymentStatus())
                .paymentReference(order.getPaymentReference())
                .sandboxNotice(SANDBOX_NOTICE)
                .qrPayload(order.getQrPayload())
                .qrImageBase64(order.getQrImageBase64())
                .status(order.getStatus())
                .createdAt(order.getCreatedAt())
                .refundAmount(order.getRefundAmount())
                .refundPercent(order.getRefundPercent())
                .refundReference(order.getRefundReference())
                .cancelledAt(order.getCancelledAt())
                .build();
    }

    private LocalDateTime resolveLiveShowDateTime(BookingOrder order) {
        if (order.getStatus() != BookingStatus.CANCELLED && order.getShowId() != null) {
            Show liveShow = showRepository.findById(order.getShowId()).orElse(null);
            return resolveShowDateTime(order, liveShow);
        }
        return order.getShowDateTime();
    }

    private LocalDateTime resolveShowDateTime(BookingOrder order, Show liveShow) {
        if (order.getStatus() != BookingStatus.CANCELLED
                && liveShow != null && liveShow.getDate() != null && liveShow.getTime() != null) {
            return extractShowDateTime(liveShow);
        }
        return order.getShowDateTime();
    }

    private LocalDateTime extractShowDateTime(Show show) {
        Date d = show.getDate();
        LocalDate localDate;
        if (d instanceof java.sql.Date sqlDate) {
            localDate = sqlDate.toLocalDate();
        } else if (d != null) {
            localDate = d.toInstant().atZone(clock.getZone()).toLocalDate();
        } else {
            localDate = LocalDate.now(clock);
        }
        LocalTime localTime = show.getTime() != null ? show.getTime() : LocalTime.NOON;
        return LocalDateTime.of(localDate, localTime);
    }

    private List<String> normaliseSeats(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .toList();
    }

    private List<String> parseSeats(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private String formatDiscountForMessage(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() > 2
                ? stripped.toPlainString()
                : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private boolean isAgeEligibilityApproved(Map<String, Object> result) {
        Object eligible = result.get("eligible");
        if (eligible instanceof Boolean b) {
            return b;
        }
        return eligible instanceof String s && Boolean.parseBoolean(s.trim());
    }

    private BigDecimal resolveSeatPrice(HallOperationsService m2, int showId, String seatNo, int basePriceInt, LocalDateTime bookingTime) {
        BigDecimal basePrice = BigDecimal.valueOf(basePriceInt).setScale(2, RoundingMode.HALF_UP);
        if (m2 == null) {
            return basePrice;
        }
        try {
            BigDecimal dynamicPrice = requiresNewTransactionTemplate.execute(
                    status -> m2.calculateDynamicPrice(showId, seatNo, bookingTime));
            if (dynamicPrice != null && dynamicPrice.compareTo(BigDecimal.ZERO) > 0) {
                return dynamicPrice.setScale(2, RoundingMode.HALF_UP);
            }
            log.warn("Module 2 returned non-positive/null dynamic price ({}) for showId={} seat={}; falling back to base price RM {}.",
                    dynamicPrice, showId, seatNo, basePrice);
            return basePrice;
        } catch (RuntimeException ex) {
            log.warn("Module 2 calculateDynamicPrice failed for showId={} seat={}: {}; falling back to base price RM {}.",
                    showId, seatNo, ex.getMessage(), basePrice);
            return basePrice;
        }
    }

    private void runAfterCommitInNewTransaction(Runnable action, String description) {
        Runnable safeNewTx = () -> {
            try {
                requiresNewTransactionTemplate.executeWithoutResult(status -> action.run());
            } catch (Exception ex) {
                log.warn("Post-commit side effect '{}' failed and was isolated from the committed transaction: {}",
                        description, ex.getMessage(), ex);
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safeNewTx.run();
                }
            });
        } else {
            safeNewTx.run();
        }
    }

    private record HoldPrecheck(
            int showId,
            Integer movieId,
            long ttlSeconds,
            Map<String, Integer> seatBasePrices) {}

    private record CancelTransactionResult(
            CancelBookingResponse response,
            int showId,
            int releasedSeatCount,
            boolean cinemaInitiated) {}
}
