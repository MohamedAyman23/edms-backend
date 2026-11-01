package com.almanara.edms.audit.repository;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.common.repository.BaseRepository;

import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface AuditLogRepository extends BaseRepository<AuditLog, UUID> {
    List<AuditLog> findByEntityTypeAndEntityId(String entityType, String entityId);

    /** One bounded slice of an entity's trail; the caller sets the size and the order. */
    List<AuditLog> findByEntityTypeAndEntityId(String entityType, String entityId, Pageable pageable);
}