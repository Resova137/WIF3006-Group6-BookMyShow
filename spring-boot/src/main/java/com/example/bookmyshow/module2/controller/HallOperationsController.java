package com.example.bookmyshow.module2.controller;

import com.example.bookmyshow.module2.dto.HallUtilisationResponse;
import com.example.bookmyshow.module2.dto.OccupancyResponse;
import com.example.bookmyshow.module2.dto.PriceQuoteResponse;
import com.example.bookmyshow.module2.dto.ScheduleCheckResponse;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ScheduledShowResponse;
import com.example.bookmyshow.module2.dto.SeatBlockRequest;
import com.example.bookmyshow.module2.dto.SeatBlockResponse;
import com.example.bookmyshow.module2.dto.SeatMapResponse;
import com.example.bookmyshow.module2.dto.ShowCancelRequest;
import com.example.bookmyshow.module2.dto.ShowChangeResponse;
import com.example.bookmyshow.module2.dto.ShowRescheduleRequest;
import com.example.bookmyshow.module2.model.SeatBlock;
import com.example.bookmyshow.module2.model.ShowChangeLog;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/module2")
@Tag(name = "Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing",
        description = "Elysia Yung Shi Xi (23004935) — M2.1 Showtime Conflict & Cleaning Buffer, M2.2 Seat Blocking, "
                + "M2.3 Dynamic Pricing, M2.4 Cancel/Reschedule, M2.5 Hall Occupancy")
public class HallOperationsController {

    private final HallOperationsServiceImpl hallOperationsService;

    public HallOperationsController(HallOperationsServiceImpl hallOperationsService) {
        this.hallOperationsService = hallOperationsService;
    }

    @PostMapping("/schedule/check")
    @Operation(summary = "M2.1 Check a proposed showtime for clashes in the hall (including the cleaning gap); saves nothing")
    public ScheduleCheckResponse checkSchedule(@Valid @RequestBody ScheduleShowRequest request) {
        return hallOperationsService.checkSchedule(request);
    }

    @PostMapping("/shows")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "M2.1 Schedule a show with clash validation (409 on clash) and create its seats at base prices")
    public ScheduledShowResponse scheduleShow(@Valid @RequestBody ScheduleShowRequest request) {
        return hallOperationsService.scheduleShow(request);
    }

    @GetMapping("/theaters/{theaterId}/schedule")
    @Operation(summary = "M2.1 List a hall's shows on a date with end times and cleaning gaps")
    public List<ScheduledShowResponse> getHallSchedule(
            @PathVariable int theaterId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return hallOperationsService.getHallSchedule(theaterId, date);
    }

    @GetMapping("/shows/{showId}/seat-map")
    @Operation(summary = "M2.2 Seat map with each seat's state: AVAILABLE, HELD, BOOKED, BLOCKED_MAINTENANCE or BLOCKED_VIP")
    public SeatMapResponse getSeatMap(@PathVariable int showId) {
        return hallOperationsService.getSeatMap(showId);
    }

    @PostMapping("/shows/{showId}/seat-blocks")
    @Operation(summary = "M2.2 Block (maintenance/VIP) or unblock seats; all-or-nothing, refuses booked or held seats")
    public SeatBlockResponse changeSeatBlocks(@PathVariable int showId, @Valid @RequestBody SeatBlockRequest request) {
        return hallOperationsService.changeSeatBlocks(showId, request);
    }

    @GetMapping("/shows/{showId}/seat-blocks/history")
    @Operation(summary = "M2.2 Block and unblock history for a show (audit trail), newest first")
    public List<SeatBlock> getSeatBlockHistory(@PathVariable int showId) {
        return hallOperationsService.getSeatBlockHistory(showId);
    }

    @GetMapping("/pricing/quote")
    @Operation(summary = "M2.3 Dynamic price for one seat with the rules applied (bookingTime optional, defaults to now)")
    public PriceQuoteResponse getPriceQuote(
            @RequestParam int showId,
            @RequestParam String seatNo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime bookingTime) {
        return hallOperationsService.getPriceQuote(showId, seatNo, bookingTime);
    }

    @GetMapping("/pricing/rules")
    @Operation(summary = "M2.3 Pricing rules currently in force (weekend, peak hours, early bird, limits, rounding)")
    public Map<String, Object> getPricingRules() {
        return hallOperationsService.getPricingRules();
    }

    @GetMapping("/shows/{showId}/affected-bookings")
    @Operation(summary = "M2.4 Booking references of the confirmed bookings for a show")
    public List<String> detectAffectedBookings(@PathVariable int showId) {
        return hallOperationsService.detectAffectedBookings(showId);
    }

    @PostMapping("/shows/{showId}/cancel")
    @Operation(summary = "M2.4 Cinema cancels a show: frees the hall, fully refunds every booking via Module 4, alerts customers via Module 3")
    public ShowChangeResponse cancelShow(@PathVariable int showId, @Valid @RequestBody ShowCancelRequest request) {
        return hallOperationsService.cancelShow(showId, request);
    }

    @PostMapping("/shows/{showId}/reschedule")
    @Operation(summary = "M2.4 Cinema moves a show to a new time (clash-checked, ignoring its own old slot) and alerts customers")
    public ShowChangeResponse rescheduleShow(@PathVariable int showId, @Valid @RequestBody ShowRescheduleRequest request) {
        return hallOperationsService.rescheduleShow(showId, request);
    }

    @GetMapping("/shows/{showId}/changes")
    @Operation(summary = "M2.4 Cancellation and rescheduling history for a show, newest first")
    public List<ShowChangeLog> getShowChanges(@PathVariable int showId) {
        return hallOperationsService.getShowChanges(showId);
    }

    @GetMapping("/shows/{showId}/occupancy")
    @Operation(summary = "M2.5 Show occupancy: booked / sellable seats (blocked seats excluded), level and confirmed revenue")
    public OccupancyResponse getOccupancy(@PathVariable int showId) {
        return hallOperationsService.getOccupancy(showId);
    }

    @GetMapping("/theaters/{theaterId}/utilisation")
    @Operation(summary = "M2.5 Hall utilisation for a day: screening minutes / opening minutes, plus average occupancy")
    public HallUtilisationResponse getHallUtilisation(
            @PathVariable int theaterId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return hallOperationsService.getHallUtilisation(theaterId, date);
    }

    @GetMapping("/overview")
    @Operation(summary = "Demo page support: halls, movies and shows (with status) for drop-down lists")
    public Map<String, Object> getOverview() {
        return hallOperationsService.getOverview();
    }
}
