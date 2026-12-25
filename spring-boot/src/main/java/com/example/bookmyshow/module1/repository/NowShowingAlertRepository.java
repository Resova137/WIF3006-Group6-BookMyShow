package com.example.bookmyshow.module1.repository;

import com.example.bookmyshow.module1.model.NowShowingAlert;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NowShowingAlertRepository extends JpaRepository<NowShowingAlert, Long> {

    Optional<NowShowingAlert> findByUserIdAndMovieId(Integer userId, Integer movieId);

    List<NowShowingAlert> findByUserIdOrderByCreatedAtDesc(Integer userId);
}
