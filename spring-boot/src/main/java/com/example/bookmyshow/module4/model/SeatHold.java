package com.example.bookmyshow.module4.model;

import com.example.bookmyshow.module4.enums.HoldStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "seat_holds", indexes = {
        @Index(name = "idx_seat_holds_show_status", columnList = "showId,status"),
        @Index(name = "idx_seat_holds_token", columnList = "holdToken", unique = true)
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatHold {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String holdToken;

    @Column(nullable = false)
    private Integer userId;

    @Column(nullable = false)
    private Integer showId;

    /** Sorted, comma-separated seat numbers held by this session (e.g. "1A,1B"). */
    @Column(nullable = false, length = 255)
    private String seatNumbers;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal seatSubtotal;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HoldStatus status;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    @Version
    private Long version;
}
