package com.example.bookmyshow.module4.repository;

import com.example.bookmyshow.module4.enums.HoldStatus;
import com.example.bookmyshow.module4.model.SeatHold;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface SeatHoldRepository extends JpaRepository<SeatHold, Long> {

    Optional<SeatHold> findByHoldToken(String holdToken);

    List<SeatHold> findByShowIdAndStatus(Integer showId, HoldStatus status);

    List<SeatHold> findByStatusAndExpiresAtLessThanEqual(HoldStatus status, LocalDateTime cutoff);
}
