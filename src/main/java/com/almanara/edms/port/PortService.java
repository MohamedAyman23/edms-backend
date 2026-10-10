package com.almanara.edms.port;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.port.dto.PortRequest;
import com.almanara.edms.port.dto.PortResponse;
import com.almanara.edms.port.entity.Port;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PortService extends AbstractCrudService<Port, UUID, PortResponse, PortRequest> {

    private final PortRepository repository;
    private final PortMapper mapper;

    // Valid port types
    private static final Set<String> VALID_PORT_TYPES = Set.of("SEA", "AIR", "LAND");

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Port, UUID> repository() {
        return repository;
    }

    @Override
    protected PortMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Port";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("country", "portType", "unlocode");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "unlocode", "country");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "country", "portType", "unlocode", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge port – it has active shipments. Archive or reassign shipments first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    /**
     * Validates that the UN/LOCODE is unique among ACTIVE ports.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateUnlocodeUniqueness(String unlocode, UUID excludeId) {
        if (unlocode == null || unlocode.isBlank()) return;

        repository.findByUnlocode(unlocode)
                .filter(port -> port.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("UN/LOCODE already exists: " + unlocode);
                    }
                });
    }

    /**
     * Validates port type.
     */
    private void validatePortType(String portType) {
        if (portType == null || portType.isBlank()) {
            throw new BadRequestException("Port type is required (SEA, AIR, or LAND)");
        }
        if (!VALID_PORT_TYPES.contains(portType.toUpperCase())) {
            throw new InvalidFilterException("Invalid port type: " + portType + ". Allowed: SEA, AIR, LAND");
        }
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public PortResponse create(PortRequest request) {
        log.debug("Creating new port: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new BadRequestException("Port name is required");
        }
        if (request.unlocode() == null || request.unlocode().isBlank()) {
            throw new BadRequestException("UN/LOCODE is required");
        }
        validatePortType(request.portType());

        validateUnlocodeUniqueness(request.unlocode(), null);

        Port entity = mapper.toEntity(request);
        entity.setPortType(request.portType().toUpperCase());

        Port saved = repository.save(entity);
        log.info("Port created successfully: {} ({})", saved.getName(), saved.getUnlocode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public PortResponse update(UUID id, PortRequest request) {
        log.debug("Updating port: {}", id);

        Port existing = getOrThrow(id);

        String newUnlocode = request.unlocode();
        if (newUnlocode != null && !newUnlocode.isBlank() && !newUnlocode.equals(existing.getUnlocode())) {
            validateUnlocodeUniqueness(newUnlocode, id);
        }

        if (request.portType() != null && !request.portType().isBlank()) {
            validatePortType(request.portType());
        }

        mapper.updateEntityFromRequest(request, existing);
        if (request.portType() != null) {
            existing.setPortType(request.portType().toUpperCase());
        }

        Port saved = repository.save(existing);
        log.info("Port updated successfully: {} ({})", saved.getName(), saved.getUnlocode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting port: {}", id);
        Port port = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Port soft-deleted successfully: {} ({})", port.getName(), port.getUnlocode());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public PortResponse findByUnlocode(String unlocode) {
        Port entity = repository.findByUnlocode(unlocode)
                .orElseThrow(() -> new ResourceNotFoundException("Port not found with UN/LOCODE: " + unlocode));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public PortResponse findByNameAndCountry(String name, String country) {
        Port entity = repository.findByNameAndCountry(name, country)
                .orElseThrow(() -> new ResourceNotFoundException("Port not found with name: " + name + " and country: " + country));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByUnlocode(String unlocode) {
        return repository.existsByUnlocode(unlocode);
    }
}