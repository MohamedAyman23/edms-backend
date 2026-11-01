package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.almanara.edms.common.entity.UserStatus;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapperImpl;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/** AUTH-06: PUT /users/{id} without userStatus must save a user whose status is still set. */
class UserServiceUpdateStatusTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final UserService service = new UserService(repository, new UserMapperImpl(),
            mock(RoleRepository.class), mock(PasswordEncoder.class), mock(SessionRevocationService.class),
            mock(com.almanara.edms.audit.service.AuditLogService.class));

    @Test
    void updateWithoutUserStatusKeepsTheStatus() {
        UUID id = UUID.randomUUID();
        User user = new User();
        user.setId(id);
        user.setActive(true);
        user.setUsername("jane");
        user.setEmail("jane@example.test");
        user.setFullName("Jane");
        user.setPasswordHash("hash");
        user.setUserStatus(UserStatus.INACTIVE);
        when(repository.findById(id)).thenReturn(Optional.of(user));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.update(id, new UserRequest("jane", "jane@example.test", "Pass-word-1!", "Jane Updated", null, null));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getUserStatus()).isEqualTo(UserStatus.INACTIVE);
        assertThat(saved.getValue().getFullName()).isEqualTo("Jane Updated");
    }
}
