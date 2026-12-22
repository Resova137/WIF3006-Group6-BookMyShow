package com.example.bookmyshow.module1.model;

import com.example.bookmyshow.module1.enums.AgeRating;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Extra movie details owned by Module 1, kept apart so the shared Movie entity stays unchanged. */
@Entity
@Table(name = "movie_profiles")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MovieProfile {

    @Id
    private Integer movieId;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private AgeRating ageRating;

    private LocalDateTime showingUntil;
}
