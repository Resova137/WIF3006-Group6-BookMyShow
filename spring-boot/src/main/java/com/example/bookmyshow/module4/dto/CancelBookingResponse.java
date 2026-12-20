package com.example.bookmyshow.module4.dto;

import com.example.bookmyshow.module4.enums.BookingStatus;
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
public class CancelBookingResponse {
    private String bookingReference;
    private BookingStatus status;
    private long hoursBeforeShow;
    private String refundTierLabel;
    private int refundPercent;
    private boolean cinemaInitiated;
    private BigDecimal totalPaidBasis;
    private BigDecimal refundAmount;
    private String refundReference;
    private List<String> releasedSeats;
    private boolean seatsFoodFlagReset;
    private LocalDateTime cancelledAt;
    private String message;
}
