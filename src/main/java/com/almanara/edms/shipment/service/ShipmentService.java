package com.almanara.edms.shipment.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.consignee.ConsigneeRepository;
import com.almanara.edms.consignee.entity.Consignee;
import com.almanara.edms.customer.CustomerRepository;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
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

/**
 * Service for managing Shipment entities.
 * Audit logging is handled centrally by AuditAspect – no manual audit calls
 * needed.
 *
 * <p>
 * Key design decisions:
 * <ul>
 * <li><b>Shipment Number:</b> auto‑generated in format YYMMDDXXX (daily
 * sequence).</li>
 * <li><b>Uniqueness:</b> unique across ALL records (active + inactive) – never
 * reused.</li>
 * <li><b>Reference guard:</b> blocks deletion/purge if active containers or
 * documents exist.</li>
 * </ul>
 */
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

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyMMdd");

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
        return Set.of("shipmentNumber", "vessel", "voyage");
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

    /**
     * Generates a shipment number in the format: YYMMDDXXX
     * where YYMMDD = current date, X XX = 3‑digit daily sequence.
     *
     * <p>
     * The sequence is stored in sequence_numbers with key "shipment_YYMMDD".
     * It only increments, never decrements or resets within the same day.
     */
    private String generateShipmentNumber() {
        String dateStr = LocalDate.now().format(DATE_FORMATTER);
        long seq = sequenceNumberService.getNextSequenceForKey("shipment_" + dateStr);
        return dateStr + String.format("%03d", seq);
    }

    // ==================== UNIQUENESS VALIDATION ====================

    /**
     * Validates that the shipment number is unique across ALL records (active +
     * inactive).
     * This prevents reuse after soft‑delete.
     */
    private void validateShipmentNumberUniqueness(String shipmentNumber, UUID excludeId) {
        if (shipmentNumber == null || shipmentNumber.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if any record (active or inactive) has this number
            if (repository.existsByShipmentNumber(shipmentNumber)) {
                throw new DuplicateResourceException("Shipment number already exists: " + shipmentNumber);
            }
        } else {
            // Update: check if any OTHER record (active or inactive) has this number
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

    // ==================== PRIVATE HELPERS ====================

    private Customer getActiveCustomer(UUID id) {
        if (id == null)
            return null;
        return customerRepository.findById(id)
                .filter(customer -> customer.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Customer not found: " + id));
    }

    private Consignee getActiveConsignee(UUID id) {
        if (id == null)
            return null;
        return consigneeRepository.findById(id)
                .filter(consignee -> consignee.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Consignee not found: " + id));
    }

    private NotifyParty getActiveNotifyParty(UUID id) {
        if (id == null)
            return null;
        return notifyPartyRepository.findById(id)
                .filter(notifyParty -> notifyParty.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Notify Party not found: " + id));
    }

    private Port getActivePort(UUID id) {
        if (id == null)
            return null;
        return portRepository.findById(id)
                .filter(port -> port.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Port not found: " + id));
    }

    private Incoterm getActiveIncoterm(UUID id) {
        if (id == null)
            return null;
        return incotermRepository.findById(id)
                .filter(incoterm -> incoterm.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Incoterm not found: " + id));
    }

    private ShippingTerm getActiveShippingTerm(UUID id) {
        if (id == null)
            return null;
        return shippingTermRepository.findById(id)
                .filter(shippingTerm -> shippingTerm.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Shipping Term not found: " + id));
    }

    private ShippingLine getActiveShippingLine(UUID id) {
        if (id == null)
            return null;
        return shippingLineRepository.findById(id)
                .filter(shippingLine -> shippingLine.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Shipping Line not found: " + id));
    }

    private FreightForwarder getActiveFreightForwarder(UUID id) {
        if (id == null)
            return null;
        return freightForwarderRepository.findById(id)
                .filter(freightForwarder -> freightForwarder.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Freight Forwarder not found: " + id));
    }

    private void setRelations(ShipmentRequest request, Shipment shipment) {
        shipment.setCustomer(getActiveCustomer(request.customerId()));
        shipment.setConsignee(getActiveConsignee(request.consigneeId()));
        shipment.setNotifyParty(getActiveNotifyParty(request.notifyPartyId()));
        shipment.setPortOfLoading(getActivePort(request.portOfLoadingId()));
        shipment.setPortOfDischarge(getActivePort(request.portOfDischargeId()));
        shipment.setIncoterm(getActiveIncoterm(request.incotermId()));
        shipment.setShippingTerm(getActiveShippingTerm(request.shippingTermId()));
        shipment.setShippingLine(getActiveShippingLine(request.shippingLineId()));
        shipment.setFreightForwarder(getActiveFreightForwarder(request.freightForwarderId()));
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ShipmentResponse create(ShipmentRequest request) {
        log.debug("Creating new shipment");

        if (request.customerId() == null) {
            throw new IllegalArgumentException("Customer is required");
        }

        

        Shipment shipment = mapper.toEntity(request);
        
        setRelations(request, shipment);

        if (request.containers() != null && !request.containers().isEmpty()) {
            for (ContainerRequest containerRequest : request.containers()) {
                Container container = containerMapper.toEntity(containerRequest);
                container.setShipment(shipment);
                shipment.getContainers().add(container);
            }
        }

        if (request.documentIds() != null && !request.documentIds().isEmpty()) {
            Set<GeneratedDocument> documents = new HashSet<>(
                    generatedDocumentRepository.findAllById(request.documentIds()));
            shipment.setDocuments(documents);
        }

        // Auto‑generate shipment number if not provided
        String shipmentNumber = request.shipmentNumber();
        if (shipmentNumber == null || shipmentNumber.isBlank()) {
            shipmentNumber = generateShipmentNumber();
            log.debug("Auto-generated shipment number: {}", shipmentNumber);
        }

        // Validate uniqueness across ALL records
        validateShipmentNumberUniqueness(shipmentNumber, null);

        shipment.setShipmentNumber(shipmentNumber);
        Shipment saved = repository.save(shipment);
        log.info("Shipment created: {}", saved.getShipmentNumber());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ShipmentResponse update(UUID id, ShipmentRequest request) {
        log.debug("Updating shipment: {}", id);

        Shipment shipment = getOrThrow(id);

        String newNumber = request.shipmentNumber();
        if (newNumber != null && !newNumber.isBlank() && !newNumber.equals(shipment.getShipmentNumber())) {
            validateShipmentNumberUniqueness(newNumber, id);
            shipment.setShipmentNumber(newNumber);
        }

        mapper.updateEntityFromRequest(request, shipment);
        setRelations(request, shipment);

        // Replace containers
        containerService.deleteByShipmentId(id);
        if (request.containers() != null && !request.containers().isEmpty()) {
            for (ContainerRequest containerRequest : request.containers()) {
                Container container = containerMapper.toEntity(containerRequest);
                container.setShipment(shipment);
                shipment.getContainers().add(container);
            }
        }

        if (request.documentIds() != null) {
            Set<GeneratedDocument> documents = new HashSet<>(
                    generatedDocumentRepository.findAllById(request.documentIds()));
            shipment.setDocuments(documents);
        }

        Shipment saved = repository.save(shipment);
        log.info("Shipment updated: {}", saved.getShipmentNumber());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting shipment: {}", id);
        Shipment shipment = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Shipment soft-deleted: {}", shipment.getShipmentNumber());
    }

    // purge() is handled by the base class – no override needed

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
            throw new IllegalArgumentException("Invalid status: " + status);
        }

        validateStatusTransition(oldStatus, newStatus);

        shipment.setStatus(newStatus);
        Shipment saved = repository.save(shipment);

        // Business event – keep manual audit (optional, but we can let aspect handle it
        // if we want)
        log.info("Shipment status changed: {} → {}", oldStatus, newStatus);
        return mapper.toResponse(saved);
    }

    // ==================== DOCUMENT MANAGEMENT ====================

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void addDocument(UUID shipmentId, UUID documentId) {
        Shipment shipment = getOrThrow(shipmentId);
        GeneratedDocument document = generatedDocumentRepository.findById(documentId)
                .filter(generatedDocument -> generatedDocument.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Active Document not found: " + documentId));

        shipment.getDocuments().add(document);
        repository.save(shipment);

        log.info("Document {} added to shipment {}", documentId, shipmentId);
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void removeDocument(UUID shipmentId, UUID documentId) {
        Shipment shipment = getOrThrow(shipmentId);
        boolean removed = shipment.getDocuments().removeIf(doc -> doc.getId().equals(documentId));
        if (!removed) {
            throw new ResourceNotFoundException("Document not linked to this shipment: " + documentId);
        }
        repository.save(shipment);

        log.info("Document {} removed from shipment {}", documentId, shipmentId);
    }

    // ==================== CUSTOM READ METHODS (Cached) ====================

    @Override
    @Cacheable(value = "shipment", key = "#id", unless = "#result == null")
    public ShipmentResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(value = "shipmentList", key = "T(java.util.Objects).hash(#filters, #search, #pageable)", unless = "#result == null")
    public PageResponse<ShipmentResponse> findAll(
            List<String> filters, String search, Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }
}