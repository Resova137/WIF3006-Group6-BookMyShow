package com.example.bookmyshow.module1.repository;

import com.example.bookmyshow.module1.model.WatchlistEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WatchlistRepository extends JpaRepository<WatchlistEntry, Long> {

    Optional<WatchlistEntry> findByUserIdAndMovieId(Integer userId, Integer movieId);

    List<WatchlistEntry> findByUserIdOrderByAddedAtDesc(Integer userId);

    List<WatchlistEntry> findByAlertOnTrue();
}
