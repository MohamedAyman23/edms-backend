package com.almanara.edms.security.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.almanara.edms.security.repository.UserRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * S3: while registration is enabled and no user exists, the first {@code POST /api/v1/auth/register} becomes the
 * ADMINISTRATOR (AuthService). The startup notice says so with a stable marker, so an operator who started an empty
 * database sees that the first administrator must be registered before the application is reachable from any network
 * (docs/deployment/go-live-security-requirements.md). With registration disabled and no bootstrap administrator
 * configured, an empty database is reported as an error instead (nobody could ever log in).
 */
@Slf4j
@Component
public class BootstrapRegistrationNotice {

    static final String MARKER = "BOOTSTRAP_REGISTRATION_OPEN";
    static final String MARKER_NO_ADMINISTRATOR = "BOOTSTRAP_NO_ADMINISTRATOR";

    private final UserRepository userRepository;
    private final boolean registrationEnabled;
    private final boolean bootstrapAdminConfigured;

    public BootstrapRegistrationNotice(UserRepository userRepository,
            @Value("${app.security.registration.enabled:false}") boolean registrationEnabled,
            @Value("${app.security.bootstrap-admin.username:}") String bootstrapUsername,
            @Value("${app.security.bootstrap-admin.email:}") String bootstrapEmail,
            @Value("${app.security.bootstrap-admin.password:}") String bootstrapPassword) {
        this.userRepository = userRepository;
        this.registrationEnabled = registrationEnabled;
        this.bootstrapAdminConfigured = StringUtils.hasText(bootstrapUsername) && StringUtils.hasText(bootstrapEmail)
                && StringUtils.hasText(bootstrapPassword);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnWhileNoUserExists() {
        try {
            if (userRepository.count() == 0) {
                if (!registrationEnabled) {
                    if (!bootstrapAdminConfigured) {
                        log.error("{}: no user exists, registration is disabled and no bootstrap administrator is "
                                + "configured, so no administrator can be created; set app.security.bootstrap-admin.* "
                                + "(username, email, password)", MARKER_NO_ADMINISTRATOR);
                    }
                    return;
                }
                log.warn("{}: no user exists, so the first registration becomes the ADMINISTRATOR. Register it now, "
                        + "before the application is reachable from any network "
                        + "(docs/deployment/go-live-security-requirements.md)", MARKER);
            }
        } catch (RuntimeException e) {
            log.warn("{} check skipped: the user count could not be read ({})", MARKER, e.getClass().getSimpleName());
        }
    }
}
