// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * M2.5 How much of one day's opening hours a hall spends screening films.
 * Utilisation = screening minutes / opening minutes x 100. Cancelled shows are left out.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HallUtilisationResponse {

    private int theaterId;
    private String theaterName;
    private LocalDate date;

    /** Opening hours, e.g. "09:00-24:00". */
    private String openingHours;
    private int openingMinutes;

    private int showCount;
    private int cancelledShows;

    private int screeningMinutes;
    private int cleaningMinutes;
    private int idleMinutes;

    /** 0 to 100, one decimal place. */
    private double utilisationPercent;
    /** Average occupancy of the day's shows, 0 to 100. */
    private double averageOccupancyPercent;

    private List<ShowLine> shows;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ShowLine {
        private int showId;
        private String movieName;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private double occupancyPercent;
    }
}
