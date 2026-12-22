package com.example.bookmyshow.module1.repository;

import com.example.bookmyshow.module1.model.Review;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    boolean existsByUserIdAndMovieId(Integer userId, Integer movieId);

    List<Review> findByMovieIdOrderByCreatedAtDesc(Integer movieId);
}
