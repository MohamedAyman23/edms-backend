package com.almanara.edms.shipment.service;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.shipment.dto.ContainerRequest;
import com.almanara.edms.shipment.dto.ContainerResponse;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.repository.ContainerRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ContainerService extends AbstractCrudService<Container, UUID, ContainerResponse, ContainerRequest> {

    private final ContainerRepository repository;
    private final ContainerMapper mapper;
    private final ShipmentRepository shipmentRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Container, UUID> repository() {
        return repository;
    }

    @Override
    protected ContainerMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Container";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("containerNumber", "shipment.id");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("containerNumber", "sealNumber");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("containerNumber", "weightKg", "volumeCbm", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // Containers are not referenced by other entities.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public ContainerResponse create(ContainerRequest request) {
        log.debug("Creating container for shipment: {}", request.shipmentId());

        var shipment = shipmentRepository.findById(request.shipmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + request.shipmentId()));

        Container container = mapper.toEntity(request);
        container.setShipment(shipment);
        Container saved = repository.save(container);
        log.info("Container created: {}", saved.getContainerNumber());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public ContainerResponse update(UUID id, ContainerRequest request) {
        log.debug("Updating container: {}", id);
        Container existing = getOrThrow(id);

        if (!shipmentRepository.existsById(request.shipmentId())) {
            throw new ResourceNotFoundException("Shipment not found: " + request.shipmentId());
        }

        mapper.updateEntityFromRequest(request, existing);
        Container saved = repository.save(existing);
        log.info("Container updated: {}", saved.getContainerNumber());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting container: {}", id);
        Container container = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() (currently false)
        log.info("Container soft-deleted: {}", container.getContainerNumber());
    }


    // ==================== CUSTOM BUSINESS METHOD (hard delete for shipment updates) ====================

    @Transactional
    public void deleteByShipmentId(UUID shipmentId) {
        repository.deleteByShipmentId(shipmentId);
        log.debug("Containers hard-deleted for shipment: {}", shipmentId);
    }
}