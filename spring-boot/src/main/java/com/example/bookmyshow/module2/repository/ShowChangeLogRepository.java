// Module 2: Hall Operations, Smart Scheduling & Dynamic Pricing — Elysia Yung Shi Xi (23004935)
package com.example.bookmyshow.module2.repository;

import com.example.bookmyshow.module2.enums.ShowChangeType;
import com.example.bookmyshow.module2.model.ShowChangeLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** M2.4 Cancellation and rescheduling history. */
public interface ShowChangeLogRepository extends JpaRepository<ShowChangeLog, Long> {

    boolean existsByShowIdAndChangeType(Integer showId, ShowChangeType changeType);

    List<ShowChangeLog> findByShowIdOrderByChangedAtDesc(Integer showId);
}
