package com.almanara.edms.security.service;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.security.dto.RolePermissionPatchRequest;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.dto.RoleResponse;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.mapper.RoleMapper;
import com.almanara.edms.security.repository.PermissionRepository;
import com.almanara.edms.security.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class RoleService extends AbstractCrudService<Role, UUID, RoleResponse, RoleRequest> {

    /**
     * Permissions that must NEVER appear on an hr_assignable role, regardless
     * of what the roles table says. This is a code-level invariant so it
     * cannot be defeated by an admin flipping hr_assignable on ADMINISTRATOR
     * or on any custom role.
     *
     * Every name is a seeded permission: user, role and permission administration (USER_UPDATE also changes a
     * user's roles), the audit trail, system settings and system metrics. Read-only user, role and permission
     * access is not listed (the seeded MANAGEMENT role holds it). EmployeeService applies the same list.
     * Keep this list in sync whenever a new system-level permission is added
     * (PermissionCatalogueConsistencyPostgresTest checks it against the seed).
     */
    public static final Set<String> NEVER_ONBOARDABLE_PERMISSIONS = Set.of(
            "USER_CREATE", "USER_UPDATE", "USER_DELETE", "USER_PURGE",
            "ROLE_CREATE", "ROLE_UPDATE", "ROLE_DELETE", "ROLE_PURGE",
            "PERMISSION_CREATE", "PERMISSION_UPDATE", "PERMISSION_DELETE", "PERMISSION_PURGE",
            "AUDIT_READ",
            "SETTINGS_CREATE", "SETTINGS_UPDATE", "SETTINGS_DELETE", "SYSTEM_SETTING_PURGE",
            "SYSTEM_METRICS_READ");

    private final RoleRepository repository;
    private final RoleMapper mapper;
    private final PermissionRepository permissionRepository;
    private final AuditLogService auditLogService;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Role, UUID> repository() {
        return repository;
    }

    @Override
    protected RoleMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Role";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveUsers(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge role – it has active users assigned. "
                + "Reassign or deactivate those users first.";
    }

    // ==================== PROTECTED ROLE ====================

    /** The seeded full-access role. Changing or removing it could lock every administrator out. */
    public static final String PROTECTED_ROLE = "ADMINISTRATOR";

    private static void requireNotProtected(Role role) {
        if (PROTECTED_ROLE.equals(role.getName())) {
            throw new ConflictException(
                    "The " + PROTECTED_ROLE + " role is protected and can't be modified or deleted.");
        }
    }

    // ==================== UNIQUENESS VALIDATION ====================

    private void validateRoleNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank())
            return;

        repository.findByName(name)
                .filter(role -> role.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Role name already exists: " + name);
                    }
                });
    }

    private Set<Permission> validateAndGetPermissions(Set<UUID> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return new HashSet<>();
        }
        // DL-19: lock before the names are read, so a concurrent rename either waits or is seen by the grant checks
        permissionRepository.lockForGrant(permissionIds);
        // F8: an inactive (soft-deleted) permission is treated as not found, even if the role already has it.
        Set<Permission> permissions = permissionRepository.findAllById(permissionIds).stream()
                .filter(permission -> permission.isActive())
                .collect(Collectors.toCollection(HashSet::new));
        if (permissions.size() != permissionIds.size()) {
            throw new ResourceNotFoundException("One or more permission IDs not found");
        }
        return permissions;
    }

    /**
     * Enforces the code-level invariant: a role cannot be hr_assignable while
     * carrying any system-level permission. Called on every mutation of a
     * role's permission set or its hr_assignable flag.
     */
    private void assertHrAssignableConsistency(boolean hrAssignable, Set<Permission> perms) {
        if (!hrAssignable) {
            return; // no constraint when the flag is off
        }

        Set<String> offenders = perms.stream()
                .map(permission -> permission.getName())
                .filter(NEVER_ONBOARDABLE_PERMISSIONS::contains)
                .collect(Collectors.toSet());

        if (!offenders.isEmpty()) {
            throw new BadRequestException(
                    "Role cannot be hr_assignable while carrying system-level "
                            + "permissions: " + offenders);
        }
    }

    /**
     * F2: the caller must hold every permission being added to the role. Permissions the role already has
     * are not rechecked, and removals never reach this guard.
     */
    private void assertCanAddPermissions(Role role, Set<Permission> requested) {
        Set<UUID> currentIds = role.getPermissions().stream()
                .map(permission -> permission.getId())
                .collect(Collectors.toSet());
        Set<String> added = requested.stream()
                .filter(permission -> !currentIds.contains(permission.getId()))
                .map(permission -> permission.getName())
                .collect(Collectors.toSet());
        PermissionGrantGuard.assertCallerHolds(added, "Cannot add permissions to role '" + role.getName() + "'");
    }

    /** F4: these endpoints are not CRUD methods, so the audit aspect does not see them. */
    private void auditPermissionChange(Role role, List<String> before) {
        auditLogService.logAction("Role", role.getId().toString(), "PERMISSIONS_CHANGE", before,
                permissionNames(role));
    }

    private static List<String> permissionNames(Role role) {
        return role.getPermissions().stream().map(permission -> permission.getName()).sorted().toList();
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public RoleResponse create(RoleRequest request) {
        log.debug("Creating new role: {}", request.name());
        if (request.name() == null || request.name().isBlank()) {
            throw new BadRequestException("Role name is required");
        }
        validateRoleNameUniqueness(request.name(), null);

        Role role = mapper.toEntity(request);

        boolean hrAssignable = Boolean.TRUE.equals(request.hrAssignable());
        Set<Permission> perms = validateAndGetPermissions(request.permissionIds());
        assertHrAssignableConsistency(hrAssignable, perms);
        assertCanAddPermissions(role, perms);

        role.setHrAssignable(hrAssignable);
        role.setPermissions(perms);

        Role saved = repository.save(role);
        log.info("Role created: {} (hrAssignable={})", saved.getName(), saved.isHrAssignable());
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public RoleResponse update(UUID id, RoleRequest request) {
        log.debug("Updating role: {}", id);
        Role existing = getOrThrow(id);
        requireNotProtected(existing);
        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateRoleNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);

        // hrAssignable: only change when the caller explicitly sent a value.
        Boolean requestedHrAssignable = request.hrAssignable();
        boolean targetHrAssignable = requestedHrAssignable != null
                ? requestedHrAssignable
                : existing.isHrAssignable();

        // permissions: only change when the caller sent a set.
        Set<Permission> targetPerms = request.permissionIds() != null
                ? validateAndGetPermissions(request.permissionIds())
                : existing.getPermissions();

        assertHrAssignableConsistency(targetHrAssignable, targetPerms);
        assertCanAddPermissions(existing, targetPerms);

        existing.setHrAssignable(targetHrAssignable);
        existing.setPermissions(targetPerms);

        Role saved = repository.save(existing);
        log.info("Role updated: {} (hrAssignable={})", saved.getName(), saved.isHrAssignable());
        return mapper.toResponse(saved);
    }

    // ==================== DELETE ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting role: {}", id);
        Role role = getOrThrow(id);
        requireNotProtected(role);
        super.delete(id);
        log.info("Role soft-deleted: {}", role.getName());
    }

    @Override
    @Transactional
    public void purge(UUID id) {
        repository.findById(id).ifPresent(RoleService::requireNotProtected);
        super.purge(id);
    }

    // ==================== PERMISSION PATCH METHODS ====================

    /**
     * Adds and removes permissions in a single atomic operation.
     * Only the IDs in the request are processed; existing permissions not
     * mentioned remain untouched.
     */
    @Transactional
    public RoleResponse patchPermissions(UUID roleId, RolePermissionPatchRequest request) {
        Role role = getOrThrow(roleId);
        requireNotProtected(role);
        List<String> before = permissionNames(role);

        if (request.add() != null && !request.add().isEmpty()) {
            Set<Permission> toAdd = validateAndGetPermissions(request.add());
            assertCanAddPermissions(role, toAdd);
            role.getPermissions().addAll(toAdd);
        }

        if (request.remove() != null && !request.remove().isEmpty()) {
            role.getPermissions().removeIf(p -> request.remove().contains(p.getId()));
        }

        assertHrAssignableConsistency(role.isHrAssignable(), role.getPermissions());

        Role saved = repository.save(role);
        auditPermissionChange(saved, before);
        log.info("Permissions patched for role: {} (hrAssignable={})",
                saved.getName(), saved.isHrAssignable());
        return mapper.toResponse(saved);
    }

    /**
     * Adds permissions to a role (without removing any).
     */
    @Transactional
    public RoleResponse addPermissions(UUID roleId, Set<UUID> permissionIds) {
        Role role = getOrThrow(roleId);
        requireNotProtected(role);
        List<String> before = permissionNames(role);
        Set<Permission> toAdd = validateAndGetPermissions(permissionIds);
        assertCanAddPermissions(role, toAdd);
        role.getPermissions().addAll(toAdd);

        assertHrAssignableConsistency(role.isHrAssignable(), role.getPermissions());

        Role saved = repository.save(role);
        auditPermissionChange(saved, before);
        log.info("Added {} permissions to role: {}", toAdd.size(), saved.getName());
        return mapper.toResponse(saved);
    }

    /**
     * Removes permissions from a role.
     * Guard runs too so the pattern is uniform — removing cannot introduce
     * an offender, but the check is cheap and keeps the invariant explicit.
     */
    @Transactional
    public RoleResponse removePermissions(UUID roleId, Set<UUID> permissionIds) {
        Role role = getOrThrow(roleId);
        requireNotProtected(role);
        List<String> before = permissionNames(role);
        role.getPermissions().removeIf(p -> permissionIds.contains(p.getId()));

        assertHrAssignableConsistency(role.isHrAssignable(), role.getPermissions());

        Role saved = repository.save(role);
        auditPermissionChange(saved, before);
        log.info("Removed permissions from role: {}", saved.getName());
        return mapper.toResponse(saved);
    }
}