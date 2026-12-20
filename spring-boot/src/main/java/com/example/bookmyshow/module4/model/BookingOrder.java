package com.example.bookmyshow.module4.model;

import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.enums.PaymentMethod;
import com.example.bookmyshow.module4.enums.PaymentStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "booking_orders")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookingOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 40)
    private String bookingReference;

    @Column(nullable = false, length = 64)
    private String holdToken;

    private Integer ticketId;

    @Column(nullable = false)
    private Integer userId;

    @Column(nullable = false)
    private Integer showId;

    @Column(nullable = false, length = 120)
    private String movieName;

    @Column(nullable = false, length = 120)
    private String theaterName;

    @Column(nullable = false)
    private LocalDateTime showDateTime;

    @Column(nullable = false, length = 255)
    private String seatNumbers;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal seatSubtotal;

    @Column(length = 255)
    private String comboSummary;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal comboTotal;

    @Column(nullable = false)
    private boolean foodAttached;

    @Column(length = 40)
    private String promoCode;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal discountAmount;

    @Builder.Default
    @ColumnDefault("0")
    @Column(nullable = false)
    private int pointsRedeemed = 0;

    @Builder.Default
    @ColumnDefault("0.00")
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal loyaltyDiscountAmount = BigDecimal.ZERO;

    /** Actual total paid including seat subtotal + F&B combo total - promo and loyalty discounts. */
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal totalPaid;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private PaymentStatus paymentStatus;

    @Column(nullable = false, length = 64)
    private String paymentReference;

    @Column(nullable = false, length = 512)
    private String qrPayload;

    @Lob
    @Column(length = 100000)
    private String qrImageBase64;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BookingStatus status;

    @Column(precision = 10, scale = 2)
    private BigDecimal refundAmount;

    private Integer refundPercent;

    @Column(length = 64)
    private String refundReference;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime cancelledAt;

    @Version
    private Long version;
}
