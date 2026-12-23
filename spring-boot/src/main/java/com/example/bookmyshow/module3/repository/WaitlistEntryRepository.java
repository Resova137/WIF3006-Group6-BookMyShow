package com.example.bookmyshow.module3.repository;

import com.example.bookmyshow.module3.model.WaitlistEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface WaitlistEntryRepository extends JpaRepository<WaitlistEntry, Long> {
    Optional<WaitlistEntry> findByUserIdAndShowIdAndStatus(int userId, int showId, String status);
    List<WaitlistEntry> findByShowIdAndStatusOrderByJoinedAtAsc(int showId, String status);
}