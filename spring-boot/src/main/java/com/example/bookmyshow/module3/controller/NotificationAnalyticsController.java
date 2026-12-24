package com.example.bookmyshow.module3.controller;

import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/module3")
public class NotificationAnalyticsController {

    private final NotificationAnalyticsService service;

    public NotificationAnalyticsController(NotificationAnalyticsService service) {
        this.service = service;
    }

    @PostMapping("/notifications/dispatch")
    public ResponseEntity<Map<String, Object>> dispatch(
            @RequestBody Map<String, Object> body) {

        Object rawUserId = body.get("userId");
        int userId = 1;

        if (rawUserId != null) {
            if (!(rawUserId instanceof Number)) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST,
                        "userId must be a valid number.");
            }

            Number number = (Number) rawUserId;
            userId = number.intValue();

            if (userId <= 0 || number.doubleValue() != userId) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST,
                        "userId must be a positive integer.");
            }
        }

        String channel = body.get("channel") == null
                ? "IN_APP"
                : String.valueOf(body.get("channel"));

        String eventType = body.get("eventType") == null
                ? "GENERAL"
                : String.valueOf(body.get("eventType"));

        String message = body.get("message") == null
                ? ""
                : String.valueOf(body.get("message"));

        return ResponseEntity.ok(
                service.dispatchSimulatedNotification(
                        userId, channel, eventType, message));
    }

    @PostMapping("/waitlist/join")
    public ResponseEntity<Map<String, Object>> joinWaitlist(@RequestParam int userId, @RequestParam int showId) {
        return ResponseEntity.ok(service.joinWaitlist(userId, showId));
    }

    @PostMapping("/waitlist/notify-release")
    public ResponseEntity<List<Map<String, Object>>> notifyRelease(@RequestParam int showId,
            @RequestParam int releasedSeatCount) {
        return ResponseEntity.ok(service.notifyWaitlistOnSeatRelease(showId, releasedSeatCount));
    }

    @GetMapping("/analytics/box-office")
    public ResponseEntity<Map<String, Object>> getAnalytics(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) Integer movieId,
            @RequestParam(required = false) Integer theaterId) {
        return ResponseEntity.ok(service.getBoxOfficeAnalytics(fromDate, toDate, movieId, theaterId));
    }

    @GetMapping("/analytics/trends")
    public ResponseEntity<Map<String, Object>> getTrends(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return ResponseEntity.ok(service.getDemandAndCancellationTrends(fromDate, toDate));
    }

    @GetMapping("/reports/export")
    public ResponseEntity<byte[]> exportReport(
            @RequestParam(defaultValue = "csv") String format,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {

        String normalizedFormat = format == null
                ? ""
                : format.trim().toLowerCase(java.util.Locale.ROOT);

        if (!normalizedFormat.equals("csv") && !normalizedFormat.equals("pdf")) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Unsupported export format. Please use csv or pdf.");
        }

        byte[] data = service.exportBoxOfficeReport(
                normalizedFormat, fromDate, toDate);

        boolean isPdf = normalizedFormat.equals("pdf");

        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=box-office-report."
                                + normalizedFormat)
                .contentType(isPdf
                        ? MediaType.APPLICATION_PDF
                        : MediaType.parseMediaType("text/csv"))
                .body(data);
    }
}