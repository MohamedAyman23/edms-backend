package com.almanara.edms.security.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.AuthResponse;
import com.almanara.edms.security.repository.UserRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Creates the first ADMINISTRATOR at startup from {@code app.security.bootstrap-admin.*} when (and only when) the users
 * table is empty, through the same role-locked path as registration ({@link AuthService#createInitialAdministrator}).
 * Leaving the properties set afterwards is harmless (SKIPPED) but they should be removed. The password is never logged.
 */
@Slf4j
@Component
public class BootstrapAdministratorInitializer {

    static final String MARKER_CREATED = "BOOTSTRAP_ADMIN_CREATED";
    static final String MARKER_SKIPPED = "BOOTSTRAP_ADMIN_SKIPPED";
    static final String MARKER_REJECTED = "BOOTSTRAP_ADMIN_REJECTED";
    static final int MIN_PASSWORD_LENGTH = 12;

    private final AuthService authService;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final String username;
    private final String email;
    private final String password;
    private final String fullName;

    public BootstrapAdministratorInitializer(AuthService authService, UserRepository userRepository,
            AuditLogService auditLogService,
            @Value("${app.security.bootstrap-admin.username:}") String username,
            @Value("${app.security.bootstrap-admin.email:}") String email,
            @Value("${app.security.bootstrap-admin.password:}") String password,
            @Value("${app.security.bootstrap-admin.full-name:}") String fullName) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.username = username;
        this.email = email;
        this.password = password;
        this.fullName = fullName;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void createAdministratorIfEmpty() {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(email) || !StringUtils.hasText(password)) {
            return;
        }
        try {
            if (userRepository.count() > 0) {
                log.info("{}: users already exist, nothing created; remove app.security.bootstrap-admin.*",
                        MARKER_SKIPPED);
                return;
            }
            if (password.length() < MIN_PASSWORD_LENGTH) {
                log.error("{}: app.security.bootstrap-admin.password must be at least {} characters; no "
                        + "administrator created", MARKER_REJECTED, MIN_PASSWORD_LENGTH);
                return;
            }
            AuthResponse created = authService.createInitialAdministrator(username, email, password,
                    StringUtils.hasText(fullName) ? fullName : null);
            log.info("{}: username={}", MARKER_CREATED, created.getUsername());
            audit(created);
        } catch (ResponseStatusException e) {
            // Lost the race to another instance (403) or the name is taken (409): not an error, nothing created.
            log.info("{}: administrator not created ({})", MARKER_SKIPPED, e.getStatusCode());
        } catch (RuntimeException e) {
            log.error("{}: administrator not created ({})", MARKER_REJECTED, e.getClass().getSimpleName());
        }
    }

    private void audit(AuthResponse created) {
        try {
            auditLogService.logSecurityEvent("User", created.getId().toString(), MARKER_CREATED, created.getId(),
                    created.getUsername(), null);
        } catch (RuntimeException e) {
            log.warn("Could not audit {}: {}", MARKER_CREATED, e.getClass().getSimpleName());
        }
    }
}
