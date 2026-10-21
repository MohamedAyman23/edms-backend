package com.almanara.edms.security.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.service.GraphEmailService;
import com.almanara.edms.security.entity.PasswordResetToken;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.PasswordResetTokenRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.util.TokenHasher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final Duration TOKEN_TTL = Duration.ofMinutes(30);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final GraphEmailService graphEmailService;
    private final SessionRevocationService sessionRevocationService;
    private final AuditLogService auditLogService;

    @Value("${app.frontend.url:http://localhost:3000}")
    private String frontendUrl;

    /**
     * Always returns normally: the API response must not reveal whether the email exists or is disabled
     * (user enumeration). Controller should always answer 202/200 with the same body.
     */
    @Transactional
    public void createResetToken(String email) {
        Optional<User> maybeUser = userRepository.findByEmail(email);
        if (maybeUser.isEmpty() || !maybeUser.get().isEnabled()) {
            log.info("Password reset requested for unknown or disabled account");
            return;
        }
        User user = maybeUser.get();

        // Only the newest link works.
        tokenRepository.invalidateAllForUser(user.getId());

        String rawToken = TokenHasher.newOpaqueToken();
        PasswordResetToken resetToken = new PasswordResetToken();
        resetToken.setUser(user);
        resetToken.setTokenHash(TokenHasher.sha256Hex(rawToken)); // raw token only ever exists in the email
        resetToken.setExpiresAt(Instant.now().plus(TOKEN_TTL));
        resetToken.setUsed(false);
        tokenRepository.save(resetToken);

        // Audited only for a real account; the response is identical either way.
        auditLogService.logAction("User", user.getId().toString(), "PASSWORD_RESET_REQUESTED", null, null);
        sendAfterCommit(user.getEmail(), user.getFullName(), rawToken);
        log.info("Password reset token created for user id {}", user.getId());
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        PasswordResetToken resetToken = tokenRepository
                .findByTokenHashForUpdate(TokenHasher.sha256Hex(token == null ? "" : token))
                .orElseThrow(PasswordResetService::invalidToken);

        if (resetToken.isUsed() || resetToken.getExpiresAt().isBefore(Instant.now())) {
            throw invalidToken();
        }

        User user = resetToken.getUser();
        if (!user.isEnabled()) {
            throw invalidToken();
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        resetToken.setUsed(true);
        tokenRepository.save(resetToken);
        tokenRepository.invalidateAllForUser(user.getId());

        // A reset means the old password may be compromised: end every existing session.
        sessionRevocationService.revokeAllSessions(user.getId());
        auditLogService.logAction("User", user.getId().toString(), "PASSWORD_RESET", null, null);

        log.info("Password reset successfully for user id {}", user.getId());
    }

    private void sendAfterCommit(String email, String fullName, String rawToken) {
        Runnable send = () -> sendResetEmail(email, fullName, rawToken);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private void sendResetEmail(String email, String fullName, String rawToken) {
        try {
            String resetLink = frontendUrl + "/reset-password?token=" + rawToken;
            // The "password_reset" template must only use fullName + resetLink (raw token variable removed).
            // F6: fullName is stored user data; escape it (and resetLink) for the HTML body.
            graphEmailService.sendHtmlEscapedEmailFromTemplate(
                    new SendEmailRequest(
                            email,
                            "password_reset",
                            Map.of("fullName", fullName == null ? "" : fullName, "resetLink", resetLink),
                            null,
                            null,
                            null)); // sender: null = configured default mailbox; the subject comes from the template
            log.info("Password reset email dispatched");
        } catch (Exception e) {
            log.error("Failed to send password reset email: {}", e.getMessage());
        }
    }

    /**
     * Unknown, used, expired and disabled-account tokens give the same 400: the token is invalid client input (decision
     * O1, E2E-D9), and one answer for every case leaves no oracle.
     */
    private static BadRequestException invalidToken() {
        return new BadRequestException("Invalid or expired token");
    }
}