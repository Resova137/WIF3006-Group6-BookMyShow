package com.example.bookmyshow.module1.repository;

import com.example.bookmyshow.module4.enums.BookingStatus;
import com.example.bookmyshow.module4.model.BookingOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Read-only look-up of Module 4 bookings. Module 1 never changes them. */
public interface CustomerBookingRepository extends JpaRepository<BookingOrder, Long> {

    List<BookingOrder> findByUserIdAndStatus(Integer userId, BookingStatus status);
}
