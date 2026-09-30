package com.almanara.edms.security.service;

import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.UserRepository;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CustomUserDetailsServiceTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final CustomUserDetailsService service = new CustomUserDetailsService(repository);

    private UserDetails load(boolean active, boolean enabled) {
        User user = new User();
        user.setUsername("someone");
        user.setPasswordHash("hash");
        user.setEnabled(enabled);
        user.setActive(active);
        when(repository.findByUsernameWithRolesAndPermissions("someone")).thenReturn(Optional.of(user));
        return service.loadUserByUsername("someone");
    }

    @Test
    void activeEnabledUserIsEnabled() {
        assertThat(load(true, true).isEnabled()).isTrue();
    }

    @Test
    void softDeletedUserIsDisabled() {
        assertThat(load(false, true).isEnabled()).isFalse();
    }

    @Test
    void disabledUserIsDisabled() {
        assertThat(load(true, false).isEnabled()).isFalse();
    }
}
