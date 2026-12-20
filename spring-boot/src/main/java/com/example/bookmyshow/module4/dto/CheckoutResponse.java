package com.example.bookmyshow.module4.dto;

import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.enums.PaymentStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CheckoutResponse {
    private String bookingReference;
    private String holdToken;
    private Integer ticketId;
    private Integer userId;
    private Integer showId;
    private String movieName;
    private String theaterName;
    private LocalDateTime showDateTime;
    private List<String> seatNumbers;
    private BigDecimal seatSubtotal;
    private String comboSummary;
    private BigDecimal comboTotal;
    private boolean foodAttached;
    private String promoCode;
    private BigDecimal discountAmount;
    private int pointsRedeemed;
    private BigDecimal loyaltyDiscountAmount;
    private BigDecimal totalPaid;
    private PaymentMethod paymentMethod;
    private PaymentStatus paymentStatus;
    private String paymentReference;
    private String sandboxNotice;
    private String qrPayload;
    private String qrImageBase64;
    private BookingStatus status;
    private LocalDateTime createdAt;
    private BigDecimal refundAmount;
    private Integer refundPercent;
    private String refundReference;
    private LocalDateTime cancelledAt;
}
