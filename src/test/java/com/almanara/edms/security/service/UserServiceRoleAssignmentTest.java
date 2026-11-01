package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapperImpl;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;

/** F2: a caller can only grant role permissions they hold, and can never change their own roles. */
class UserServiceRoleAssignmentTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private UserService service;

    private Role administrator;
    private Role viewer;
    private Role userUpdater;
    private Role userCreator;
    private Role retired;

    @BeforeEach
    void setUp() {
        service = new UserService(repository, new UserMapperImpl(), roleRepository, passwordEncoder,
                mock(SessionRevocationService.class), mock(com.almanara.edms.audit.service.AuditLogService.class));
        administrator = role("ADMINISTRATOR", "USER_CREATE", "USER_UPDATE", "ROLE_UPDATE", "SHIPMENT_READ");
        viewer = role("VIEWER", "SHIPMENT_READ");
        userUpdater = role("USER_UPDATER", "USER_UPDATE");
        userCreator = role("USER_CREATOR", "USER_CREATE");
        retired = role("RETIRED", "SHIPMENT_READ");
        retired.setActive(false);
        Map<UUID, Role> roles = Map.of(administrator.getId(), administrator, viewer.getId(), viewer,
                userUpdater.getId(), userUpdater, userCreator.getId(), userCreator, retired.getId(), retired);
        when(roleRepository.findAllById(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.stream().map(roles::get).toList();
        });
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("hash");
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void userUpdateOnlyCallerCannotAssignAdministrator() {
        authenticateAs(user(userUpdater));
        User target = existingUser();

        assertThatThrownBy(() -> service.update(target.getId(), request(administrator)))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
        assertThat(target.getRoles()).isEmpty();
    }

    @Test
    void userCreateOnlyCallerCannotCreateAnAdministrator() {
        authenticateAs(user(userCreator));

        assertThatThrownBy(() -> service.create(request(administrator)))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void userCannotChangeTheirOwnRolesEvenWhenHoldingEveryPermission() {
        User self = existingUser(administrator);
        authenticateAs(self);

        assertThatThrownBy(() -> service.update(self.getId(), request(administrator, viewer)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.update(self.getId(), request()))
                .isInstanceOf(AccessDeniedException.class);

        verify(repository, never()).save(any());
        assertThat(self.getRoles()).containsExactly(administrator);
    }

    @Test
    void selfUpdateWithUnchangedRolesSucceeds() {
        User self = existingUser(userUpdater);
        authenticateAs(self);

        service.update(self.getId(), request(userUpdater));

        verify(repository).save(self);
        assertThat(self.getRoles()).containsExactly(userUpdater);
    }

    @Test
    void administratorCanAssignAndCreateWithRolesTheyFullyHold() {
        authenticateAs(user(administrator));
        User target = existingUser(viewer);

        service.update(target.getId(), request(administrator, viewer));
        assertThat(target.getRoles()).containsExactlyInAnyOrder(administrator, viewer);

        service.create(request(administrator));
        verify(repository, org.mockito.Mockito.times(2)).save(any());
    }

    @Test
    void removingARoleTheCallerDoesNotHoldSucceeds() {
        authenticateAs(user(userUpdater, viewer));
        User target = existingUser(administrator, viewer);

        service.update(target.getId(), request(viewer));

        verify(repository).save(target);
        assertThat(target.getRoles()).containsExactly(viewer);
    }

    @Test
    void inactiveRoleIsRejectedAsNotFoundOnCreateAndUpdate() {
        authenticateAs(user(administrator));
        User target = existingUser(viewer);

        assertThatThrownBy(() -> service.create(request(viewer, retired)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.update(target.getId(), request(viewer, retired)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(repository, never()).save(any());
        assertThat(target.getRoles()).containsExactly(viewer);
    }

    @Test
    void inactiveRoleAlreadyAssignedIsRejectedWhenResentAndDroppedWhenOmitted() {
        authenticateAs(user(administrator));
        User target = existingUser(viewer, retired);

        assertThatThrownBy(() -> service.update(target.getId(), request(viewer, retired)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());

        service.update(target.getId(), request(viewer));
        verify(repository).save(target);
        assertThat(target.getRoles()).containsExactly(viewer);
    }

    // ==================== helpers ====================

    private static Role role(String name, String... permissions) {
        Role role = new Role();
        role.setId(UUID.randomUUID());
        role.setActive(true);
        role.setName(name);
        role.setPermissions(Arrays.stream(permissions).map(p -> {
            Permission permission = new Permission();
            permission.setId(UUID.randomUUID());
            permission.setActive(true);
            permission.setName(p);
            return permission;
        }).collect(Collectors.toSet()));
        return role;
    }

    private static User user(Role... roles) {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setActive(true);
        user.setEnabled(true);
        user.setAccountNonLocked(true);
        user.setUsername("caller-" + user.getId());
        user.setEmail(user.getUsername() + "@example.test");
        user.setFullName("Caller");
        user.setPasswordHash("hash");
        user.setRoles(new HashSet<>(List.of(roles)));
        return user;
    }

    private User existingUser(Role... roles) {
        User user = user(roles);
        when(repository.findById(user.getId())).thenReturn(Optional.of(user));
        return user;
    }

    private static void authenticateAs(User user) {
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private static UserRequest request(Role... roles) {
        Set<UUID> roleIds = Arrays.stream(roles).map(Role::getId).collect(Collectors.toSet());
        return new UserRequest("jane", "jane@example.test", "a-valid-password", "Jane", null, roleIds);
    }
}
