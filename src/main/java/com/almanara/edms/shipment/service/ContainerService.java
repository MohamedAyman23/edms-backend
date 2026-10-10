package com.almanara.edms.shipment.service;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.containertype.entity.ContainerType;
import com.almanara.edms.containertype.ContainerTypeRepository;
import com.almanara.edms.shipment.dto.ContainerRequest;
import com.almanara.edms.shipment.dto.ContainerResponse;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.repository.ContainerRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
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
    private final ContainerTypeRepository containerTypeRepository;

    // ========== BASE OVERRIDES ==========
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
        return Set.of("containerNumber", "grossWeight", "netWeight", "volumeCbm", "createdAt", "updatedAt");
    }

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ========== CREATE ==========
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ContainerResponse create(ContainerRequest request) {
        log.debug("Creating container...");

        Container container = mapper.toEntity(request);

        // ⬇️ Link shipment only if provided
        if (request.shipmentId() != null) {
            var shipment = shipmentRepository.findById(request.shipmentId())
                    .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + request.shipmentId()));
            container.setShipment(shipment);
        } else {
            container.setShipment(null);
        }

        // Set containerType if provided
        if (request.containerTypeId() != null) {
            ContainerType containerType = containerTypeRepository.findById(request.containerTypeId())
                    .orElseThrow(() -> new ResourceNotFoundException("Container type not found: " + request.containerTypeId()));
            container.setContainerType(containerType);
        }

        Container saved = repository.save(container);
        log.info("Container created: {}", saved.getContainerNumber());
        return mapper.toResponse(saved);
    }

    // ========== UPDATE ==========
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ContainerResponse update(UUID id, ContainerRequest request) {
        log.debug("Updating container: {}", id);
        Container existing = getOrThrow(id);

        // Update scalar fields
        mapper.updateEntityFromRequest(request, existing);

        // Update shipment if provided
        if (request.shipmentId() != null) {
            if (!shipmentRepository.existsById(request.shipmentId())) {
                throw new ResourceNotFoundException("Shipment not found: " + request.shipmentId());
            }
            // We need to fetch the Shipment entity to set it
            var shipment = shipmentRepository.getReferenceById(request.shipmentId());
            existing.setShipment(shipment);
        } else {
            // If shipmentId is null, detach from current shipment
            existing.setShipment(null);
        }

        // Update containerType
        if (request.containerTypeId() != null) {
            ContainerType containerType = containerTypeRepository.findById(request.containerTypeId())
                    .orElseThrow(() -> new ResourceNotFoundException("Container type not found: " + request.containerTypeId()));
            existing.setContainerType(containerType);
        } else {
            existing.setContainerType(null);
        }

        Container saved = repository.save(existing);
        log.info("Container updated: {}", saved.getContainerNumber());
        return mapper.toResponse(saved);
    }

    // ========== DELETE ==========
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting container: {}", id);
        Container container = getOrThrow(id);
        super.delete(id);
        log.info("Container soft-deleted: {}", container.getContainerNumber());
    }

    // ========== PURGE (evicts the cached shipments that embed containers) ==========
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void purge(UUID id) {
        super.purge(id);
    }

    // ========== CUSTOM METHOD FOR SHIPMENT SERVICE ==========
    @Transactional
    public void deleteByShipmentId(UUID shipmentId) {
        repository.deleteByShipmentId(shipmentId);
        log.debug("Containers hard-deleted for shipment: {}", shipmentId);
    }

    /**
     * Fetches a Container entity by ID, throwing ResourceNotFoundException if not found.
     * Public wrapper for the protected getOrThrow method.
     */
    public Container findEntityById(UUID id) {
        return getOrThrow(id);
    }

}