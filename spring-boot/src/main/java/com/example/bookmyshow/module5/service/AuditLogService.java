package com.example.bookmyshow.module5.service;

import com.example.bookmyshow.module5.dto.AuditLogResponse;
import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.model.AuditLog;
import com.example.bookmyshow.module5.repository.AuditLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/** Writes and reads the append-only account audit trail (M5.5). Records are never updated or deleted. */
@Service
public class AuditLogService {

    private static final int MAX_DETAILS = 255;

    private final AuditLogRepository auditLogRepository;
    private final Clock clock;

    public AuditLogService(AuditLogRepository auditLogRepository, Clock clock) {
        this.auditLogRepository = auditLogRepository;
        this.clock = clock;
    }

    /** Joins the caller's transaction so the audit row commits or rolls back with the change it describes. */
    @Transactional
    public void record(int targetUserId, Integer actorUserId, AuditAction action, String details) {
        String safeDetails = details == null ? null
                : (details.length() > MAX_DETAILS ? details.substring(0, MAX_DETAILS) : details);
        auditLogRepository.save(AuditLog.builder()
                .targetUserId(targetUserId)
                .actorUserId(actorUserId)
                .action(action)
                .details(safeDetails)
                .createdAt(LocalDateTime.now(clock))
                .build());
    }

    @Transactional(readOnly = true)
    public List<AuditLogResponse> findForUser(int userId) {
        return auditLogRepository.findByTargetUserIdOrderByCreatedAtDescIdDesc(userId).stream()
                .map(Module5Mapper::toAuditLogResponse)
                .toList();
    }
}
