package com.almanara.edms.security.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.security.entity.Permission;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PermissionRepository extends BaseRepository<Permission, UUID> {
    Optional<Permission> findByName(String name);

    @Query("SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END " +
            "FROM Role r JOIN r.permissions p WHERE p.id = :permissionId AND r.active = true")
    boolean hasActiveRoles(@Param("permissionId") UUID permissionId);

    /**
     * Locks the permission row against a concurrent grant until the transaction ends (Spec 011 DL-19): a rename takes
     * it before its held-by-an-active-role check, so a role edit that links the permission either commits first (and
     * the check sees it) or waits and then reads the new name.
     */
    @Query(value = "SELECT id FROM permissions WHERE id = :id FOR UPDATE", nativeQuery = true)
    List<UUID> lockForRename(@Param("id") UUID id);

    /**
     * Share-locks the permission rows a role edit is about to grant, in id order, before their names are read: a
     * concurrent rename then waits for the edit, or the edit reads the renamed names (Spec 011 DL-19).
     */
    @Query(value = "SELECT id FROM permissions WHERE id IN (:ids) ORDER BY id FOR SHARE", nativeQuery = true)
    List<UUID> lockForGrant(@Param("ids") Collection<UUID> ids);
}