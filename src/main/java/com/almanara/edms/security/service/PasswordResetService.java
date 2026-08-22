package com.almanara.edms.security.service;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.service.GraphEmailService;
import com.almanara.edms.security.entity.PasswordResetToken;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.PasswordResetTokenRepository;
import com.almanara.edms.security.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final GraphEmailService graphEmailService;

    @Value("${app.frontend.url:http://localhost:3000}")
    private String frontendUrl;

    @Transactional
    public void createResetToken(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with email: " + email));

        // Verify user is enabled
        if (!user.isEnabled()) {
            throw new IllegalStateException("User account is disabled. Contact support.");
        }

        // Create token
        String token = UUID.randomUUID().toString();
        PasswordResetToken resetToken = new PasswordResetToken();
        resetToken.setUser(user);
        resetToken.setToken(token);
        resetToken.setExpiresAt(Instant.now().plusSeconds(3600)); // 1 hour
        resetToken.setUsed(false);

        tokenRepository.save(resetToken);

        // Send email
        sendResetEmail(user, token);

        log.info("Password reset token created for user: {}", user.getEmail());
    }

    private void sendResetEmail(User user, String token) {
        try {
            String resetLink = frontendUrl + "/reset-password?token=" + token;

            // Use the existing email template – ensure "password_reset" exists in email_templates
            graphEmailService.sendEmailFromTemplate(
                    new SendEmailRequest(
                            user.getEmail(),
                            "password_reset",
                            Map.of(
                                    "fullName", user.getFullName(),
                                    "resetLink", resetLink,
                                    "token", token
                            ),
                            null,
                            null,
                            "Almanara EDMS - Password Reset"
                    )
            );
            log.info("Password reset email sent to {}", user.getEmail());
        } catch (Exception e) {
            log.error("Failed to send password reset email to {}: {}", user.getEmail(), e.getMessage());
            // Optionally, rethrow or log – we don't fail the whole operation.
        }
    }

    @Transactional
    public void resetPassword(String token, String newPassword) {
        PasswordResetToken resetToken = tokenRepository.findByToken(token)
                .orElseThrow(() -> new ResourceNotFoundException("Invalid or expired token"));

        if (resetToken.isUsed() || resetToken.getExpiresAt().isBefore(Instant.now())) {
            throw new IllegalStateException("Token is already used or expired");
        }

        User user = resetToken.getUser();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        resetToken.setUsed(true);
        tokenRepository.save(resetToken);

        log.info("Password reset successfully for user: {}", user.getEmail());
    }
}