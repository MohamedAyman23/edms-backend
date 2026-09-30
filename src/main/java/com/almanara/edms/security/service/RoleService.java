package com.almanara.edms.security.service;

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
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RoleService extends AbstractCrudService<Role, UUID, RoleResponse, RoleRequest> {

    private final RoleRepository repository;
    private final RoleMapper mapper;
    private final PermissionRepository permissionRepository;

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
        return "Cannot delete or purge role – it has active users assigned. Reassign or deactivate those users first.";
    }

    // ==================== PROTECTED ROLE ====================

    /** The seeded full-access role. Changing or removing it could lock every administrator out. */
    public static final String PROTECTED_ROLE = "ADMINISTRATOR";

    private static void requireNotProtected(Role role) {
        if (PROTECTED_ROLE.equals(role.getName())) {
            throw new IllegalStateException(
                    "The " + PROTECTED_ROLE + " role is protected and can't be modified or deleted.");
        }
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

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
        Set<Permission> permissions = new HashSet<>(permissionRepository.findAllById(permissionIds));
        if (permissions.size() != permissionIds.size()) {
            throw new ResourceNotFoundException("One or more permission IDs not found");
        }
        return permissions;
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public RoleResponse create(RoleRequest request) {
        log.debug("Creating new role: {}", request.name());
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Role name is required");
        }
        validateRoleNameUniqueness(request.name(), null);
        Role role = mapper.toEntity(request);
        role.setPermissions(validateAndGetPermissions(request.permissionIds()));
        Role saved = repository.save(role);
        log.info("Role created: {}", saved.getName());
        // Audit is handled by AuditAspect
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
        if (request.permissionIds() != null) {
            existing.setPermissions(validateAndGetPermissions(request.permissionIds()));
        }
        Role saved = repository.save(existing);
        log.info("Role updated: {}", saved.getName());
        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard)
    // ====================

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
     * Only the IDs in the request are processed; existing permissions not mentioned
     * remain untouched.
     */
    @Transactional
    public RoleResponse patchPermissions(UUID roleId, RolePermissionPatchRequest request) {
        Role role = getOrThrow(roleId);
        requireNotProtected(role);

        if (request.add() != null && !request.add().isEmpty()) {
            Set<Permission> toAdd = validateAndGetPermissions(request.add());
            role.getPermissions().addAll(toAdd);
        }

        if (request.remove() != null && !request.remove().isEmpty()) {
            role.getPermissions().removeIf(p -> request.remove().contains(p.getId()));
        }

        Role saved = repository.save(role);
        log.info("Permissions patched for role: {}", saved.getName());
        return mapper.toResponse(saved);
    }

    /**
     * Adds permissions to a role (without removing any).
     */
    @Transactional
    public RoleResponse addPermissions(UUID roleId, Set<UUID> permissionIds) {
        Role role = getOrThrow(roleId);
        requireNotProtected(role);
        Set<Permission> toAdd = validateAndGetPermissions(permissionIds);
        role.getPermissions().addAll(toAdd);
        Role saved = repository.save(role);
        log.info("Added {} permissions to role: {}", toAdd.size(), saved.getName());
        return mapper.toResponse(saved);
    }

    /**
     * Removes permissions from a role.
     */
    @Transactional
    public RoleResponse removePermissions(UUID roleId, Set<UUID> permissionIds) {
        Role role = getOrThrow(roleId);
        requireNotProtected(role);
        role.getPermissions().removeIf(p -> permissionIds.contains(p.getId()));
        Role saved = repository.save(role);
        log.info("Removed permissions from role: {}", saved.getName());
        return mapper.toResponse(saved);
    }

}