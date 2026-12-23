package com.example.bookmyshow.module3.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "m3_notification_logs")
public class NotificationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int userId;
    private String channel;     // EMAIL or IN_APP
    private String eventType;   // e.g. SEAT_RELEASE, NOW_SHOWING, SHOW_CANCELLED
    @Column(length = 1000)
    private String message;
    private String status;      // SIMULATED_SENT
    private LocalDateTime createdAt;

    public NotificationLog() {}

    public NotificationLog(int userId, String channel, String eventType, String message, String status) {
        this.userId = userId;
        this.channel = channel;
        this.eventType = eventType;
        this.message = message;
        this.status = status;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public int getUserId() { return userId; }
    public String getChannel() { return channel; }
    public String getEventType() { return eventType; }
    public String getMessage() { return message; }
    public String getStatus() { return status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}