package com.almanara.edms.security.service;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.dto.UserResponse;
import com.almanara.edms.security.dto.UserStatusRequest;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapper;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService extends AbstractCrudService<User, UUID, UserResponse, UserRequest> {

    private final UserRepository repository;
    private final UserMapper mapper;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<User, UUID> repository() {
        return repository;
    }

    @Override
    protected UserMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "User";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("username", "email", "enabled");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("username", "email", "fullName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("username", "email", "fullName", "enabled", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // Users are leaf entities – no hard references from other business tables.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private Set<Role> validateAndGetRoles(Set<UUID> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return new HashSet<>();
        }
        Set<Role> roles = new HashSet<>(roleRepository.findAllById(roleIds));
        if (roles.size() != roleIds.size()) {
            throw new ResourceNotFoundException("One or more role IDs not found");
        }
        return roles;
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public UserResponse create(UserRequest request) {
        log.debug("Creating new user: {}", request.username());
        if (request.username() == null || request.username().isBlank()) {
            throw new IllegalArgumentException("Username is required");
        }
        if (request.email() == null || request.email().isBlank()) {
            throw new IllegalArgumentException("Email is required");
        }
        if (request.password() == null || request.password().isBlank()) {
            throw new IllegalArgumentException("Password is required");
        }

        // Check active‑only? For username/email, we should ignore inactive users.
        if (repository.existsByUsername(request.username())) {
            throw new DuplicateResourceException("Username already exists: " + request.username());
        }
        if (repository.existsByEmail(request.email())) {
            throw new DuplicateResourceException("Email already exists: " + request.email());
        }

        User user = mapper.toEntity(request);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRoles(validateAndGetRoles(request.roleIds()));

        User saved = repository.save(user);
        log.info("User created: {}", saved.getUsername());
        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public UserResponse update(UUID id, UserRequest request) {
        log.debug("Updating user: {}", id);
        User existing = getOrThrow(id);

        String newUsername = request.username();
        if (newUsername != null && !newUsername.isBlank() && !newUsername.equals(existing.getUsername())) {
            if (repository.existsByUsername(newUsername)) {
                throw new DuplicateResourceException("Username already exists: " + newUsername);
            }
        }
        String newEmail = request.email();
        if (newEmail != null && !newEmail.isBlank() && !newEmail.equals(existing.getEmail())) {
            if (repository.existsByEmail(newEmail)) {
                throw new DuplicateResourceException("Email already exists: " + newEmail);
            }
        }

        mapper.updateEntityFromRequest(request, existing);
        if (request.password() != null && !request.password().isBlank()) {
            existing.setPasswordHash(passwordEncoder.encode(request.password()));
        }
        if (request.roleIds() != null) {
            existing.setRoles(validateAndGetRoles(request.roleIds()));
        }

        User saved = repository.save(existing);
        log.info("User updated: {}", saved.getUsername());
        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== ACCOUNT STATUS ====================

    /**
     * Enables, disables or locks a sign-in without touching the rest of the
     * user record (no password needed). Disabled and locked users are refused
     * at login and their existing tokens stop working on the next request
     * (see JwtAuthenticationFilter). Changing your own status is refused so an
     * administrator can't lock themselves out.
     */
    @Transactional
    public UserResponse changeAccountStatus(UUID id, UserStatusRequest.AccountStatus status, String currentUsername) {
        User user = getOrThrow(id);
        if (user.getUsername().equals(currentUsername)) {
            throw new IllegalStateException("You can't change the status of your own account.");
        }
        switch (status) {
            case ENABLED -> {
                user.setEnabled(true);
                user.setAccountNonLocked(true);
            }
            case DISABLED -> user.setEnabled(false);
            case LOCKED -> user.setAccountNonLocked(false);
        }
        User saved = repository.save(user);
        log.info("User {} account status set to {} by {}", saved.getUsername(), status, currentUsername);
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting user: {}", id);
        User user = getOrThrow(id);
        super.delete(id);
        log.info("User soft-deleted: {}", user.getUsername());
    }

}