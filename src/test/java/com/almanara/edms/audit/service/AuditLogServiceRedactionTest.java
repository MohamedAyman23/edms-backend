package com.almanara.edms.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.repository.AuditLogRepository;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.entity.User;

import tools.jackson.databind.json.JsonMapper;

/** AUTH-01: secrets must never reach audit_logs.old_value / new_value. */
class AuditLogServiceRedactionTest {

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private AuditLogService service;

    @BeforeEach
    void setUp() {
        service = new AuditLogService(repository, JsonMapper.builder().build(), mock(PlatformTransactionManager.class));
    }

    @Test
    void userRequestPasswordIsNotStored() {
        UserRequest request = new UserRequest("jane", "jane@example.test", "S3cret-Passw0rd!", "Jane Doe",
                null, null);

        AuditLog saved = log("User", null, request);

        assertThat(saved.getNewValue()).doesNotContain("S3cret-Passw0rd!");
        assertThat(saved.getNewValue()).contains("\"password\":\"[REDACTED]\"");
        assertThat(saved.getNewValue()).contains("jane@example.test");
    }

    @Test
    void userEntityPasswordHashIsNotStored() {
        User user = new User();
        user.setUsername("jane");
        user.setPasswordHash("$2a$10$abcdefghijklmnopqrstuv");

        AuditLog saved = log("User", user, null);

        assertThat(saved.getOldValue()).doesNotContain("$2a$10$abcdefghijklmnopqrstuv");
        assertThat(saved.getOldValue()).contains("\"passwordHash\":\"[REDACTED]\"");
        assertThat(saved.getOldValue()).contains("jane");
    }

    @Test
    void sensitiveKeysAreMatchedCaseInsensitivelyAtAnyDepth() {
        Map<String, Object> value = Map.of(
                "name", "x",
                "NewPassword", "p1",
                "nested", Map.of("Secret", "p2", "list", java.util.List.of(Map.of("token", "p3"))));

        AuditLog saved = log("Anything", null, value);

        assertThat(saved.getNewValue()).doesNotContain("p1", "p2", "p3");
        assertThat(saved.getNewValue()).contains("\"name\":\"x\"");
    }

    @Test
    void nonSensitiveAndPlainValuesAreStoredAsBefore() {
        AuditLog saved = log("Signature", "old label", "new label");

        assertThat(saved.getOldValue()).isEqualTo("\"old label\"");
        assertThat(saved.getNewValue()).isEqualTo("\"new label\"");
    }

    @Test
    void nullValuesStayNull() {
        AuditLog saved = log("Customer", null, null);

        assertThat(saved.getOldValue()).isNull();
        assertThat(saved.getNewValue()).isNull();
    }

    private AuditLog log(String type, Object oldValue, Object newValue) {
        service.logAction(type, UUID.randomUUID().toString(), "UPDATE", oldValue, newValue);
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }
}
