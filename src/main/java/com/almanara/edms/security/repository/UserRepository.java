package com.almanara.edms.security.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.security.entity.User;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends BaseRepository<User, UUID> {

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    /**
     * Optimized query: fetches user, roles, and permissions in a single query.
     * Eliminates N+1 problem for login.
     */
    @Query("SELECT u FROM User u " +
            "LEFT JOIN FETCH u.roles r " +
            "LEFT JOIN FETCH r.permissions " +
            "WHERE u.username = :username")
    Optional<User> findByUsernameWithRolesAndPermissions(@Param("username") String username);

    // UserRepository.java (mirror your existing
    // findByUsernameWithRolesAndPermissions)
    @Query("select distinct u from User u left join fetch u.roles r left join fetch r.permissions where u.id = :id")
    Optional<User> findByIdWithRolesAndPermissions(@Param("id") UUID id);
}