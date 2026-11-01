package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.AuthResponse;
import com.almanara.edms.security.repository.UserRepository;

/** The bootstrap administrator is created only from complete configuration, only on an empty users table. */
@ExtendWith(OutputCaptureExtension.class)
class BootstrapAdministratorInitializerTest {

    private static final String PASSWORD = "a-strong-password";

    private final AuthService authService = mock(AuthService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);

    private BootstrapAdministratorInitializer initializer(String username, String email, String password) {
        return new BootstrapAdministratorInitializer(authService, users, audit, username, email, password,
                "Root Admin");
    }

    @Test
    void createsTheAdministratorWhenNoUserExists(CapturedOutput output) {
        UUID id = UUID.randomUUID();
        when(users.count()).thenReturn(0L);
        when(authService.createInitialAdministrator("root", "root@example.test", PASSWORD, "Root Admin"))
                .thenReturn(AuthResponse.builder().id(id).username("root").build());

        initializer("root", "root@example.test", PASSWORD).createAdministratorIfEmpty();

        verify(authService).createInitialAdministrator("root", "root@example.test", PASSWORD, "Root Admin");
        verify(audit).logSecurityEvent("User", id.toString(), "BOOTSTRAP_ADMIN_CREATED", id, "root", null);
        assertThat(output).contains("BOOTSTRAP_ADMIN_CREATED").contains("root").doesNotContain(PASSWORD);
    }

    @Test
    void skipsWhenUsersAlreadyExist(CapturedOutput output) {
        when(users.count()).thenReturn(3L);

        initializer("root", "root@example.test", PASSWORD).createAdministratorIfEmpty();

        verifyNoInteractions(authService, audit);
        assertThat(output).contains("BOOTSTRAP_ADMIN_SKIPPED").doesNotContain(PASSWORD);
    }

    @Test
    void rejectsAPasswordShorterThanTwelveCharacters(CapturedOutput output) {
        when(users.count()).thenReturn(0L);

        initializer("root", "root@example.test", "short-pw-11").createAdministratorIfEmpty();

        verifyNoInteractions(authService, audit);
        assertThat(output).contains("BOOTSTRAP_ADMIN_REJECTED").doesNotContain("short-pw-11");
    }

    @Test
    void doesNothingWhenNotFullyConfigured() {
        initializer("", "", "").createAdministratorIfEmpty();
        initializer("root", "", PASSWORD).createAdministratorIfEmpty();
        initializer("root", "root@example.test", null).createAdministratorIfEmpty();

        verifyNoInteractions(users, authService, audit);
    }

    @Test
    void losingTheRaceIsASkipNotAFailure(CapturedOutput output) {
        when(users.count()).thenReturn(0L);
        when(authService.createInitialAdministrator(anyString(), anyString(), anyString(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Registration is disabled"));

        initializer("root", "root@example.test", PASSWORD).createAdministratorIfEmpty();

        verify(audit, never()).logSecurityEvent(anyString(), anyString(), anyString(), any(), any(), any());
        assertThat(output).contains("BOOTSTRAP_ADMIN_SKIPPED");
    }
}
