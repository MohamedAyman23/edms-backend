package com.almanara.edms.security.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.security.entity.Permission;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PermissionRepository extends BaseRepository<Permission, UUID> {
    Optional<Permission> findByName(String name);

    @Query("SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END " +
            "FROM Role r JOIN r.permissions p WHERE p.id = :permissionId AND r.active = true")
    boolean hasActiveRoles(@Param("permissionId") UUID permissionId);
}