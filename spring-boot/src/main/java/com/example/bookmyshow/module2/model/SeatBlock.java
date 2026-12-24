// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.model;

import com.example.bookmyshow.module2.enums.BlockReason;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * M2.2 A seat taken off sale for one show (maintenance or VIP), owned by Module 2.
 * Rows are never deleted: unblocking sets active = false, so the table doubles as an audit trail.
 * Module 4 asks Module 2 (isSeatBlocked) before holding a seat; ShowSeat itself is not changed.
 */
@Entity
@Table(name = "seat_blocks", indexes = {
        @Index(name = "idx_seat_blocks_show_active", columnList = "showId,active")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeatBlock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer showId;

    @Column(nullable = false, length = 16)
    private String seatNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BlockReason reason;

    @Column(length = 255)
    private String note;

    /** true while the seat is blocked; false once it has been unblocked. */
    @Column(nullable = false)
    private boolean active;

    private Integer blockedByUserId;

    @Column(nullable = false)
    private LocalDateTime blockedAt;

    private Integer unblockedByUserId;

    private LocalDateTime unblockedAt;
}
