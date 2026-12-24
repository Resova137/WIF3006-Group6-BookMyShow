package com.example.bookmyshow.module3.controller;

import com.example.bookmyshow.module3.api.NotificationAnalyticsService;
import com.example.bookmyshow.module5.api.AuthLoyaltyService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/module3")
public class NotificationAnalyticsController {

        private final NotificationAnalyticsService service;
        private final ObjectProvider<AuthLoyaltyService> authLoyaltyServiceProvider;

        public NotificationAnalyticsController(
                        NotificationAnalyticsService service,
                        ObjectProvider<AuthLoyaltyService> authLoyaltyServiceProvider) {
                this.service = service;
                this.authLoyaltyServiceProvider = authLoyaltyServiceProvider;
        }

        /**
         * Extract the authenticated user ID from the JWT subject.
         */
        private int getAuthenticatedUserId(Authentication authentication) {
                if (authentication == null || authentication.getName() == null) {
                        throw new AccessDeniedException("Authentication is required.");
                }

                try {
                        int userId = Integer.parseInt(authentication.getName());

                        if (userId <= 0) {
                                throw new AccessDeniedException("Invalid authenticated user.");
                        }

                        return userId;
                } catch (NumberFormatException ex) {
                        throw new AccessDeniedException("Invalid authenticated user.");
                }
        }

        /**
         * Require CINEMA_STAFF or a higher role.
         * M5 role hierarchy allows ADMIN as well.
         */
        private int requireStaff(Authentication authentication) {
                int userId = getAuthenticatedUserId(authentication);

                AuthLoyaltyService m5 = authLoyaltyServiceProvider.getIfAvailable();
                if (m5 == null || !m5.hasRole(userId, "CINEMA_STAFF")) {
                        throw new AccessDeniedException(
                                        "You do not have permission to access this endpoint.");
                }

                return userId;
        }

        @PostMapping("/notifications/dispatch")
        public ResponseEntity<Map<String, Object>> dispatch(
                        @RequestBody Map<String, Object> body,
                        Authentication authentication) {

                requireStaff(authentication);

                Object rawUserId = body.get("userId");
                int recipientUserId = 1;

                if (rawUserId != null) {
                        if (!(rawUserId instanceof Number)) {
                                throw new org.springframework.web.server.ResponseStatusException(
                                                org.springframework.http.HttpStatus.BAD_REQUEST,
                                                "userId must be a valid number.");
                        }

                        Number number = (Number) rawUserId;
                        recipientUserId = number.intValue();

                        if (recipientUserId <= 0
                                        || number.doubleValue() != recipientUserId) {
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
                                                recipientUserId, channel, eventType, message));
        }

        @PostMapping("/waitlist/join")
        public ResponseEntity<Map<String, Object>> joinWaitlist(
                        @RequestParam int showId,
                        Authentication authentication) {

                int authenticatedUserId = getAuthenticatedUserId(authentication);

                return ResponseEntity.ok(
                                service.joinWaitlist(authenticatedUserId, showId));
        }

        @PostMapping("/waitlist/notify-release")
        public ResponseEntity<List<Map<String, Object>>> notifyRelease(
                        @RequestParam int showId,
                        @RequestParam int releasedSeatCount,
                        Authentication authentication) {

                requireStaff(authentication);

                return ResponseEntity.ok(
                                service.notifyWaitlistOnSeatRelease(
                                                showId, releasedSeatCount));
        }

        @GetMapping("/analytics/box-office")
        public ResponseEntity<Map<String, Object>> getAnalytics(
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,

                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,

                        @RequestParam(required = false) Integer movieId,
                        @RequestParam(required = false) Integer theaterId,
                        Authentication authentication) {

                requireStaff(authentication);

                return ResponseEntity.ok(
                                service.getBoxOfficeAnalytics(
                                                fromDate, toDate, movieId, theaterId));
        }

        @GetMapping("/analytics/trends")
        public ResponseEntity<Map<String, Object>> getTrends(
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,

                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
                        Authentication authentication) {

                requireStaff(authentication);

                return ResponseEntity.ok(
                                service.getDemandAndCancellationTrends(
                                                fromDate, toDate));
        }

        @GetMapping("/reports/export")
        public ResponseEntity<byte[]> exportReport(
                        @RequestParam(defaultValue = "csv") String format,

                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,

                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
                        Authentication authentication) {

                requireStaff(authentication);

                String normalizedFormat = format == null
                                ? ""
                                : format.trim().toLowerCase(java.util.Locale.ROOT);

                if (!normalizedFormat.equals("csv")
                                && !normalizedFormat.equals("pdf")) {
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