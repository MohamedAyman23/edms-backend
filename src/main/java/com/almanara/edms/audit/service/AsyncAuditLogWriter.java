package com.almanara.edms.audit.service;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns the actual audit-log persistence, as a bean separate from
 * AuditLogService. This is required, not stylistic: @Async only takes
 * effect on calls that cross a Spring proxy boundary. AuditLogService
 * previously called saveAuditLog() on itself (this.saveAuditLog(...)),
 * which silently bypassed the proxy — @Async was never actually applying,
 * and every audit write was happening synchronously, on the calling
 * request thread, for every create/update/delete/purge in the system.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AsyncAuditLogWriter {

    private final AuditLogRepository auditLogRepository;

    @Async("auditLogExecutor")
    @Transactional
    public void save(AuditLog auditLog) {
        try {
            auditLogRepository.save(auditLog);
        } catch (RuntimeException e) {
            // Audit failures must never surface to the caller or affect the
            // business transaction that triggered them — this already
            // returned to the caller by the time this runs.
            log.error("Failed to persist audit log for {} {}: {}",
                    auditLog.getEntityType(), auditLog.getEntityId(), e.getMessage());
        }
    }
}