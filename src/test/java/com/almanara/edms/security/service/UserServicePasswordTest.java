package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapperImpl;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/** AUTH-06: password is required on create, optional on update (omitted = unchanged, no session revocation). */
class UserServicePasswordTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final SessionRevocationService sessionRevocationService = mock(SessionRevocationService.class);
    private UserService service;
    private UUID id;
    private User existing;

    @BeforeEach
    void setUp() {
        service = new UserService(repository, new UserMapperImpl(), mock(RoleRepository.class), passwordEncoder,
                sessionRevocationService, mock(com.almanara.edms.audit.service.AuditLogService.class));
        id = UUID.randomUUID();
        existing = new User();
        existing.setId(id);
        existing.setActive(true);
        existing.setUsername("jane");
        existing.setEmail("jane@example.test");
        existing.setFullName("Jane");
        existing.setPasswordHash("old-hash");
        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("new-hash");
    }

    @Test
    void updateWithoutPasswordKeepsHashAndDoesNotRevokeSessions() {
        service.update(id, request(null));

        verifyNoInteractions(passwordEncoder);
        verify(sessionRevocationService, never()).revokeAllSessions(any());
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("old-hash");
        assertThat(saved.getValue().getFullName()).isEqualTo("Jane Updated");
    }

    @Test
    void updateWithPasswordChangesHashAndRevokesSessions() {
        service.update(id, request("a-new-password"));

        verify(passwordEncoder).encode("a-new-password");
        verify(sessionRevocationService).revokeAllSessions(id);
        assertThat(existing.getPasswordHash()).isEqualTo("new-hash");
    }

    @Test
    void createWithoutPasswordIsRejectedAndNothingIsSaved() {
        assertThatThrownBy(() -> service.create(request(null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Password is required");
        assertThatThrownBy(() -> service.create(request("   ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Password is required");

        verify(repository, never()).save(any());
    }

    @Test
    void createWithPasswordStoresTheEncodedHash() {
        when(repository.existsByUsername(any())).thenReturn(false);
        when(repository.existsByEmail(any())).thenReturn(false);

        service.create(request("a-valid-password"));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("new-hash");
    }

    private static UserRequest request(String password) {
        return new UserRequest("jane", "jane@example.test", password, "Jane Updated", null, null);
    }
}
