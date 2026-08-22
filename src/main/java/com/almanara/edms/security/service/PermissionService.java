package com.almanara.edms.security.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.security.dto.PermissionRequest;
import com.almanara.edms.security.dto.PermissionResponse;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.mapper.PermissionMapper;
import com.almanara.edms.security.repository.PermissionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class PermissionService extends AbstractCrudService<Permission, UUID, PermissionResponse, PermissionRequest> {

    private final PermissionRepository repository;
    private final PermissionMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Permission, UUID> repository() {
        return repository;
    }

    @Override
    protected PermissionMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Permission";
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
        return repository.hasActiveRoles(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge permission – it is assigned to active roles. Reassign or deactivate those roles first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(permission -> permission.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Permission name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public PermissionResponse create(PermissionRequest request) {
        log.debug("Creating new permission: {}", request.name());
        validateNameUniqueness(request.name(), null);
        Permission entity = mapper.toEntity(request);
        Permission saved = repository.save(entity);
        log.info("Permission created: {}", saved.getName());
        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public PermissionResponse update(UUID id, PermissionRequest request) {
        log.debug("Updating permission: {}", id);
        Permission existing = getOrThrow(id);
        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }
        mapper.updateEntityFromRequest(request, existing);
        Permission saved = repository.save(existing);
        log.info("Permission updated: {}", saved.getName());
        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting permission: {}", id);
        Permission permission = getOrThrow(id);
        super.delete(id);
        log.info("Permission soft-deleted: {}", permission.getName());
    }

}