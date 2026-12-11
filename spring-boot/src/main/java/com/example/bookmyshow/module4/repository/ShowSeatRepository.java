package com.example.bookmyshow.module4.repository;

import com.example.bookmyshow.Models.ShowSeat;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ShowSeatRepository extends JpaRepository<ShowSeat, Integer> {

    List<ShowSeat> findByShowIdOrderBySeatNoAsc(Integer showId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ShowSeat s WHERE s.show.id = :showId AND s.seatNo IN :seatNos ORDER BY s.seatNo ASC")
    List<ShowSeat> findByShowIdAndSeatNoInForUpdate(@Param("showId") Integer showId,
                                                    @Param("seatNos") Collection<String> seatNos);
}
