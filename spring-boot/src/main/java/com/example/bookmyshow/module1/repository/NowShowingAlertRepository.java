package com.example.bookmyshow.module1.repository;

import com.example.bookmyshow.module1.model.NowShowingAlert;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface NowShowingAlertRepository extends JpaRepository<NowShowingAlert, Long> {

    boolean existsByUserIdAndMovieId(Integer userId, Integer movieId);

    List<NowShowingAlert> findByUserIdOrderByCreatedAtDesc(Integer userId);
}
