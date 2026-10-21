package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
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
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.security.dto.RolePermissionPatchRequest;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.RoleMapperImpl;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RoleRepository;

/** F2: a caller can only add permissions they hold to a role; removals and unchanged permissions are not checked. */
class RoleServicePermissionGrantTest {

    private final RoleRepository repository = mock(RoleRepository.class);
    private final PermissionRepository permissionRepository = mock(PermissionRepository.class);
    private RoleService service;

    private final Permission held = permission("SHIPMENT_READ");
    private final Permission unheld = permission("USER_DELETE");
    private final Permission existingUnheld = permission("INVOICE_READ");
    private final Permission inactive = inactivePermission("SHIPMENT_READ_LEGACY");
    private Role role;

    @BeforeEach
    void setUp() {
        service = new RoleService(repository, new RoleMapperImpl(), permissionRepository,
                mock(AuditLogService.class));
        Map<UUID, Permission> permissions = Map.of(held.getId(), held, unheld.getId(), unheld,
                existingUnheld.getId(), existingUnheld, inactive.getId(), inactive);
        when(permissionRepository.findAllById(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.stream().map(permissions::get).toList();
        });
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        role = new Role();
        role.setId(UUID.randomUUID());
        role.setActive(true);
        role.setName("CLERK");
        role.setPermissions(new HashSet<>(Set.of(existingUnheld)));
        when(repository.findById(role.getId())).thenReturn(Optional.of(role));

        authenticateWith("ROLE_CREATE", "ROLE_UPDATE", held.getName(), inactive.getName());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void updateAddingAnUnheldPermissionIsDenied() {
        assertThatThrownBy(() -> service.update(role.getId(), request(existingUnheld, unheld)))
                .isInstanceOf(AccessDeniedException.class);
        assertUnchanged();
    }

    @Test
    void patchAddingAnUnheldPermissionIsDenied() {
        assertThatThrownBy(() -> service.patchPermissions(role.getId(),
                new RolePermissionPatchRequest(Set.of(unheld.getId()), null)))
                .isInstanceOf(AccessDeniedException.class);
        assertUnchanged();
    }

    @Test
    void addingAnUnheldPermissionIsDenied() {
        assertThatThrownBy(() -> service.addPermissions(role.getId(), Set.of(unheld.getId())))
                .isInstanceOf(AccessDeniedException.class);
        assertUnchanged();
    }

    @Test
    void createWithAnUnheldPermissionIsDenied() {
        assertThatThrownBy(() -> service.create(new RoleRequest("NEW_ROLE", null, ids(held, unheld), null)))
                .isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void addingHeldPermissionsSucceedsAndExistingUnheldOnesAreNotRechecked() {
        service.update(role.getId(), request(existingUnheld, held));
        assertThat(role.getPermissions()).containsExactlyInAnyOrder(existingUnheld, held);

        role.getPermissions().remove(held);
        service.patchPermissions(role.getId(), new RolePermissionPatchRequest(ids(held, existingUnheld), null));
        assertThat(role.getPermissions()).containsExactlyInAnyOrder(existingUnheld, held);

        role.getPermissions().remove(held);
        service.addPermissions(role.getId(), ids(held));
        assertThat(role.getPermissions()).containsExactlyInAnyOrder(existingUnheld, held);

        assertThat(service.create(new RoleRequest("NEW_ROLE", null, ids(held), null))).isNotNull();
    }

    @Test
    void everyGrantPathLocksThePermissionsBeforeReadingTheirNames() {
        // DL-19: a concurrent rename either waits for this edit or is seen by the grant checks below
        assertLocksThenReads(() -> service.update(role.getId(), request(existingUnheld, held)));
        role.getPermissions().remove(held);
        assertLocksThenReads(() -> service.patchPermissions(role.getId(),
                new RolePermissionPatchRequest(ids(held), null)));
        role.getPermissions().remove(held);
        assertLocksThenReads(() -> service.addPermissions(role.getId(), ids(held)));
        assertLocksThenReads(() -> service.create(new RoleRequest("NEW_ROLE", null, ids(held), null)));
    }

    private void assertLocksThenReads(Runnable grant) {
        clearInvocations(permissionRepository);
        grant.run();
        InOrder order = inOrder(permissionRepository);
        order.verify(permissionRepository).lockForGrant(any());
        order.verify(permissionRepository).findAllById(any());
    }

    @Test
    void removingPermissionsTheCallerDoesNotHoldSucceeds() {
        service.patchPermissions(role.getId(), new RolePermissionPatchRequest(null, ids(existingUnheld)));
        assertThat(role.getPermissions()).isEmpty();

        role.getPermissions().add(existingUnheld);
        service.removePermissions(role.getId(), ids(existingUnheld));
        assertThat(role.getPermissions()).isEmpty();

        role.getPermissions().add(existingUnheld);
        service.update(role.getId(), request());
        assertThat(role.getPermissions()).isEmpty();
    }

    @Test
    void inactivePermissionIsRejectedAsNotFoundOnEveryAddPath() {
        assertThatThrownBy(() -> service.update(role.getId(), request(existingUnheld, inactive)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.patchPermissions(role.getId(),
                new RolePermissionPatchRequest(ids(inactive), null)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.addPermissions(role.getId(), ids(inactive)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertUnchanged();

        assertThatThrownBy(() -> service.create(new RoleRequest("NEW_ROLE", null, ids(held, inactive), null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void inactivePermissionAlreadyOnRoleIsRejectedWhenResentAndDroppedWhenOmitted() {
        role.getPermissions().add(inactive);

        assertThatThrownBy(() -> service.update(role.getId(), request(existingUnheld, inactive)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());

        service.update(role.getId(), request(existingUnheld));
        assertThat(role.getPermissions()).containsExactly(existingUnheld);
    }

    // ==================== helpers ====================

    private void assertUnchanged() {
        verify(repository, never()).save(any());
        assertThat(role.getPermissions()).containsExactly(existingUnheld);
    }

    private static Permission permission(String name) {
        Permission permission = new Permission();
        permission.setId(UUID.randomUUID());
        permission.setActive(true);
        permission.setName(name);
        return permission;
    }

    private static Permission inactivePermission(String name) {
        Permission permission = permission(name);
        permission.setActive(false);
        return permission;
    }

    private static Set<UUID> ids(Permission... permissions) {
        return Arrays.stream(permissions).map(Permission::getId).collect(Collectors.toSet());
    }

    private RoleRequest request(Permission... permissions) {
        return new RoleRequest("CLERK", null, ids(permissions), null);
    }

    private static void authenticateWith(String... permissions) {
        Role callerRole = new Role();
        callerRole.setActive(true);
        callerRole.setName("CALLER");
        callerRole.setPermissions(Arrays.stream(permissions).map(RoleServicePermissionGrantTest::permission)
                .collect(Collectors.toSet()));
        User caller = new User();
        caller.setId(UUID.randomUUID());
        caller.setActive(true);
        caller.setEnabled(true);
        caller.setRoles(new HashSet<>(List.of(callerRole)));
        AppUserPrincipal principal = AppUserPrincipal.from(caller);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
