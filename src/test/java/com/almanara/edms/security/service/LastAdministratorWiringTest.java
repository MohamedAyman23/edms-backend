package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapper;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.employee.service.EmployeeService;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.dto.UserStatusRequest.AccountStatus;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapperImpl;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/**
 * S2 wiring: every operation that can take the active-administrator status away from a user (soft delete, disable,
 * lock, a role set without the system role, termination of the linked employee) asks {@link LastAdministratorGuard}
 * first, takes the system role's lock before counting, and changes nothing when refused. The locking itself is
 * verified on PostgreSQL in {@code LastAdministratorGuardPostgresTest}.
 */
class LastAdministratorWiringTest {

    private final UserRepository users = mock(UserRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final SessionRevocationService sessions = mock(SessionRevocationService.class);
    private final UserService userService = new UserService(users, new UserMapperImpl(), roles,
            mock(PasswordEncoder.class), sessions, mock(AuditLogService.class));
    private final UUID targetId = UUID.randomUUID();
    private Role systemRole;
    private Role clerkRole;
    private User target;

    @BeforeEach
    void setUp() {
        systemRole = new Role();
        systemRole.setId(UUID.randomUUID());
        systemRole.setName("Administrators");
        ReflectionTestUtils.setField(systemRole, "systemKey", RoleService.ADMINISTRATOR_SYSTEM_KEY);
        clerkRole = new Role();
        clerkRole.setId(UUID.randomUUID());
        clerkRole.setName("CLERK");

        target = new User();
        target.setId(targetId);
        target.setUsername("admin-b");
        target.setEmail("b@example.test");
        target.setFullName("Admin B");
        target.setRoles(Set.of(systemRole));
        when(users.findById(targetId)).thenReturn(Optional.of(target));
        when(users.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roles.findBySystemKeyForUpdate(RoleService.ADMINISTRATOR_SYSTEM_KEY)).thenReturn(Optional.of(systemRole));
        when(roles.findAllById(any())).thenAnswer(inv -> {
            Iterable<UUID> ids = inv.getArgument(0);
            List<Role> found = new java.util.ArrayList<>();
            ids.forEach(id -> found.add(id.equals(systemRole.getId()) ? systemRole : clerkRole));
            return found;
        });
        when(users.isActiveAdministrator(RoleService.ADMINISTRATOR_SYSTEM_KEY, targetId)).thenReturn(true);

        // the caller: another user holding every permission (role assignment checks the caller's permissions)
        User caller = new User();
        caller.setId(UUID.randomUUID());
        caller.setUsername("admin-a");
        caller.setRoles(Set.of(systemRole)); // modifying an administrator account requires being one
        when(users.findById(caller.getId())).thenReturn(Optional.of(caller));
        AppUserPrincipal principal = AppUserPrincipal.from(caller);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null,
                List.of()));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void lastAdministrator() {
        when(users.countOtherActiveAdministrators(RoleService.ADMINISTRATOR_SYSTEM_KEY, targetId)).thenReturn(0L);
    }

    private void anotherAdministratorExists() {
        when(users.countOtherActiveAdministrators(RoleService.ADMINISTRATOR_SYSTEM_KEY, targetId)).thenReturn(1L);
    }

    private void assertLockedBeforeCounting() {
        InOrder order = inOrder(roles, users);
        order.verify(roles).findBySystemKeyForUpdate(RoleService.ADMINISTRATOR_SYSTEM_KEY);
        order.verify(users).isActiveAdministrator(RoleService.ADMINISTRATOR_SYSTEM_KEY, targetId);
    }

    private void assertNothingChanged() {
        verify(users, never()).save(any(User.class));
        verify(sessions, never()).revokeAllSessions(any());
        assertThat(target.isActive()).isTrue();
        assertThat(target.isEnabled()).isTrue();
        assertThat(target.isAccountNonLocked()).isTrue();
        assertThat(target.getRoles()).containsExactly(systemRole);
    }

