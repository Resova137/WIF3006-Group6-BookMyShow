package com.example.bookmyshow.module4.dto;

import com.example.bookmyshow.module4.enums.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CheckoutRequest {

    @NotBlank(message = "holdToken is required")
    private String holdToken;

    @NotNull(message = "paymentMethod is required (CARD, FPX or EWALLET)")
    private PaymentMethod paymentMethod;

    /**
     * Simulated sandbox credential (e.g. "4242-4242", "FPX-MBB", "TNG-0123").
     * Ending with "0000" or containing "DECLINE" deterministically simulates a declined payment.
     */
    private String paymentDetails;

    /** Optional promo code (e.g. WELCOME10, WEEKEND20, COMBO15). */
    private String promoCode;

    /** Optional F&B combo add-on items (M4.5). */
    @Valid
    private List<ComboOrderItem> combos;

    /** Optional loyalty points to redeem via Module 5 (Link 3a; default 0). */
    @Builder.Default
    @Min(value = 0, message = "pointsToRedeem must be 0 or greater")
    private Integer pointsToRedeem = 0;

    /** Backward-compatible 5-argument constructor (pointsToRedeem defaults to 0). */
    public CheckoutRequest(String holdToken, PaymentMethod paymentMethod, String paymentDetails,
                           String promoCode, List<ComboOrderItem> combos) {
        this(holdToken, paymentMethod, paymentDetails, promoCode, combos, 0);
    }
}
