package com.example.bookmyshow.module5.dto;

import com.example.bookmyshow.module5.enums.AuditAction;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditLogResponse {
    private Long id;
    private Integer targetUserId;
    private Integer actorUserId;
    private AuditAction action;
    private String details;
    private LocalDateTime createdAt;
}
