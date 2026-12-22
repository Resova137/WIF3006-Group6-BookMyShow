package com.example.bookmyshow.module5.model;

import com.example.bookmyshow.module5.enums.AuditAction;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Append-only account activity audit record (M5.5). Never contains passwords, hashes or tokens. */
@Entity
@Table(name = "m5_audit_logs",
        indexes = @Index(name = "idx_m5_audit_target_user", columnList = "target_user_id"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target_user_id", nullable = false)
    private Integer targetUserId;

    /** User who performed the action; null for self-service or peer-module/system actions. */
    private Integer actorUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AuditAction action;

    @Column(length = 255)
    private String details;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
