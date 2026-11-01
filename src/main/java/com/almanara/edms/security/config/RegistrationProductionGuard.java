package com.almanara.edms.security.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * OD-B1: self-registration of the first administrator never runs in production. The prod profile sets
 * {@code app.security.registration.enabled=false}, but relaxed binding (e.g. {@code APP_SECURITY_REGISTRATION_ENABLED})
 * or a system property could still override it; this refuses to start instead.
 */
@Component
public class RegistrationProductionGuard {

    static final String MARKER = "REGISTRATION_ENABLED_IN_PROD";

    public RegistrationProductionGuard(Environment environment,
            @Value("${app.security.registration.enabled:false}") boolean registrationEnabled) {
        if (registrationEnabled && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException(MARKER + ": app.security.registration.enabled must be false in the prod "
                    + "profile; the first administrator comes from app.security.bootstrap-admin.*");
        }
    }
}
