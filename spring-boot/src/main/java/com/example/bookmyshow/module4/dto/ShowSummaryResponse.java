package com.example.bookmyshow.module4.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShowSummaryResponse {
    private Integer showId;
    private String movieName;
    private String theaterName;
    private String location;
    private LocalDateTime showDateTime;
    private long hoursUntilShow;
    private String expectedRefundTier;
    private List<SeatStatusDto> seats;
}
