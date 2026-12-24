package com.example.bookmyshow.module5;

import com.example.bookmyshow.module5.enums.AuditAction;
import com.example.bookmyshow.module5.model.AuditLog;
import com.example.bookmyshow.module5.repository.AuditLogRepository;
import com.example.bookmyshow.module5.service.AuditLogService;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A real {@link AuditLogService} over a mocked repository interface that keeps every saved row in memory.
 * Only interfaces are mocked, so the unit tests run on any JDK from 17 upwards (Mockito's inline mock maker
 * bundled with Spring Boot 3.1 cannot mock concrete classes on JDK 25+).
 */
final class RecordingAuditLog {

    final List<AuditLog> saved = new ArrayList<>();
    final AuditLogService service;

    RecordingAuditLog(Clock clock) {
        AuditLogRepository repository = mock(AuditLogRepository.class);
        when(repository.save(any(AuditLog.class))).thenAnswer(inv -> {
            AuditLog log = inv.getArgument(0);
            saved.add(log);
            return log;
        });
        service = new AuditLogService(repository, clock);
    }

    /** True if exactly one matching record exists; details are compared only when not null. */
    boolean has(int target, Integer actor, AuditAction action, String details) {
        return saved.stream().filter(a -> a.getTargetUserId() == target
                && Objects.equals(a.getActorUserId(), actor)
                && a.getAction() == action
                && (details == null || details.equals(a.getDetails()))).count() == 1;
    }

    boolean hasActionContaining(int target, AuditAction action, String fragment) {
        return saved.stream().anyMatch(a -> a.getTargetUserId() == target && a.getAction() == action
                && a.getDetails() != null && a.getDetails().contains(fragment));
    }
}
