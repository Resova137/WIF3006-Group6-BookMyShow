package com.example.bookmyshow.module1.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** A movie saved by a customer. */
@Entity
@Table(name = "watchlist_entries", uniqueConstraints = @UniqueConstraint(columnNames = {"userId", "movieId"}))
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WatchlistEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer userId;

    @Column(nullable = false)
    private Integer movieId;

    /** Only true if the movie was still coming soon when it was saved. */
    @Column(nullable = false)
    private boolean alertOn;

    @Column(nullable = false)
    private LocalDateTime addedAt;
}
