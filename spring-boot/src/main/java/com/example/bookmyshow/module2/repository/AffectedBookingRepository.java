// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.repository;

import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.model.BookingOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * M2.4 Read-only look-up of Module 4 bookings for a show ("How to read bookings" in the group plan:
 * use BookingOrder, not Ticket). Module 2 never changes bookings itself; refunds go through Module 4.
 */
public interface AffectedBookingRepository extends JpaRepository<BookingOrder, Long> {

    List<BookingOrder> findByShowIdAndStatusOrderByCreatedAtAsc(Integer showId, BookingStatus status);
}
