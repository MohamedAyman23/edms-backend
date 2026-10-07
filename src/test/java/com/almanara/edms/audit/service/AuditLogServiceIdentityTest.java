package com.almanara.edms.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.almanara.edms.audit.entity.AuditLog;
import com.almanara.edms.audit.repository.AuditLogRepository;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.principal.AppUserPrincipal;

import tools.jackson.databind.json.JsonMapper;

/** F4: the actor comes from the authenticated principal and the IP from the TCP peer, never from headers. */
class AuditLogServiceIdentityTest {

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private AuditLogService service;
    private AppUserPrincipal principal;

    @BeforeEach
    void setUp() {
        service = new AuditLogService(repository, JsonMapper.builder().build(), mock(PlatformTransactionManager.class));
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("jane");
        user.setActive(true);
        user.setEnabled(true);
        user.setRoles(new HashSet<>());
        principal = AppUserPrincipal.from(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.7");
        request.addHeader("X-Forwarded-For", "6.6.6.6");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void appUserPrincipalIsRecordedWithIdAndName() {
        AuditLog saved = log();

        assertThat(saved.getUserId()).isEqualTo(principal.getId());
        assertThat(saved.getUserName()).isEqualTo("jane");
    }

    @Test
    void spoofedForwardedForIsIgnoredAndTheRemoteAddressIsRecorded() {
        assertThat(log().getIpAddress()).isEqualTo("10.0.0.7");
    }

    @Test
    void auditWriteFailureIsNotSwallowed() {
        when(repository.save(any())).thenThrow(new DataIntegrityViolationException("audit insert failed"));

        assertThatThrownBy(() -> service.logAction("Country", "id-1", "UPDATE", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void securityEventWithoutActorIgnoresTheAuthenticatedCaller() {
        service.logSecurityEventInNewTransaction("Authentication", "someone", "LOGIN_FAILURE", null, null, null);

        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isNull();
        assertThat(saved.getValue().getUserName()).isNull();
        assertThat(saved.getValue().getEntityId()).isEqualTo("someone");
        assertThat(saved.getValue().getIpAddress()).isEqualTo("10.0.0.7");
    }

    private AuditLog log() {
        service.logAction("Country", "id-1", "UPDATE", null, null);
        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(saved.capture());
        return saved.getValue();
    }
}
