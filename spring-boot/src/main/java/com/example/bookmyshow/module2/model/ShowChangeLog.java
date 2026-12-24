// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.model;

import com.example.bookmyshow.module2.enums.ShowChangeType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * M2.4 Record of a show being cancelled or rescheduled by the cinema, owned by Module 2.
 * A show counts as cancelled once it has a CANCELLED record (it then no longer blocks the hall,
 * and all its seats are reported as blocked so Module 4 refuses new holds).
 */
@Entity
@Table(name = "show_change_logs", indexes = {
        @Index(name = "idx_show_change_logs_show", columnList = "showId,changeType")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShowChangeLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer showId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ShowChangeType changeType;

    @Column(nullable = false)
    private LocalDateTime oldStartTime;

    /** Only for RESCHEDULED. */
    private LocalDateTime newStartTime;

    @Column(length = 255)
    private String reason;

    private int affectedBookings;
    private int refundsIssued;
    private int refundFailures;
    private int notificationsSent;

    private Integer requestedByUserId;

    @Column(nullable = false)
    private LocalDateTime changedAt;
}
