package com.example.bookmyshow.module5.repository;

import com.example.bookmyshow.module5.model.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    List<AuditLog> findByTargetUserIdOrderByCreatedAtDescIdDesc(Integer targetUserId);
}
