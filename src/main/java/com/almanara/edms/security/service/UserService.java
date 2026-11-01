package com.almanara.edms.security.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.dto.UserResponse;
import com.almanara.edms.security.dto.UserStatusRequest;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.mapper.UserMapper;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService extends AbstractCrudService<User, UUID, UserResponse, UserRequest> {

    private final UserRepository repository;
    private final UserMapper mapper;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionRevocationService sessionRevocationService;
    private final AuditLogService auditLogService;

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

    // Users are leaf entities - no hard references from other business tables.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    private Set<Role> validateAndGetRoles(Set<UUID> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return new HashSet<>();
        }
        // F8: an inactive (soft-deleted) role is treated as not found, even if the user already holds it.
        Set<Role> roles = roleRepository.findAllById(roleIds).stream()
                .filter(role -> role.isActive())
                .collect(Collectors.toCollection(HashSet::new));
        if (roles.size() != roleIds.size()) {
            throw new ResourceNotFoundException("One or more role IDs not found");
        }
        return roles;
    }

    /**
     * F2: only roles being added are checked, so unchanged roles and removals keep working. A caller can
     * never change their own role set, and can only add roles whose permissions they hold.
     */
    private void assertCanAssignRoles(UUID targetUserId, Set<Role> currentRoles, Set<Role> requestedRoles) {
        Set<UUID> currentIds = currentRoles.stream().map(Role::getId).collect(Collectors.toSet());
        Set<UUID> requestedIds = requestedRoles.stream().map(Role::getId).collect(Collectors.toSet());
        if (currentIds.equals(requestedIds)) {
            return;
        }
        if (targetUserId != null && targetUserId.equals(PermissionGrantGuard.currentUserId())) {
            throw new AccessDeniedException("You cannot change your own roles");
        }
        Set<String> addedPermissions = requestedRoles.stream()
                .filter(role -> !currentIds.contains(role.getId()))
                .flatMap(role -> role.getPermissions().stream())
                .map(Permission::getName)
                .collect(Collectors.toSet());
        PermissionGrantGuard.assertCallerHolds(addedPermissions, "Cannot assign the requested roles");
    }

    /**
     * An administrator account can only be modified by another administrator, so a holder of USER_UPDATE alone
     * can't lock, rewrite or delete it. Identity is the system role key, never the display name.
     */
    private void assertActorMayModify(User target) {
        if (!holdsAdministratorRole(target, false)) {
            return;
        }
        User actor = repository.findById(PermissionGrantGuard.currentUserId()).orElse(null);
        if (actor == null || !holdsAdministratorRole(actor, true)) {
            throw new AccessDeniedException("Only an administrator can modify an administrator account");
        }
    }

    private static boolean holdsAdministratorRole(User user, boolean activeOnly) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(role -> role.isSystemRole(RoleService.ADMINISTRATOR_SYSTEM_KEY)
                        && (!activeOnly || role.isActive()));
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public UserResponse create(UserRequest request) {
        log.debug("Creating new user: {}", request.username());
        if (request.username() == null || request.username().isBlank()) {
            throw new BadRequestException("Username is required");
        }
        if (request.email() == null || request.email().isBlank()) {
            throw new BadRequestException("Email is required");
        }
        if (request.password() == null || request.password().isBlank()) {
            throw new BadRequestException("Password is required");
        }
        if (repository.existsByUsername(request.username())) {
            throw new DuplicateResourceException("Username already exists: " + request.username());
        }
        if (repository.existsByEmail(request.email())) {
            throw new DuplicateResourceException("Email already exists: " + request.email());
        }

        User user = mapper.toEntity(request);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        Set<Role> roles = validateAndGetRoles(request.roleIds());
        assertCanAssignRoles(null, Set.of(), roles);
        user.setRoles(roles);

        User saved = repository.save(user);
        log.info("User created: {}", saved.getUsername());
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public UserResponse update(UUID id, UserRequest request) {
        log.debug("Updating user: {}", id);
        User existing = getOrThrow(id);
        assertActorMayModify(existing);
        boolean wasEnabled = existing.isEnabled();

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

        Set<Role> roles = null;
        if (request.roleIds() != null) {
            roles = validateAndGetRoles(request.roleIds());
            assertCanAssignRoles(existing.getId(), existing.getRoles(), roles);
            // S2: a role set without the system role must not remove the last active administrator; checked after
            // validation and authorization, before anything is changed (LastAdministratorGuard)
            if (roles.stream().noneMatch(role -> role.isSystemRole(RoleService.ADMINISTRATOR_SYSTEM_KEY))) {
                LastAdministratorGuard.assertNotLastActiveAdministrator(repository, roleRepository, id);
            }
        }

        mapper.updateEntityFromRequest(request, existing);

        boolean passwordChanged = request.password() != null && !request.password().isBlank();
        if (passwordChanged) {
            existing.setPasswordHash(passwordEncoder.encode(request.password()));
        }
        if (roles != null) {
            // Roles/permissions are loaded live on every request, so a role change applies immediately
            // without forcing the user to log in again.
            existing.setRoles(roles);
        }

        User saved = repository.save(existing);

        // Password change or deactivation must kill existing sessions (AUTH-03).
        // Revoking refresh tokens on disable also prevents a later re-enable from resurrecting old sessions.
        if (passwordChanged || (wasEnabled && !saved.isEnabled())) {
            sessionRevocationService.revokeAllSessions(saved.getId());
        }

        log.info("User updated: {}", saved.getUsername());
        return mapper.toResponse(saved);
    }

    // ==================== ACCOUNT STATUS ====================

    /**
     * Enables, disables or locks a sign-in without touching the rest of the user record (no password needed).
     * Disabled and locked users are refused at login and every session is revoked at once. Changing your own
     * status is refused so an administrator can't lock themselves out.
     */
    @Transactional
    public UserResponse changeAccountStatus(UUID id, UserStatusRequest.AccountStatus status, String currentUsername) {
        User user = getOrThrow(id);
        // Compared by stable id, not username (usernames can change).
        if (user.getId().equals(PermissionGrantGuard.currentUserId())) {
            throw new ConflictException("You can't change the status of your own account.");
        }
        assertActorMayModify(user);
        if (status != UserStatusRequest.AccountStatus.ENABLED) {
            LastAdministratorGuard.assertNotLastActiveAdministrator(repository, roleRepository, id); // S2
        }
        Map<String, Object> before = Map.of("enabled", user.isEnabled(), "accountNonLocked", user.isAccountNonLocked());
        switch (status) {
            case ENABLED -> {
                user.setEnabled(true);
                user.setAccountNonLocked(true);
            }
            case DISABLED -> user.setEnabled(false);
            case LOCKED -> user.setAccountNonLocked(false);
        }
        User saved = repository.save(user);
        auditLogService.logAction("User", id.toString(), "ACCOUNT_STATUS_CHANGE", before,
                Map.of("enabled", saved.isEnabled(), "accountNonLocked", saved.isAccountNonLocked()));
        if (status != UserStatusRequest.AccountStatus.ENABLED) {
            sessionRevocationService.revokeAllSessions(saved.getId());
        }
        log.info("User {} account status set to {} by {}", saved.getUsername(), status, currentUsername);
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (soft) ====================
    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting user: {}", id);
        User user = getOrThrow(id);
        assertActorMayModify(user);
        LastAdministratorGuard.assertNotLastActiveAdministrator(repository, roleRepository, id); // S2

        // Belt and braces: even if soft-deleted rows were ever visible to a query, the account is disabled
        // and every session is revoked in the same transaction.
        user.setEnabled(false);
        repository.save(user);
        sessionRevocationService.revokeAllSessions(id);

        super.delete(id);
        log.info("User soft-deleted: {}", user.getUsername());
    }
}