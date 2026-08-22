package com.almanara.edms.audit.controller;

import com.almanara.edms.audit.dto.AuditLogResponse;
import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.mapper.AuditLogMapper;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.dto.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit-logs")
@RequiredArgsConstructor
public class AuditLogController {

    private final AuditLogService auditLogService;
    private final AuditLogMapper auditLogMapper;

    @GetMapping
    @PreAuthorize("hasAuthority('AUDIT_READ')")
    public ResponseEntity<PageResponse<AuditLogResponse>> list(@PageableDefault(size = 20) Pageable pageable) {
        Page<AuditLog> page = auditLogService.findAll(pageable);
        Page<AuditLogResponse> responsePage = page.map(auditLogMapper::toResponse);
        return ResponseEntity.ok(PageResponse.from(responsePage));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('AUDIT_READ')")
    public ResponseEntity<AuditLogResponse> getById(@PathVariable UUID id) {
        AuditLog log = auditLogService.findById(id);
        return ResponseEntity.ok(auditLogMapper.toResponse(log));
    }

    @GetMapping("/entity/{entityType}/{entityId}")
    @PreAuthorize("hasAuthority('AUDIT_READ')")
    public ResponseEntity<List<AuditLogResponse>> getByEntity(@PathVariable String entityType, @PathVariable String entityId) {
        List<AuditLog> logs = auditLogService.getLogsForEntity(entityType, entityId);
        List<AuditLogResponse> responses = logs.stream().map(auditLogMapper::toResponse).toList();
        return ResponseEntity.ok(responses);
    }
}