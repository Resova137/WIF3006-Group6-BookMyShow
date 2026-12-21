package com.example.bookmyshow.module2.controller;

import com.example.bookmyshow.module2.dto.ScheduleCheckResponse;
import com.example.bookmyshow.module2.dto.ScheduleShowRequest;
import com.example.bookmyshow.module2.dto.ScheduledShowResponse;
import com.example.bookmyshow.module2.service.HallOperationsServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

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
}
