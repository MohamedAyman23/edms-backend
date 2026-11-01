package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.RegisterRequest;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/** AUTH-08: bootstrap registration locks the ADMINISTRATOR role and re-checks before creating the admin. */
class AuthServiceRegisterTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private AuthService service;
    private Role admin;

    @BeforeEach
    void setUp() {
        service = new AuthService(mock(AuthenticationManager.class), userRepository, roleRepository, passwordEncoder,
                mock(JwtService.class), mock(TokenBlacklistService.class), mock(RefreshTokenService.class),
                mock(CustomUserDetailsService.class), mock(SessionRevocationService.class),
                mock(AuditLogService.class), true);
        admin = new Role();
        admin.setName("ADMINISTRATOR");
        when(roleRepository.findBySystemKeyForUpdate("ADMINISTRATOR")).thenReturn(Optional.of(admin));
        when(passwordEncoder.encode(any())).thenReturn("hash");
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void disabledRegistrationIsForbiddenWithoutTouchingTheRepositories() {
        AuthService disabled = new AuthService(mock(AuthenticationManager.class), userRepository, roleRepository,
                passwordEncoder, mock(JwtService.class), mock(TokenBlacklistService.class),
                mock(RefreshTokenService.class), mock(CustomUserDetailsService.class),
                mock(SessionRevocationService.class), mock(AuditLogService.class), false);

        assertThatThrownBy(() -> disabled.register(request()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(userRepository, roleRepository);
    }

    @Test
    void registrationIsDisabledByDefault() {
        java.lang.reflect.Parameter switchParam = AuthService.class.getConstructors()[0].getParameters()[10];

        assertThat(switchParam.getAnnotation(org.springframework.beans.factory.annotation.Value.class).value())
                .isEqualTo("${app.security.registration.enabled:false}");
    }

    @Test
    void afterSetupRegistrationIsForbiddenWithoutTakingTheLock() {
        when(userRepository.count()).thenReturn(1L);

        assertThatThrownBy(() -> service.register(request()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(roleRepository);
        verify(userRepository, never()).save(any());
    }

    @Test
    void aWinnerCommittingWhileWeWaitedForTheLockMakesTheRecheckForbid() {
        // first look: empty; after the lock is granted the other transaction has committed its admin
        when(userRepository.count()).thenReturn(0L, 1L);

        assertThatThrownBy(() -> service.register(request()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(roleRepository).findBySystemKeyForUpdate("ADMINISTRATOR");
        verify(userRepository, never()).save(any());
    }

    @Test
    void emptySystemLocksTheRoleBeforeTheRecheckThenCreatesTheAdmin() {
        when(userRepository.count()).thenReturn(0L, 0L);

        service.register(request());

        InOrder order = inOrder(userRepository, roleRepository);
        order.verify(userRepository).count();
        order.verify(roleRepository).findBySystemKeyForUpdate("ADMINISTRATOR");
        order.verify(userRepository).count();
        order.verify(userRepository).save(any());

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getRoles()).containsExactly(admin);
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("hash");
    }

    @Test
    void takenUsernameOrEmailIsAConflict() {
        when(userRepository.count()).thenReturn(0L, 0L);
        when(userRepository.existsByUsername("root")).thenReturn(true);
        assertThatThrownBy(() -> service.register(request()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        when(userRepository.count()).thenReturn(0L, 0L);
        when(userRepository.existsByUsername("root")).thenReturn(false);
        when(userRepository.existsByEmail("root@example.test")).thenReturn(true);
        assertThatThrownBy(() -> service.register(request()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(userRepository, never()).save(any());
    }

    @Test
    void missingAdministratorRoleFailsLoudly() {
        when(userRepository.count()).thenReturn(0L);
        when(roleRepository.findBySystemKeyForUpdate("ADMINISTRATOR")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.register(request())).isInstanceOf(IllegalStateException.class);
    }

    private static RegisterRequest request() {
        return new RegisterRequest("root", "root@example.test", "a-strong-password", "Root Admin");
    }
}
