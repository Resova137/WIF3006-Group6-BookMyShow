package com.example.bookmyshow.module4.repository;

import com.example.bookmyshow.module4.model.BookingOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BookingOrderRepository extends JpaRepository<BookingOrder, Long> {

    Optional<BookingOrder> findByBookingReference(String bookingReference);

    List<BookingOrder> findAllByOrderByCreatedAtDesc();
}
