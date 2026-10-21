package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.security.dto.PermissionRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.mapper.PermissionMapperImpl;
import com.almanara.edms.security.repository.PermissionRepository;

/**
 * DOC-GAP-11 follow-up (decisions 23 DL-15): a rename re-points an authority for every holder without the role grant
 * checks. A permission held by an active role cannot be renamed, and system-level names can neither be renamed nor be
 * taken by a rename.
 */
class PermissionServiceSystemNameTest {

    private final PermissionRepository repository = mock(PermissionRepository.class);
    private PermissionService service;

    @BeforeEach
    void setUp() {
        service = new PermissionService(repository, new PermissionMapperImpl());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByName(any())).thenReturn(Optional.empty());
    }

    @Test
    void aSystemLevelPermissionCannotBeRenamed() {
        Permission userUpdate = permission("USER_UPDATE");

        assertThatThrownBy(() -> service.update(userUpdate.getId(), new PermissionRequest("USER_UPDATE_OLD", null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("USER_UPDATE -> USER_UPDATE_OLD");
        assertThat(userUpdate.getName()).isEqualTo("USER_UPDATE");
        verify(repository, never()).save(any());
    }

    @Test
    void noPermissionCanBeRenamedToASystemLevelName() {
        Permission shipmentRead = permission("SHIPMENT_READ");

        assertThatThrownBy(() -> service.update(shipmentRead.getId(), new PermissionRequest("USER_UPDATE", null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("SHIPMENT_READ -> USER_UPDATE");
        assertThat(shipmentRead.getName()).isEqualTo("SHIPMENT_READ");
        verify(repository, never()).save(any());
    }

    @Test
    void everyListedNameIsProtectedInBothDirections() {
        for (String name : RoleService.NEVER_ONBOARDABLE_PERMISSIONS) {
            Permission system = permission(name);
            Permission ordinary = permission("CUSTOM_" + name.hashCode());
            assertThatThrownBy(() -> service.update(system.getId(), new PermissionRequest(name + "_X", null)))
                    .as(name).isInstanceOf(BadRequestException.class);
            assertThatThrownBy(() -> service.update(ordinary.getId(), new PermissionRequest(name, null)))
                    .as(name).isInstanceOf(BadRequestException.class);
        }
        verify(repository, never()).save(any());
    }

    @Test
    void aSystemLevelPermissionKeepsItsNameWhileItsDescriptionChanges() {
        Permission userUpdate = permission("USER_UPDATE");

        service.update(userUpdate.getId(), new PermissionRequest("USER_UPDATE", "Can update users and their roles"));

        assertThat(userUpdate.getName()).isEqualTo("USER_UPDATE");
        assertThat(userUpdate.getDescription()).isEqualTo("Can update users and their roles");
    }

    @Test
    void anUnassignedOrdinaryPermissionCanStillBeRenamed() {
        Permission custom = permission("REPORT_EXPORT_DRAFT");

        service.update(custom.getId(), new PermissionRequest("REPORT_EXPORT", null));

        assertThat(custom.getName()).isEqualTo("REPORT_EXPORT");
    }

    @Test
    void aPermissionHeldByAnActiveRoleCannotBeRenamed() {
        // Renaming SHIPMENT_READ (held by a role) to DOCUMENT_PURGE would give every holder the purge authority
        // that no role API could grant (decisions 23 DL-15).
        Permission held = permission("SHIPMENT_READ");
        when(repository.hasActiveRoles(held.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.update(held.getId(), new PermissionRequest("DOCUMENT_PURGE", null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("held by an active role");
        assertThat(held.getName()).isEqualTo("SHIPMENT_READ");
        verify(repository, never()).save(any());
    }

    @Test
    void aHeldPermissionKeepsItsNameWhileItsDescriptionChanges() {
        Permission held = permission("SHIPMENT_READ");
        when(repository.hasActiveRoles(held.getId())).thenReturn(true);

        service.update(held.getId(), new PermissionRequest("SHIPMENT_READ", "Can view shipments"));

        assertThat(held.getDescription()).isEqualTo("Can view shipments");
    }

    @Test
    void aRenameLocksThePermissionRowBeforeItsHeldByAnActiveRoleCheck() {
        // DL-19: without the lock a concurrent role edit could link the permission between the check and the commit
        Permission custom = permission("REPORT_EXPORT_DRAFT");

        service.update(custom.getId(), new PermissionRequest("REPORT_EXPORT", null));

        InOrder order = inOrder(repository);
        order.verify(repository).lockForRename(custom.getId());
        order.verify(repository).hasActiveRoles(custom.getId());
        order.verify(repository).save(custom);
    }

    @Test
    void anUpdateThatKeepsTheNameTakesNoRenameLock() {
        Permission held = permission("SHIPMENT_READ");

        service.update(held.getId(), new PermissionRequest("SHIPMENT_READ", "Can view shipments"));

        verify(repository, never()).lockForRename(any());
    }

    private Permission permission(String name) {
        Permission permission = new Permission();
        permission.setId(UUID.randomUUID());
        permission.setActive(true);
        permission.setName(name);
        when(repository.findById(permission.getId())).thenReturn(Optional.of(permission));
        return permission;
    }
}
