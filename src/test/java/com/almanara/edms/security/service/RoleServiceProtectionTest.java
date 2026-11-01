package com.almanara.edms.security.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.RolePermissionPatchRequest;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.mapper.RoleMapperImpl;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RoleRepository;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The ADMINISTRATOR system role is protected by its stable system key (V35), never by its display name. */
class RoleServiceProtectionTest {

    private final RoleRepository repository = mock(RoleRepository.class);
    private final RoleService service = new RoleService(repository, new RoleMapperImpl(),
            mock(PermissionRepository.class), mock(AuditLogService.class));
    private final UUID id = UUID.randomUUID();

    private Role stored(String name, String systemKey) {
        Role role = new Role();
        role.setId(id);
        role.setActive(true);
        role.setName(name);
        role.setPermissions(new HashSet<>());
        ReflectionTestUtils.setField(role, "systemKey", systemKey);
        when(repository.findById(id)).thenReturn(Optional.of(role));
        when(repository.save(any(Role.class))).thenAnswer(inv -> inv.getArgument(0));
        return role;
    }

    @Test
    void systemRoleCannotBeDeletedPurgedOrRepermissioned() {
        stored("ADMINISTRATOR", "ADMINISTRATOR");
        assertThatThrownBy(() -> service.update(id, new RoleRequest("ADMINISTRATOR", "x", Set.of(UUID.randomUUID()),
                null))).isInstanceOf(IllegalStateException.class).hasMessageContaining("protected");
        assertThatThrownBy(() -> service.update(id, new RoleRequest("ADMINISTRATOR", "x", null, true)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("protected");
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.purge(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.patchPermissions(id, new RolePermissionPatchRequest(null, Set.of(UUID.randomUUID()))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.addPermissions(id, Set.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.removePermissions(id, Set.of())).isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    /** The display name is not the identity: renaming keeps the key, and so the protection and every permission. */
    @Test
    void systemRoleCanBeRenamedAndKeepsItsIdentity() {
        Role admin = stored("ADMINISTRATOR", "ADMINISTRATOR");
        Permission purge = new Permission();
        purge.setId(UUID.randomUUID());
        purge.setName("SHIPMENT_PURGE");
        admin.getPermissions().add(purge);

        service.update(id, new RoleRequest("Company Administrators", "Full system access", null, null));

        assertThat(admin.getName()).isEqualTo("Company Administrators");
        assertThat(admin.getSystemKey()).isEqualTo("ADMINISTRATOR");
        assertThat(admin.getPermissions()).containsExactly(purge);
        assertThat(admin.isHrAssignable()).isFalse();
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.addPermissions(id, Set.of())).isInstanceOf(IllegalStateException.class);
    }

    /** A custom role that takes the display name "ADMINISTRATOR" gets neither the key nor the protection. */
    @Test
    void aCustomRoleNamedAdministratorIsAnOrdinaryRole() {
        Role impostor = stored("ADMINISTRATOR", null);

        assertThat(impostor.isSystemRole(RoleService.ADMINISTRATOR_SYSTEM_KEY)).isFalse();
        assertThatCode(() -> service.patchPermissions(id, new RolePermissionPatchRequest(null, null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.delete(id)).doesNotThrowAnyException();
    }

    @Test
    void otherRolesAreUnaffected() {
        stored("SALES", null);
        assertThatCode(() -> service.patchPermissions(id, new RolePermissionPatchRequest(null, null))).doesNotThrowAnyException();
    }

    /** The key is never taken from a request: the mapper ignores it on create and on update. */
    @Test
    void theMapperNeverWritesTheSystemKey() {
        RoleMapperImpl mapper = new RoleMapperImpl();
        assertThat(mapper.toEntity(new RoleRequest("ADMINISTRATOR", null, null, null)).getSystemKey()).isNull();

        Role admin = stored("ADMINISTRATOR", "ADMINISTRATOR");
        mapper.updateEntityFromRequest(new RoleRequest("Renamed", null, null, null), admin);
        assertThat(admin.getSystemKey()).isEqualTo("ADMINISTRATOR");
    }
}