    @Test
    void theLastAdministratorCannotBeSoftDeleted() {
        lastAdministrator();
        assertThatThrownBy(() -> userService.delete(targetId)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("last active administrator");
        assertLockedBeforeCounting();
        assertNothingChanged();
    }

    @Test
    void theLastAdministratorCannotBeDisabledOrLocked() {
        lastAdministrator();
        for (AccountStatus status : List.of(AccountStatus.DISABLED, AccountStatus.LOCKED)) {
            assertThatThrownBy(() -> userService.changeAccountStatus(targetId, status, "admin-a"))
                    .as(status.name()).isInstanceOf(ConflictException.class);
        }
        assertLockedBeforeCounting();
        assertNothingChanged();
    }

    @Test
    void theLastAdministratorCannotLoseTheSystemRole() {
        lastAdministrator();
        UserRequest request = new UserRequest("admin-b", "b@example.test", null, "Admin B", null,
                Set.of(clerkRole.getId()));
        assertThatThrownBy(() -> userService.update(targetId, request)).isInstanceOf(ConflictException.class);
        assertLockedBeforeCounting();
        assertNothingChanged();
    }

    @Test
    void aDuplicateUsernameIsRefusedBeforeTheLockIsTaken() {
        lastAdministrator();
        when(users.existsByUsername("taken")).thenReturn(true);
        UserRequest request = new UserRequest("taken", "b@example.test", null, "Admin B", null,
                Set.of(clerkRole.getId()));
        assertThatThrownBy(() -> userService.update(targetId, request)).isInstanceOf(DuplicateResourceException.class);
        verify(roles, never()).findBySystemKeyForUpdate(anyString());
        assertNothingChanged();
    }

    @Test
    void anUnknownRoleIsRefusedBeforeTheLockIsTaken() {
        lastAdministrator();
        doReturn(List.of()).when(roles).findAllById(any());
        UserRequest request = new UserRequest("admin-b", "b@example.test", null, "Admin B", null,
                Set.of(UUID.randomUUID()));
        assertThatThrownBy(() -> userService.update(targetId, request)).isInstanceOf(ResourceNotFoundException.class);
        verify(roles, never()).findBySystemKeyForUpdate(anyString());
        assertNothingChanged();
    }

    @Test
    void aDeniedRoleAssignmentIsRefusedBeforeTheLockIsTakenAndChangesNothing() {
        lastAdministrator();
        Permission restricted = new Permission();
        restricted.setName("RESTRICTED_PERMISSION"); // the fixture's caller holds no authority
        clerkRole.setPermissions(Set.of(restricted));
        UserRequest request = new UserRequest("admin-b", "b@example.test", null, "Admin B renamed", null,
                Set.of(clerkRole.getId()));
        assertThatThrownBy(() -> userService.update(targetId, request)).isInstanceOf(AccessDeniedException.class);
        verify(roles, never()).findBySystemKeyForUpdate(anyString());
        assertNothingChanged();
        assertThat(target.getFullName()).isEqualTo("Admin B");
    }

    @Test
    void aPermittedRemovalOfTheSystemRoleFromTheLastAdministratorIsRefusedAfterTheLock() {
        lastAdministrator();
        UserRequest request = new UserRequest("admin-b", "b@example.test", null, "Admin B renamed", null,
                Set.of(clerkRole.getId()));
        assertThatThrownBy(() -> userService.update(targetId, request)).isInstanceOf(ConflictException.class);
        assertLockedBeforeCounting();
        assertNothingChanged();
        assertThat(target.getFullName()).isEqualTo("Admin B");
    }

    @Test
    void withAnotherActiveAdministratorEveryOperationIsAllowed() {
        anotherAdministratorExists();
        userService.changeAccountStatus(targetId, AccountStatus.DISABLED, "admin-a");
        assertThat(target.isEnabled()).isFalse();
        userService.delete(targetId);
        assertThat(target.isActive()).isFalse();
    }

    @Test
    void operationsThatKeepTheStatusDoNotTakeTheLock() {
        lastAdministrator();
        userService.changeAccountStatus(targetId, AccountStatus.ENABLED, "admin-a");
        userService.update(targetId, new UserRequest("admin-b", "b@example.test", null, "Admin B renamed", null,
                Set.of(systemRole.getId())));
        userService.update(targetId, new UserRequest("admin-b", "b@example.test", null, "Admin B", null, null));
        verify(roles, never()).findBySystemKeyForUpdate(anyString());
    }

    @Test
    void terminatingTheLastAdministratorsEmployeeIsRefusedAndChangesNothing() {
        lastAdministrator();
        EmployeeRepository employees = mock(EmployeeRepository.class);
        EmployeeService employeeService = new EmployeeService(employees, mock(EmployeeMapper.class),
                mock(DepartmentRepository.class), mock(PositionRepository.class), users, roles,
                mock(PasswordEncoder.class), mock(SequenceNumberService.class), sessions, mock(AuditLogService.class));
        UUID employeeId = UUID.randomUUID();
        Employee employee = new Employee();
        employee.setId(employeeId);
        employee.setEmployeeCode("EMP-1");
        employee.setStatus(Employee.EmployeeStatus.ACTIVE);
        employee.setUserId(targetId);
        when(employees.findById(employeeId)).thenReturn(Optional.of(employee));

        assertThatThrownBy(() -> employeeService.terminate(employeeId, null, "leaving"))
                .isInstanceOf(ConflictException.class);

        assertThat(employee.getStatus()).isEqualTo(Employee.EmployeeStatus.ACTIVE);
        verify(employees, never()).save(any());
        assertLockedBeforeCounting();
        assertNothingChanged();
    }
}
