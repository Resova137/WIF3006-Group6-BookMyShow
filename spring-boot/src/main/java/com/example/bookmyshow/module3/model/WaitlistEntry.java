package com.example.bookmyshow.module3.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "m3_waitlist_entries")
public class WaitlistEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int userId;
    private int showId;
    private String status; // WAITING, NOTIFIED
    private LocalDateTime joinedAt;
    private LocalDateTime notifiedAt;

    public WaitlistEntry() {}

    public WaitlistEntry(int userId, int showId) {
        this.userId = userId;
        this.showId = showId;
        this.status = "WAITING";
        this.joinedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public int getUserId() { return userId; }
    public int getShowId() { return showId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getJoinedAt() { return joinedAt; }
    public LocalDateTime getNotifiedAt() { return notifiedAt; }
    public void setNotifiedAt(LocalDateTime notifiedAt) { this.notifiedAt = notifiedAt; }
}