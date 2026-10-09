package com.almanara.edms.security.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.security.dto.RolePermissionPatchRequest;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.mapper.RoleMapper;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RoleRepository;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleServiceProtectionTest {

    private final RoleRepository repository = mock(RoleRepository.class);
    private final RoleService service = new RoleService(repository, mock(RoleMapper.class), mock(PermissionRepository.class),
            mock(AuditLogService.class));
    private final UUID id = UUID.randomUUID();

    private void stored(String name) {
        Role role = new Role();
        role.setId(id);
        role.setName(name);
        when(repository.findById(id)).thenReturn(Optional.of(role));
        when(repository.save(any(Role.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void administratorCannotBeUpdatedDeletedOrRepermissioned() {
        stored("ADMINISTRATOR");
        assertThatThrownBy(() -> service.update(id, new RoleRequest("ADMINISTRATOR", "x", null, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("protected");
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.purge(id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.patchPermissions(id, new RolePermissionPatchRequest(null, Set.of(UUID.randomUUID()))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.addPermissions(id, Set.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.removePermissions(id, Set.of())).isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void otherRolesAreUnaffected() {
        stored("SALES");
        assertThatCode(() -> service.patchPermissions(id, new RolePermissionPatchRequest(null, null))).doesNotThrowAnyException();
    }
}
