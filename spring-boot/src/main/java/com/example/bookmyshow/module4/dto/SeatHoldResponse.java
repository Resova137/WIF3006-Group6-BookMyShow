package com.example.bookmyshow.module4.dto;

import com.example.bookmyshow.module4.enums.HoldStatus;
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
public class SeatHoldResponse {
    private String holdToken;
    private Integer userId;
    private Integer showId;
    private String movieName;
    private String theaterName;
    private List<String> seatNumbers;
    private BigDecimal seatSubtotal;
    private HoldStatus status;
    private LocalDateTime createdAt;
    private LocalDateTime expiresAt;
    private long remainingSeconds;
    private String message;
}
