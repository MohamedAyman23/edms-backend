package com.almanara.edms.audit.service;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.repository.AuditLogRepository;
import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.security.principal.AppUserPrincipal;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;

    private static final String REDACTED = "[REDACTED]";

    static final int MAX_ENTITY_LOGS = 500;

    /**
     * Property names (lower-cased) whose values are never written to the audit trail.
     * Applied to every audited request/entity at any depth, so a new secret-bearing field
     * is covered without touching the DTO. Keep in sync with the V16 cleanup migration.
     */
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "newpassword", "passwordhash", "tokenhash", "token",
            "secret", "secretkey", "accesskey", "clientsecret");

    /**
     * Logs an action by the authenticated caller. The row is written synchronously: inside the caller's
     * transaction it commits or rolls back with the change it records, and a write failure fails that
     * transaction (fail-closed). Without a transaction it is saved in its own.
     */
    public void logAction(String entityType, String entityId, String action, Object oldValue, Object newValue) {
        AuditLog auditLog = buildAuditLog(entityType, entityId, action, oldValue, newValue);
        applyCurrentActor(auditLog);
        auditLogRepository.save(auditLog);
    }

    /**
     * Logs a security event for an explicit actor (both null for an anonymous one, e.g. a failed login),
     * ignoring the security context. Transaction handling as in {@link #logAction}.
     */
    public void logSecurityEvent(String entityType, String entityId, String action, UUID actorId, String actorName,
            Object details) {
        auditLogRepository.save(buildSecurityEvent(entityType, entityId, action, actorId, actorName, details));
    }

    /**
     * Like {@link #logSecurityEvent}, but always in a new transaction, so the row survives a rollback of the
     * caller (e.g. the exception that reports refresh-token reuse).
     */
    public void logSecurityEventInNewTransaction(String entityType, String entityId, String action, UUID actorId,
            String actorName, Object details) {
        AuditLog auditLog = buildSecurityEvent(entityType, entityId, action, actorId, actorName, details);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status -> auditLogRepository.save(auditLog));
    }

    /**
     * Log an action for an entity that extends BaseEntity.
     */
    public void logAction(BaseEntity entity, String action, Object oldValue, Object newValue) {
        String entityType = entity.getClass().getSimpleName();
        String entityId = entity.getId().toString();
        logAction(entityType, entityId, action, oldValue, newValue);
    }

    /**
     * Log a simple action without old/new values.
     */
    public void logAction(String entityType, String entityId, String action) {
        logAction(entityType, entityId, action, null, null);
    }

    /**
     * Build an AuditLog with the request IP; the actor is applied by the caller.
     */
    private AuditLog buildAuditLog(String entityType, String entityId, String action, Object oldValue,
            Object newValue) {
        AuditLog auditLog = new AuditLog();
        auditLog.setEntityType(entityType);
        auditLog.setEntityId(entityId);
        auditLog.setAction(action);

        try {
            if (oldValue != null) {
                auditLog.setOldValue(toRedactedJson(oldValue));
            }
            if (newValue != null) {
                auditLog.setNewValue(toRedactedJson(newValue));
            }
        } catch (JacksonException e) {
            log.warn("Failed to serialize audit values: {}", e.getMessage());
        }

        // IP of the TCP peer only: X-Forwarded-For is client-controlled. Trusting a proxy is configured
        // separately (server.forward-headers-strategy), which then makes getRemoteAddr() the real client.
        ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            String ip = attributes.getRequest().getRemoteAddr();
            if (ip != null && ip.length() > 45) {
                ip = ip.substring(0, 45);
            }
            auditLog.setIpAddress(ip);
        }

        return auditLog;
    }

    private AuditLog buildSecurityEvent(String entityType, String entityId, String action, UUID actorId,
            String actorName, Object details) {
        AuditLog auditLog = buildAuditLog(entityType, entityId, action, null, details);
        auditLog.setUserId(actorId);
        auditLog.setUserName(actorName);
        return auditLog;
    }

    private static void applyCurrentActor(AuditLog auditLog) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
            auditLog.setUserName(auth.getName());
            if (auth.getPrincipal() instanceof AppUserPrincipal principal) {
                auditLog.setUserId(principal.getId());
            }
        }
    }

    /** Serializes {@code value} with every {@link #SENSITIVE_KEYS} property value replaced by a marker. */
    private String toRedactedJson(Object value) {
        JsonNode tree = objectMapper.valueToTree(value);
        redact(tree);
        return objectMapper.writeValueAsString(tree);
    }

    private static void redact(JsonNode node) {
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            for (String name : List.copyOf(object.propertyNames())) {
                if (SENSITIVE_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                    object.put(name, REDACTED);
                } else {
                    redact(object.get(name));
                }
            }
        } else if (node.isArray()) {
            for (JsonNode element : node) {
                redact(element);
            }
        }
    }

    // Query methods
    /** The newest {@link #MAX_ENTITY_LOGS} rows of the entity's trail, newest first. */
    @Transactional(readOnly = true)
    public List<AuditLog> getLogsForEntity(String entityType, String entityId) {
        return auditLogRepository.findByEntityTypeAndEntityId(entityType, entityId,
                PageRequest.of(0, MAX_ENTITY_LOGS, Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> findAll(Pageable pageable) {
        return auditLogRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public AuditLog findById(UUID id) {
        return auditLogRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Audit log", id));
    }
}