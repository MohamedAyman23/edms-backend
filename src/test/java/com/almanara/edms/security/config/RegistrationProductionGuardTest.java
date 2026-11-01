package com.almanara.edms.security.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** OD-B1: the prod profile refuses to start with self-registration enabled, however it was enabled. */
class RegistrationProductionGuardTest {

    private static MockEnvironment profile(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    @Test
    void prodWithRegistrationEnabledRefusesToStart() {
        assertThatThrownBy(() -> new RegistrationProductionGuard(profile("prod"), true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(RegistrationProductionGuard.MARKER);
    }

    @Test
    void prodWithRegistrationDisabledStarts() {
        assertThatCode(() -> new RegistrationProductionGuard(profile("prod"), false)).doesNotThrowAnyException();
    }

    @Test
    void devMayEnableRegistration() {
        assertThatCode(() -> new RegistrationProductionGuard(profile("dev"), true)).doesNotThrowAnyException();
        assertThatCode(() -> new RegistrationProductionGuard(profile(), true)).doesNotThrowAnyException();
    }
}
