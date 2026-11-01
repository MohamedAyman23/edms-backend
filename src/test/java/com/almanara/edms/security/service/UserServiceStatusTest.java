package com.almanara.edms.security.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.dto.UserStatusRequest.AccountStatus;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapper;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceStatusTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final UserService service = new UserService(repository, mock(UserMapper.class), mock(RoleRepository.class), encoder,
            mock(com.almanara.edms.security.service.SessionRevocationService.class), audit);
    private final UUID id = UUID.randomUUID();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** Signs in a caller; the self-check compares this id with the target user's id. */
    private static void authenticateAs(UUID callerId, String username) {
        User caller = new User();
        caller.setId(callerId);
        caller.setUsername(username);
        AppUserPrincipal principal = AppUserPrincipal.from(caller);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private User stored(String username) {
        authenticateAs(UUID.randomUUID(), "admin");
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        when(repository.findById(id)).thenReturn(Optional.of(user));
        when(repository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        return user;
    }

    @Test
    void disableSetsEnabledFalse() {
        User user = stored("clerk");
        service.changeAccountStatus(id, AccountStatus.DISABLED, "admin");
        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isAccountNonLocked()).isTrue();
    }

    @Test
    void lockSetsAccountNonLockedFalse() {
        User user = stored("clerk");
        service.changeAccountStatus(id, AccountStatus.LOCKED, "admin");
        assertThat(user.isAccountNonLocked()).isFalse();
    }

    @Test
    void enableClearsDisabledAndLocked() {
        User user = stored("clerk");
        user.setEnabled(false);
        user.setAccountNonLocked(false);
        service.changeAccountStatus(id, AccountStatus.ENABLED, "admin");
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.isAccountNonLocked()).isTrue();
    }

    @Test
    void cannotChangeOwnStatus() {
        stored("admin");
        authenticateAs(id, "admin");
        assertThatThrownBy(() -> service.changeAccountStatus(id, AccountStatus.DISABLED, "admin"))
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void ownAccountIsRecognisedByIdEvenAfterAUsernameChange() {
        stored("renamed-admin");
        authenticateAs(id, "admin");
        assertThatThrownBy(() -> service.changeAccountStatus(id, AccountStatus.LOCKED, "admin"))
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void sameUsernameWithADifferentIdIsNotTheCallersOwnAccount() {
        User user = stored("admin");
        authenticateAs(UUID.randomUUID(), "admin");
        service.changeAccountStatus(id, AccountStatus.DISABLED, "admin");
        assertThat(user.isEnabled()).isFalse();
    }

    private static Role administratorRole() {
        Role role = new Role();
        role.setId(UUID.randomUUID());
        role.setName("Administrators");
        ReflectionTestUtils.setField(role, "systemKey", RoleService.ADMINISTRATOR_SYSTEM_KEY);
        return role;
    }

    /** Signs in a caller known to the repository, optionally holding the administrator system role. */
    private void callerIs(boolean administrator) {
        UUID callerId = UUID.randomUUID();
        authenticateAs(callerId, "caller");
        User caller = new User();
        caller.setId(callerId);
        caller.setUsername("caller");
        if (administrator) {
            caller.setRoles(Set.of(administratorRole()));
        }
        when(repository.findById(callerId)).thenReturn(Optional.of(caller));
    }

    @Test
    void nonAdministratorCannotLockAnAdministrator() {
        User target = stored("root");
        target.setRoles(Set.of(administratorRole()));
        callerIs(false);

        assertThatThrownBy(() -> service.changeAccountStatus(id, AccountStatus.LOCKED, "caller"))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
        assertThat(target.isAccountNonLocked()).isTrue();
    }

    @Test
    void administratorCanLockAnAdministrator() {
        User target = stored("root");
        target.setRoles(Set.of(administratorRole()));
        callerIs(true);

        service.changeAccountStatus(id, AccountStatus.LOCKED, "caller");

        assertThat(target.isAccountNonLocked()).isFalse();
    }

    @Test
    void nonAdministratorCanStillLockANonAdministrator() {
        User target = stored("clerk");
        callerIs(false);

        service.changeAccountStatus(id, AccountStatus.LOCKED, "caller");

        assertThat(target.isAccountNonLocked()).isFalse();
    }

    @Test
    void roleNamedAdministratorWithoutTheSystemKeyIsNotAnAdministrator() {
        User target = stored("clerk");
        Role lookalike = new Role();
        lookalike.setId(UUID.randomUUID());
        lookalike.setName("ADMINISTRATOR");
        target.setRoles(Set.of(lookalike));
        callerIs(false);

        service.changeAccountStatus(id, AccountStatus.DISABLED, "caller");

        assertThat(target.isEnabled()).isFalse();
    }

    @Test
    void nonAdministratorCannotUpdateOrDeleteAnAdministrator() {
        User target = stored("root");
        target.setRoles(Set.of(administratorRole()));
        callerIs(false);

        assertThatThrownBy(() -> service.update(id, new UserRequest("root", "r@example.invalid", "newpassword1", "Root", null, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
        verify(encoder, never()).encode(any());
    }

    @Test
    void statusChangeIsAuditedWithBeforeAndAfterState() {
        stored("clerk");

        service.changeAccountStatus(id, AccountStatus.LOCKED, "admin");

        verify(audit).logAction("User", id.toString(), "ACCOUNT_STATUS_CHANGE",
                Map.of("enabled", true, "accountNonLocked", true),
                Map.of("enabled", true, "accountNonLocked", false));
    }

    @Test
    void updateWithoutPasswordKeepsCurrentHash() {
        User user = stored("clerk");
        user.setPasswordHash("existing-hash");
        service.update(id, new UserRequest("clerk", "clerk@example.invalid", null, "Clerk", null, null));
        assertThat(user.getPasswordHash()).isEqualTo("existing-hash");
        verify(encoder, never()).encode(any());
    }

    @Test
    void createWithoutPasswordIsRejected() {
        assertThatThrownBy(() -> service.create(new UserRequest("new_user", "n@example.invalid", null, "New", null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Password is required");
    }
}
