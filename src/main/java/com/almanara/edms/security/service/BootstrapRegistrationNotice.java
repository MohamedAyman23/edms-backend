package com.almanara.edms.security.service;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.almanara.edms.security.repository.UserRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * S3: while no user exists, the first {@code POST /api/v1/auth/register} becomes the ADMINISTRATOR (AuthService). This
 * changes nothing about that rule; it only says so at startup with a stable marker, so an operator who started an
 * empty database sees that the first administrator must be registered before the application is reachable from any
 * network (docs/deployment/go-live-security-requirements.md).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BootstrapRegistrationNotice {

    static final String MARKER = "BOOTSTRAP_REGISTRATION_OPEN";

    private final UserRepository userRepository;

    @EventListener(ApplicationReadyEvent.class)
    public void warnWhileNoUserExists() {
        try {
            if (userRepository.count() == 0) {
                log.warn("{}: no user exists, so the first registration becomes the ADMINISTRATOR. Register it now, "
                        + "before the application is reachable from any network "
                        + "(docs/deployment/go-live-security-requirements.md)", MARKER);
            }
        } catch (RuntimeException e) {
            log.warn("{} check skipped: the user count could not be read ({})", MARKER, e.getClass().getSimpleName());
        }
    }
}
