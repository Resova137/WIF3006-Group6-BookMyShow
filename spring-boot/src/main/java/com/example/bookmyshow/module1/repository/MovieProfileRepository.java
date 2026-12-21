package com.example.bookmyshow.module1.repository;

import com.example.bookmyshow.module1.model.MovieProfile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MovieProfileRepository extends JpaRepository<MovieProfile, Integer> {
}
