package com.almanara.edms.audit.service;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.repository.AuditLogRepository;
import com.almanara.edms.common.entity.BaseEntity;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final AsyncAuditLogWriter asyncAuditLogWriter;
    private final ObjectMapper objectMapper;

    private static final String REDACTED = "[REDACTED]";

    /**
     * Property names (lower-cased) whose values are never written to the audit trail.
     * Applied to every audited request/entity at any depth, so a new secret-bearing field
     * is covered without touching the DTO. Keep in sync with the V16 cleanup migration.
     */
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "newpassword", "passwordhash", "tokenhash", "token",
            "secret", "secretkey", "accesskey", "clientsecret");

    /**
     * Convenience method to log an action with entity details.
     */
    public void logAction(String entityType, String entityId, String action, Object oldValue, Object newValue) {
        AuditLog auditLog = buildAuditLog(entityType, entityId, action, oldValue, newValue);
        asyncAuditLogWriter.save(auditLog);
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
     * Build an AuditLog with current user and IP.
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

        // Current user
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
            auditLog.setUserName(auth.getName());
            // If principal is a custom UserDetails, we could extract user ID
            Object principal = auth.getPrincipal();
            if (principal instanceof com.almanara.edms.security.entity.User user) {
                auditLog.setUserId(user.getId());
            } else if (principal instanceof org.springframework.security.core.userdetails.User) {
                // Try to load user from database? Not needed; we have username.
                // Could set userId as null.
                log.debug("Principal is Spring Security UserDetails, userId not set.");
            }
        }

        // IP Address
        try {
            ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder
                    .getRequestAttributes();
            if (attributes != null) {
                HttpServletRequest request = attributes.getRequest();
                String ip = request.getHeader("X-Forwarded-For");
                if (ip == null || ip.isEmpty()) {
                    ip = request.getRemoteAddr();
                }
                if (ip != null && ip.length() > 45) {
                    ip = ip.substring(0, 45);
                }
                auditLog.setIpAddress(ip);
            }
        } catch (Exception e) {
            // ignore
        }

        return auditLog;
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
    @Transactional(readOnly = true)
    public List<AuditLog> getLogsForEntity(String entityType, String entityId) {
        return auditLogRepository.findByEntityTypeAndEntityId(entityType, entityId);
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> findAll(Pageable pageable) {
        return auditLogRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public AuditLog findById(UUID id) {
        return auditLogRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Audit log not found: " + id));
    }
}