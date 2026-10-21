package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.service.GraphEmailService;
import com.almanara.edms.security.entity.PasswordResetToken;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.PasswordResetTokenRepository;
import com.almanara.edms.security.repository.UserRepository;

class PasswordResetServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final PasswordResetTokenRepository tokenRepository = mock(PasswordResetTokenRepository.class);
    private final GraphEmailService graphEmailService = mock(GraphEmailService.class);

    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(userRepository, tokenRepository, mock(PasswordEncoder.class),
                graphEmailService, mock(SessionRevocationService.class), mock(AuditLogService.class));
        ReflectionTestUtils.setField(service, "frontendUrl", "https://app.example.test");
    }

    @Test
    void resetEmailUsesDefaultMailboxAndTemplate() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("jane@example.test");
        user.setFullName("Jane Doe");
        user.setEnabled(true);
        when(userRepository.findByEmail("jane@example.test")).thenReturn(Optional.of(user));

        service.createResetToken("jane@example.test");

        ArgumentCaptor<SendEmailRequest> sent = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(graphEmailService).sendHtmlEscapedEmailFromTemplate(sent.capture());
        verify(graphEmailService, never()).sendEmailFromTemplate(any());
        SendEmailRequest request = sent.getValue();

        assertThat(request.to()).isEqualTo("jane@example.test");
        assertThat(request.templateName()).isEqualTo("password_reset");
        assertThat(request.documentId()).isNull();
        assertThat(request.format()).isNull();
        // sender is the Graph mailbox: it must stay null so the configured default is used
        assertThat(request.sender()).isNull();
        assertThat(request.variables()).containsOnlyKeys("fullName", "resetLink");
        assertThat(request.variables()).containsEntry("fullName", "Jane Doe");
        assertThat((String) request.variables().get("resetLink"))
                .startsWith("https://app.example.test/reset-password?token=")
                .hasSizeGreaterThan("https://app.example.test/reset-password?token=".length());
    }

    @Test
    void unknownEmailSendsNothing() {
        when(userRepository.findByEmail("nobody@example.test")).thenReturn(Optional.empty());

        service.createResetToken("nobody@example.test");

        verify(graphEmailService, never()).sendEmailFromTemplate(any());
        verify(graphEmailService, never()).sendHtmlEscapedEmailFromTemplate(any());
    }

    // Decision O1 (E2E-D9): every invalid token is the same client error (400), never a 409, and leaves no oracle
    @Test
    void anUnknownUsedExpiredOrDisabledAccountTokenIsTheSameBadRequest() {
        when(tokenRepository.findByTokenHashForUpdate(any())).thenReturn(Optional.empty());
        assertInvalid();

        PasswordResetToken token = new PasswordResetToken();
        User user = new User();
        user.setEnabled(true);
        token.setUser(user);
        token.setExpiresAt(Instant.now().plusSeconds(600));
        token.setUsed(true);
        when(tokenRepository.findByTokenHashForUpdate(any())).thenReturn(Optional.of(token));
        assertInvalid();

        token.setUsed(false);
        token.setExpiresAt(Instant.now().minusSeconds(1));
        assertInvalid();

        token.setExpiresAt(Instant.now().plusSeconds(600));
        user.setEnabled(false);
        assertInvalid();

        verify(userRepository, never()).save(any());
    }

    private void assertInvalid() {
        assertThatThrownBy(() -> service.resetPassword("raw-token", "NewPassw0rd!"))
                .isInstanceOf(BadRequestException.class).hasMessage("Invalid or expired token");
    }
}
