package com.example.bookmyshow.module1.model;

import com.example.bookmyshow.module1.enums.AlertStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** M1.4 Proof that a customer was alerted about a movie. The unique rule means it can only happen once. */
@Entity
@Table(name = "now_showing_alerts", uniqueConstraints = @UniqueConstraint(columnNames = {"userId", "movieId"}))
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NowShowingAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer userId;

    @Column(nullable = false)
    private Integer movieId;

    @Column(nullable = false, length = 255)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AlertStatus status;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
