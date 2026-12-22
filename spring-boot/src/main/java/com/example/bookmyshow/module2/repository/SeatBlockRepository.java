// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.repository;

import com.example.bookmyshow.module2.model.SeatBlock;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** M2.2 Seat blocks per show. */
public interface SeatBlockRepository extends JpaRepository<SeatBlock, Long> {

    /** Seats currently blocked for a show. */
    List<SeatBlock> findByShowIdAndActiveTrue(Integer showId);

    boolean existsByShowIdAndSeatNoAndActiveTrue(Integer showId, String seatNo);

    /** Full block and unblock history for a show, newest first. */
    List<SeatBlock> findByShowIdOrderByBlockedAtDesc(Integer showId);
}
