package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.mapper.RoleMapperImpl;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RoleRepository;

/**
 * DOC-GAP-11: an hr_assignable role can never carry a system-level permission. The list names seeded permissions
 * (the previous list named five permissions that do not exist and missed USER_UPDATE, USER_PURGE, ROLE_PURGE and the
 * PERMISSION_* writes).
 */
class RoleServiceNeverOnboardableTest {

    private final RoleRepository repository = mock(RoleRepository.class);
    private final PermissionRepository permissionRepository = mock(PermissionRepository.class);
    private final Map<UUID, Permission> permissions = new HashMap<>();
    private RoleService service;

    @BeforeEach
    void setUp() {
        service = new RoleService(repository, new RoleMapperImpl(), permissionRepository,
                mock(AuditLogService.class));
        when(permissionRepository.findAllById(any())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return ids.stream().map(permissions::get).toList();
        });
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theListIsExactlyTheSeededSystemLevelPermissions() {
        assertThat(RoleService.NEVER_ONBOARDABLE_PERMISSIONS).containsExactlyInAnyOrder(
                "USER_CREATE", "USER_UPDATE", "USER_DELETE", "USER_PURGE",
                "ROLE_CREATE", "ROLE_UPDATE", "ROLE_DELETE", "ROLE_PURGE",
                "PERMISSION_CREATE", "PERMISSION_UPDATE", "PERMISSION_DELETE", "PERMISSION_PURGE",
                "AUDIT_READ",
                "SETTINGS_CREATE", "SETTINGS_UPDATE", "SETTINGS_DELETE", "SYSTEM_SETTING_PURGE",
                "SYSTEM_METRICS_READ",
                // the ADMINISTRATOR-system-role-only permission (owner decision 2026-10-31)
                "SHIPMENT_PURGE");
    }

    @ParameterizedTest
    @ValueSource(strings = { "USER_UPDATE", "USER_PURGE", "ROLE_PURGE", "PERMISSION_CREATE", "PERMISSION_UPDATE",
            "PERMISSION_DELETE", "PERMISSION_PURGE", "SETTINGS_UPDATE", "SYSTEM_SETTING_PURGE", "SYSTEM_METRICS_READ" })
    void anHrAssignableRoleCannotBeCreatedWithANewlyListedPermission(String name) {
        Permission offender = permission(name);
        authenticateWith("ROLE_CREATE", "SHIPMENT_READ", name);

        assertThatThrownBy(() -> service.create(new RoleRequest("CLERK", null,
                Set.of(permission("SHIPMENT_READ").getId(), offender.getId()), true)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining(name);
        verify(repository, never()).save(any());
    }

    @Test
    void anExistingHrAssignableRoleCannotBeGivenUserUpdate() {
        Role clerk = role(true, permission("SHIPMENT_READ"));
        Permission userUpdate = permission("USER_UPDATE");
        authenticateWith("ROLE_UPDATE", "USER_UPDATE");

        assertThatThrownBy(() -> service.addPermissions(clerk.getId(), Set.of(userUpdate.getId())))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("USER_UPDATE");
        verify(repository, never()).save(any());
    }

    @Test
    void readOnlyAccessToUsersRolesAndPermissionsStaysAllowedOnAnHrAssignableRole() {
        authenticateWith("ROLE_CREATE", "USER_READ", "ROLE_READ", "PERMISSION_READ", "SETTINGS_READ");

        assertThat(service.create(new RoleRequest("VIEWER", null, Set.of(permission("USER_READ").getId(),
                permission("ROLE_READ").getId(), permission("PERMISSION_READ").getId(),
                permission("SETTINGS_READ").getId()), true))).isNotNull();
    }

    @Test
    void aRoleThatIsNotHrAssignableMayHoldSystemLevelPermissions() {
        authenticateWith("ROLE_CREATE", "USER_UPDATE", "PERMISSION_CREATE");

        assertThat(service.create(new RoleRequest("SECURITY_OFFICER", null,
                Set.of(permission("USER_UPDATE").getId(), permission("PERMISSION_CREATE").getId()), false)))
                .isNotNull();
    }

    private Permission permission(String name) {
        Permission existing = permissions.values().stream().filter(p -> p.getName().equals(name)).findFirst()
                .orElse(null);
        if (existing != null) {
            return existing;
        }
        Permission permission = new Permission();
        permission.setId(UUID.randomUUID());
        permission.setActive(true);
        permission.setName(name);
        permissions.put(permission.getId(), permission);
        return permission;
    }

    private Role role(boolean hrAssignable, Permission... held) {
        Role role = new Role();
        role.setId(UUID.randomUUID());
        role.setActive(true);
        role.setName("CLERK");
        role.setHrAssignable(hrAssignable);
        role.setPermissions(new HashSet<>(List.of(held)));
        when(repository.findById(role.getId())).thenReturn(Optional.of(role));
        return role;
    }

    private static void authenticateWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("admin", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
