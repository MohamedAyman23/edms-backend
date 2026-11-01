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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.security.dto.RolePermissionPatchRequest;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.RoleMapperImpl;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RoleRepository;

/**
 * Owner decision 2026-10-31: SHIPMENT_PURGE may be held only by the ADMINISTRATOR system role. Every role-permission
 * path refuses it for a custom role, even for a caller who holds it, while ordinary delegation keeps working.
 */
class RoleServiceSystemRoleOnlyPermissionTest {

    private final RoleRepository repository = mock(RoleRepository.class);
    private final PermissionRepository permissionRepository = mock(PermissionRepository.class);
    private RoleService service;

    private final Permission purge = permission("SHIPMENT_PURGE");
    private final Permission read = permission("SHIPMENT_READ");
    private Role custom;

    @BeforeEach
    void setUp() {
        service = new RoleService(repository, new RoleMapperImpl(), permissionRepository,
                mock(AuditLogService.class));
        Map<UUID, Permission> permissions = Map.of(purge.getId(), purge, read.getId(), read);
        when(permissionRepository.findAllById(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.stream().map(permissions::get).toList();
        });
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        custom = new Role();
        custom.setId(UUID.randomUUID());
        custom.setActive(true);
        custom.setName("WAREHOUSE");
        custom.setPermissions(new HashSet<>());
        when(repository.findById(custom.getId())).thenReturn(Optional.of(custom));

        // an administrator: holds SHIPMENT_PURGE and may otherwise grant anything they hold
        authenticateWith("ROLE_CREATE", "ROLE_UPDATE", "SHIPMENT_PURGE", "SHIPMENT_READ");
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createRefusesShipmentPurgeOnACustomRole() {
        assertThatThrownBy(() -> service.create(new RoleRequest("PURGERS", null, ids(read, purge), null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("SHIPMENT_PURGE");
        verify(repository, never()).save(any());
    }

    /** Taking the system role's display name does not help: identity is the key, not the name. */
    @Test
    void createRefusesShipmentPurgeEvenForACustomRoleNamedAdministrator() {
        assertThatThrownBy(() -> service.create(new RoleRequest("ADMINISTRATOR", null, ids(purge), null)))
                .isInstanceOf(BadRequestException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateRefusesShipmentPurgeOnACustomRole() {
        assertThatThrownBy(() -> service.update(custom.getId(), new RoleRequest("WAREHOUSE", null, ids(purge), null)))
                .isInstanceOf(BadRequestException.class);
        assertUnchanged();
    }

    @Test
    void addRefusesShipmentPurgeOnACustomRole() {
        assertThatThrownBy(() -> service.addPermissions(custom.getId(), ids(purge)))
                .isInstanceOf(BadRequestException.class);
        assertUnchanged();
    }

    @Test
    void patchRefusesShipmentPurgeOnACustomRole() {
        assertThatThrownBy(() -> service.patchPermissions(custom.getId(),
                new RolePermissionPatchRequest(ids(purge), null))).isInstanceOf(BadRequestException.class);
        assertUnchanged();
    }

    /** A custom role cannot keep it either: any edit that leaves it on the role is refused until it is removed. */
    @Test
    void aCustomRoleCannotRetainShipmentPurge() {
        custom.getPermissions().add(purge);

        assertThatThrownBy(() -> service.addPermissions(custom.getId(), ids(read)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.update(custom.getId(), new RoleRequest("RENAMED", null, null, null)))
                .isInstanceOf(BadRequestException.class);

        service.removePermissions(custom.getId(), ids(purge));
        assertThat(custom.getPermissions()).isEmpty();
    }

    @Test
    void ordinaryDelegationStillWorks() {
        service.addPermissions(custom.getId(), ids(read));
        assertThat(custom.getPermissions()).containsExactly(read);
        assertThat(service.create(new RoleRequest("READERS", null, ids(read), null))).isNotNull();
    }

    /** The system role keeps SHIPMENT_PURGE through a display-name change. */
    @Test
    void theSystemRoleRetainsShipmentPurgeWhenRenamed() {
        Role admin = new Role();
        admin.setId(UUID.randomUUID());
        admin.setActive(true);
        admin.setName("ADMINISTRATOR");
        admin.setPermissions(new HashSet<>(Set.of(purge, read)));
        ReflectionTestUtils.setField(admin, "systemKey", RoleService.ADMINISTRATOR_SYSTEM_KEY);
        when(repository.findById(admin.getId())).thenReturn(Optional.of(admin));

        service.update(admin.getId(), new RoleRequest("Administrators", null, ids(purge, read), false));

        assertThat(admin.getName()).isEqualTo("Administrators");
        assertThat(admin.getPermissions()).containsExactlyInAnyOrder(purge, read);
    }

    @Test
    void shipmentPurgeIsSystemRoleOnlyAndNeverOnboardable() {
        assertThat(RoleService.SYSTEM_ROLE_ONLY_PERMISSIONS).containsExactly("SHIPMENT_PURGE");
        assertThat(RoleService.NEVER_ONBOARDABLE_PERMISSIONS).containsAll(RoleService.SYSTEM_ROLE_ONLY_PERMISSIONS);
    }

    // ==================== helpers ====================

    private void assertUnchanged() {
        verify(repository, never()).save(any());
        assertThat(custom.getPermissions()).isEmpty();
    }

    private static Permission permission(String name) {
        Permission permission = new Permission();
        permission.setId(UUID.randomUUID());
        permission.setActive(true);
        permission.setName(name);
        return permission;
    }

    private static Set<UUID> ids(Permission... permissions) {
        return Arrays.stream(permissions).map(Permission::getId).collect(Collectors.toSet());
    }

    private static void authenticateWith(String... permissions) {
        Role callerRole = new Role();
        callerRole.setActive(true);
        callerRole.setName("CALLER");
        callerRole.setPermissions(Arrays.stream(permissions).map(RoleServiceSystemRoleOnlyPermissionTest::permission)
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
