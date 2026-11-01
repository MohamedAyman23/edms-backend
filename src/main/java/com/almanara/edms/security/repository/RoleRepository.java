package com.almanara.edms.security.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.security.entity.Role;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

public interface RoleRepository extends BaseRepository<Role, UUID> {

    Optional<Role> findByName(String name);

    /**
     * The system role with this stable key, with a row lock held until the transaction ends. Used to serialise
     * bootstrap registration: concurrent callers queue here instead of both seeing "no users yet".
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Role r WHERE r.systemKey = :systemKey")
    Optional<Role> findBySystemKeyForUpdate(@Param("systemKey") String systemKey);

    boolean existsByName(String name);

    /**
     * Check if role has any active users assigned (for delete validation).
     */
    @Query("SELECT CASE WHEN COUNT(u) > 0 THEN true ELSE false END " +
            "FROM User u JOIN u.roles r WHERE r.id = :roleId AND u.active = true")
    boolean hasActiveUsers(@Param("roleId") UUID roleId);
}