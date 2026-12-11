package com.example.bookmyshow.module4.dto;

import com.example.bookmyshow.Enums.SeatType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatStatusDto {
    private String seatNo;
    private SeatType seatType;
    private int price;
    private boolean available;
    private boolean held;
    private boolean foodAttached;
    private String displayState; // AVAILABLE, HELD, BOOKED
}
