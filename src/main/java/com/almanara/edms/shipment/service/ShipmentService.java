package com.almanara.edms.shipment.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.filter.GenericSpecificationBuilder;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.consignee.ConsigneeRepository;
import com.almanara.edms.consignee.entity.Consignee;
import com.almanara.edms.containertype.ContainerTypeRepository;
import com.almanara.edms.containertype.entity.ContainerType;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.ShipmentDocumentLink;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.freightforwarder.FreightForwarderRepository;
import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import com.almanara.edms.incoterm.IncotermRepository;
import com.almanara.edms.incoterm.entity.Incoterm;
import com.almanara.edms.notifyparty.NotifyPartyRepository;
import com.almanara.edms.notifyparty.entity.NotifyParty;
import com.almanara.edms.port.PortRepository;
import com.almanara.edms.port.entity.Port;
import com.almanara.edms.shipment.dto.ContainerRequest;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.dto.ShipmentResponse;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.enums.ShipmentStatus;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapper;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shippingline.ShippingLineRepository;
import com.almanara.edms.shippingline.entity.ShippingLine;
import com.almanara.edms.shippingterm.ShippingTermRepository;
import com.almanara.edms.shippingterm.entity.ShippingTerm;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentService extends AbstractCrudService<Shipment, UUID, ShipmentResponse, ShipmentRequest> {

    private final ShipmentRepository repository;
    private final ShipmentMapper mapper;
    private final CustomerRepository customerRepository;
    private final ConsigneeRepository consigneeRepository;
    private final NotifyPartyRepository notifyPartyRepository;
    private final PortRepository portRepository;
    private final IncotermRepository incotermRepository;
    private final ShippingTermRepository shippingTermRepository;
    private final ShippingLineRepository shippingLineRepository;
    private final FreightForwarderRepository freightForwarderRepository;
    private final GeneratedDocumentRepository generatedDocumentRepository;
    private final ContainerService containerService;
    private final ContainerMapper containerMapper;
    private final SequenceNumberService sequenceNumberService;
    private final ContainerTypeRepository containerTypeRepository;
    private final GovernmentFileService governmentFileService;

    // ==================== BASE OVERRIDES ====================

    @Override
    protected BaseRepository<Shipment, UUID> repository() {
        return repository;
    }

    @Override
    protected ShipmentMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Shipment";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("shipmentNumber", "status", "customer.id");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("shipmentNumber", "vessel", "voyage", "blNumber", "bookingReference");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("shipmentNumber", "status", "shippingDate", "arrivalDate", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveContainers(id) || repository.hasActiveDocuments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge shipment – it has active containers or linked documents. " +
                "Archive or remove those records first.";
    }

    // ==================== CODE GENERATION ====================

    private String generateShipmentNumber() {
        String dateStr = LocalDate.now().format(DateTimeFormatter.ofPattern("yyMMdd"));
        long seq = sequenceNumberService.getNextSequenceForKey("shipment_" + dateStr);
        return "SHP-" + dateStr + "-" + String.format("%03d", seq);
    }

    // ==================== UNIQUENESS VALIDATION ====================

    private void validateShipmentNumberUniqueness(String shipmentNumber, UUID excludeId) {
        if (shipmentNumber == null || shipmentNumber.isBlank())
            return;

        if (excludeId == null) {
            if (repository.existsByShipmentNumber(shipmentNumber)) {
                throw new DuplicateResourceException("Shipment number already exists: " + shipmentNumber);
            }
        } else {
            repository.findByShipmentNumber(shipmentNumber)
                    .filter(existing -> !existing.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Shipment number already exists: " + shipmentNumber);
                    });
        }
    }

    // ==================== STATUS TRANSITION ====================

    private void validateStatusTransition(ShipmentStatus current, ShipmentStatus target) {
        if (current == target)
            return;

        switch (current) {
            case PLANNED -> {
                if (target != ShipmentStatus.CONFIRMED && target != ShipmentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target);
                }
            }
            case CONFIRMED -> {
                if (target != ShipmentStatus.IN_TRANSIT && target != ShipmentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target);
                }
            }
            case IN_TRANSIT -> {
                if (target != ShipmentStatus.ARRIVED && target != ShipmentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target);
                }
            }
            case ARRIVED -> {
                if (target != ShipmentStatus.DELIVERED && target != ShipmentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target);
                }
            }
            case DELIVERED -> throw new InvalidStateTransitionException("Delivered shipments cannot be changed.");
            case CANCELLED -> throw new InvalidStateTransitionException("Cannot transition from CANCELLED state.");
            default -> throw new InvalidStateTransitionException("Unknown status: " + current);
        }
    }

    // ==================== PRIVATE HELPERS - OPTIMISED REFERENCES
    // ====================

    private Customer getCustomerReference(UUID id) {
        return id == null ? null : customerRepository.getReferenceById(id);
    }

    private Consignee getConsigneeReference(UUID id) {
        return id == null ? null : consigneeRepository.getReferenceById(id);
    }

    private NotifyParty getNotifyPartyReference(UUID id) {
        return id == null ? null : notifyPartyRepository.getReferenceById(id);
    }

    private Port getPortReference(UUID id) {
        return id == null ? null : portRepository.getReferenceById(id);
    }

    private Incoterm getIncotermReference(UUID id) {
        return id == null ? null : incotermRepository.getReferenceById(id);
    }

    private ShippingTerm getShippingTermReference(UUID id) {
        return id == null ? null : shippingTermRepository.getReferenceById(id);
    }

    private ShippingLine getShippingLineReference(UUID id) {
        return id == null ? null : shippingLineRepository.getReferenceById(id);
    }

    private FreightForwarder getFreightForwarderReference(UUID id) {
        return id == null ? null : freightForwarderRepository.getReferenceById(id);
    }

    private void setRelations(ShipmentRequest request, Shipment shipment) {
        shipment.setCustomer(getCustomerReference(request.customerId()));
        shipment.setConsignee(getConsigneeReference(request.consigneeId()));
        shipment.setNotifyParty(getNotifyPartyReference(request.notifyPartyId()));
        shipment.setPortOfLoading(getPortReference(request.portOfLoadingId()));
        shipment.setPortOfDischarge(getPortReference(request.portOfDischargeId()));
        shipment.setIncoterm(getIncotermReference(request.incotermId()));
        shipment.setShippingTerm(getShippingTermReference(request.shippingTermId()));
        shipment.setShippingLine(getShippingLineReference(request.shippingLineId()));
        shipment.setFreightForwarder(getFreightForwarderReference(request.freightForwarderId()));
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ShipmentResponse create(ShipmentRequest request) {
        log.debug("Creating new shipment");

        if (request.customerId() == null) {
            throw new BadRequestException("Customer is required");
        }

        String shipmentNumber = request.shipmentNumber();
        if (shipmentNumber == null || shipmentNumber.isBlank()) {
            shipmentNumber = generateShipmentNumber();
            log.debug("Auto-generated shipment number: {}", shipmentNumber);
        }

        validateShipmentNumberUniqueness(shipmentNumber, null);

        Shipment shipment = mapper.toEntity(request);
        shipment.setShipmentNumber(shipmentNumber);
        setRelations(request, shipment);

        // Batch‑fetch container types
        Map<UUID, ContainerType> containerTypeMap = null;
        if (request.containers() != null && !request.containers().isEmpty()) {
            Set<UUID> typeIds = request.containers().stream()
                    .map(containerRequest -> containerRequest.containerTypeId())
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (!typeIds.isEmpty()) {
                containerTypeMap = containerTypeRepository.findAllById(typeIds)
                        .stream()
                        .collect(Collectors.toMap(containerType -> containerType.getId(), Function.identity()));
            }
        }

        // Inline containers
        if (request.containers() != null && !request.containers().isEmpty()) {
            for (ContainerRequest containerRequest : request.containers()) {
                Container container = containerMapper.toEntity(containerRequest);
                container.setShipment(shipment);
                if (containerRequest.containerTypeId() != null) {
                    ContainerType type = containerTypeMap != null
                            ? containerTypeMap.get(containerRequest.containerTypeId())
                            : null;
                    if (type == null) {
                        throw new ResourceNotFoundException(
                                "Container type not found: " + containerRequest.containerTypeId());
                    }
                    container.setContainerType(type);
                }
                shipment.getContainers().add(container);
            }
        }

        // Attach existing containers
        if (request.attachContainerIds() != null && !request.attachContainerIds().isEmpty()) {
            for (UUID containerId : request.attachContainerIds()) {
                Container existing = containerService.findEntityById(containerId);
                if (existing.getShipment() != null) {
                    throw new BadRequestException(
                            "Container " + containerId + " is already assigned to shipment "
                                    + existing.getShipment().getId());
                }
                existing.setShipment(shipment);
                shipment.getContainers().add(existing);
            }
        }

        Shipment saved = repository.save(shipment);

        // Link documents through their shipment_id; any invalid attach rejects the whole request
        if (request.documentIds() != null) {
            for (GeneratedDocument document : activeDocuments(request.documentIds())) {
                ShipmentDocumentLink.attach(document, saved);
            }
        }
        log.info("Shipment created: {}", saved.getShipmentNumber());
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ShipmentResponse update(UUID id, ShipmentRequest request) {
        log.debug("Updating shipment: {}", id);

        // Replace-all reads and rewrites the links, so it holds the shipment row lock from the start
        Shipment shipment = request.documentIds() != null ? lockOrThrow(id) : getOrThrow(id);

        String newNumber = request.shipmentNumber();
        if (newNumber != null && !newNumber.isBlank() && !newNumber.equals(shipment.getShipmentNumber())) {
            validateShipmentNumberUniqueness(newNumber, id);
            shipment.setShipmentNumber(newNumber);
        }

        mapper.updateEntityFromRequest(request, shipment);
        setRelations(request, shipment);

        // Replace containers
        containerService.deleteByShipmentId(id);

        // Batch‑fetch container types
        Map<UUID, ContainerType> containerTypeMap = null;
        if (request.containers() != null && !request.containers().isEmpty()) {
            Set<UUID> typeIds = request.containers().stream()
                    .map(containerRequest -> containerRequest.containerTypeId())
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (!typeIds.isEmpty()) {
                containerTypeMap = containerTypeRepository.findAllById(typeIds)
                        .stream()
                        .collect(Collectors.toMap(containerType -> containerType.getId(), Function.identity()));
            }
        }

        // Add inline containers
        if (request.containers() != null && !request.containers().isEmpty()) {
            for (ContainerRequest containerRequest : request.containers()) {
                Container container = containerMapper.toEntity(containerRequest);
                container.setShipment(shipment);
                if (containerRequest.containerTypeId() != null) {
                    ContainerType type = containerTypeMap != null
                            ? containerTypeMap.get(containerRequest.containerTypeId())
                            : null;
                    if (type == null) {
                        throw new ResourceNotFoundException(
                                "Container type not found: " + containerRequest.containerTypeId());
                    }
                    container.setContainerType(type);
                }
                shipment.getContainers().add(container);
            }
        }

        // Attach existing containers
        if (request.attachContainerIds() != null && !request.attachContainerIds().isEmpty()) {
            for (UUID containerId : request.attachContainerIds()) {
                Container existing = containerService.findEntityById(containerId);
                if (existing.getShipment() != null && !existing.getShipment().getId().equals(id)) {
                    throw new BadRequestException(
                            "Container " + containerId + " is already assigned to another shipment: "
                                    + existing.getShipment().getId());
                }
                existing.setShipment(shipment);
                shipment.getContainers().add(existing);
            }
        }

        // Replace-all over the active linked documents: listed ones are attached, omitted ones detached, in this
        // transaction. Inactive (soft-deleted) linked documents are not listed and stay linked.
        if (request.documentIds() != null) {
            List<GeneratedDocument> wanted = activeDocuments(request.documentIds());
            Set<UUID> wantedIds = wanted.stream().map(GeneratedDocument::getId).collect(Collectors.toSet());
            for (GeneratedDocument linked : generatedDocumentRepository.findByShipmentIdAndActiveTrue(id)) {
                if (!wantedIds.contains(linked.getId())) {
                    ShipmentDocumentLink.detach(linked, id);
                }
            }
            for (GeneratedDocument document : wanted) {
                ShipmentDocumentLink.attach(document, shipment);
            }
        }

        Shipment saved = repository.save(shipment);
        log.info("Shipment updated: {}", saved.getShipmentNumber());
        return mapper.toResponse(saved);
    }

    // ==================== DELETE ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting shipment: {}", id);
        Shipment shipment = getOrThrow(id);
        super.delete(id);
        log.info("Shipment soft-deleted: {}", shipment.getShipmentNumber());
    }

    /**
     * Shipment Permanent Purge (owner decision 2026-10-31, superseding GF-02's refusal while any government file
     * existed): removes the soft-deleted shipment together with all of its government files, active and soft-deleted,
     * in one transaction. The shipment row is locked first, as a government file upload does before writing its row,
     * so no file can be added meanwhile; the files' objects are deleted only after the commit, through durable
     * cleanup records. Any refusal (active shipment, active containers or documents) rolls the file removal back.
     */
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void purge(UUID id) {
        Shipment shipment = repository.findByIdForUpdate(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Shipment", id));
        if (shipment.isActive()) {
            throw new ConflictException("Shipment must be soft-deleted before it can be permanently purged: " + id);
        }
        governmentFileService.purgeAllOfShipment(id);
        super.purge(id);
    }

    // ==================== STATUS CHANGE ====================

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ShipmentResponse changeStatus(UUID id, String status) {
        log.debug("Changing shipment status: {} → {}", id, status);

        Shipment shipment = getOrThrow(id);
        ShipmentStatus oldStatus = shipment.getStatus();
        ShipmentStatus newStatus;

        try {
            newStatus = ShipmentStatus.valueOf(status.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid status: " + status);
        }

        validateStatusTransition(oldStatus, newStatus);

        shipment.setStatus(newStatus);
        Shipment saved = repository.save(shipment);

        log.info("Shipment status changed: {} → {}", oldStatus, newStatus);
        return mapper.toResponse(saved);
    }

    // ==================== DOCUMENT MANAGEMENT ====================

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void addDocument(UUID shipmentId, UUID documentId) {
        Shipment shipment = lockOrThrow(shipmentId);
        GeneratedDocument document = activeDocument(documentId);

        ShipmentDocumentLink.attach(document, shipment);
        generatedDocumentRepository.save(document);

        log.info("Document {} added to shipment {}", documentId, shipmentId);
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void removeDocument(UUID shipmentId, UUID documentId) {
        lockOrThrow(shipmentId);
        GeneratedDocument document = activeDocument(documentId);

        ShipmentDocumentLink.detach(document, shipmentId);
        generatedDocumentRepository.save(document);

        log.info("Document {} removed from shipment {}", documentId, shipmentId);
    }

    /** The shipment, with its row locked until the transaction ends (see {@link ShipmentRepository#findByIdForUpdate}). */
    private Shipment lockOrThrow(UUID id) {
        return repository.findByIdForUpdate(id)
                .filter(Shipment::isActive)
                .orElseThrow(() -> ResourceNotFoundException.of(entityName(), id));
    }

    private GeneratedDocument activeDocument(UUID documentId) {
        return generatedDocumentRepository.findById(documentId)
                .filter(GeneratedDocument::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Active Document not found: " + documentId));
    }

    /** The distinct active documents for the ids (request order); an unknown or inactive id is a 404. */
    private List<GeneratedDocument> activeDocuments(Collection<UUID> documentIds) {
        return new LinkedHashSet<>(documentIds).stream().map(this::activeDocument).toList();
    }

    // ==================== OPTIMISED READ METHODS ====================

    @Override
    @Cacheable(value = "shipment", key = "#id", unless = "#result == null")
    public ShipmentResponse findById(UUID id) {
        // Overridden findById with EntityGraph loads all associations
        Shipment shipment = repository.findById(id)
                .filter(Shipment::isActive) // a soft-deleted shipment is not readable by id (E2E-F6)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + id));
        return mapper.toResponse(shipment);
    }

    @Override
    @Cacheable(value = "shipmentList", key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)", unless = "#result == null")
    public PageResponse<ShipmentResponse> findAll(List<String> filters, String search, Pageable pageable) {
        // Validate sort fields
        validateSort(pageable.getSort());

        // Build the same specification as the base class
        List<String> safeFilters = filters != null ? filters : List.of();

        Specification<Shipment> spec = new GenericSpecificationBuilder<Shipment>(filterableFields(), searchableFields())
                .withFilters(safeFilters)
                .build(search)
                .and((root, query, cb) -> cb.isTrue(root.get("active")));

        // Execute the query with EntityGraph to load all associations in one go
        Page<Shipment> page = repository.findAll(spec, pageable);

        // Map to response DTOs and return
        return PageResponse.from(page.map(mapper::toResponse));
    }

    /**
     * Validates that the sort fields are allowed (copied from base class).
     */
    private void validateSort(Sort sort) {
        Set<String> allowed = sortableFields();
        for (Sort.Order order : sort) {
            if (!allowed.contains(order.getProperty())) {
                throw new InvalidFilterException(
                        "Field '" + order.getProperty() + "' is not sortable on this resource. Allowed: " + allowed);
            }
        }
    }

    // ==================== UTILITY ====================

    /**
     * Exposes a method to get the entity by ID (throws if not found).
     * Used by other services that need the raw entity.
     */
    public Shipment getEntityOrThrow(UUID id) {
        return getOrThrow(id);
    }
}