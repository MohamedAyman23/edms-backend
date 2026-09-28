package com.almanara.edms.document.numbering;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationResponse;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.type.DocumentTypeRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class NumberingService {

    private final NumberingConfigurationRepository configurationRepository;
    private final NumberingConfigurationMapper configurationMapper;
    private final AuditLogService auditLogService;
    private final DocumentTypeRepository documentTypeRepository;
    private final Clock numberingClock;


    /**
     * Generates the next number for the specified document type.
     * @param documentTypeCode The code of the document type for which to generate the next number.
     * @return The generated number.
     * @throws ResourceNotFoundException If the document type or numbering configuration is not found.
     * @throws RuntimeException If there is an error during the number generation process.
     */
    @Transactional
    public String generateNextNumber(String documentTypeCode) {
        log.debug("Generating next number for document type: {}", documentTypeCode);

        if (!documentTypeRepository.existsByCode(documentTypeCode)) {
            throw new ResourceNotFoundException("Document type not found: " + documentTypeCode);
        }

        NumberingConfiguration config = configurationRepository.findForUpdateByDocumentTypeCode(documentTypeCode)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Numbering configuration not found for document type: " + documentTypeCode));

        long previousSequence = config.getCurrentSequence();
        // Read the clock after acquiring the lock, including when a request
        // waited across midnight for another allocation to commit.
        String generatedNumber = config.allocateNumber(LocalDate.now(numberingClock));
        configurationRepository.save(config);

        try {
            auditLogService.logAction(
                    "Numbering",
                    documentTypeCode,
                    "GENERATE",
                    "Previous sequence: " + previousSequence,
                    "Generated number: " + generatedNumber);
        } catch (Exception e) {
            log.warn("Failed to audit number generation: {}", e.getMessage());
        }

        log.info("Generated document number: {} for type: {}", generatedNumber, documentTypeCode);
        return generatedNumber;
    }

    // ==================== CRUD METHODS ====================

    /**
     * Validates that a document type exists.
     * @param documentTypeId The ID of the document type to validate.
     * @throws ResourceNotFoundException If the document type is not found.
     */
    private void validateDocumentTypeExists(UUID documentTypeId) {
        if (!documentTypeRepository.existsById(documentTypeId)) {
            throw new ResourceNotFoundException("Document type not found: " + documentTypeId);
        }
    }

    /**
     * Validates that a document type is unique.
     * @param documentTypeId The ID of the document type to validate.
     * @param excludeId The ID of the configuration to exclude from the check.
     * @throws DuplicateResourceException If the document type is not unique.
     */
    private void validateDocumentTypeUniqueness(UUID documentTypeId, UUID excludeId) {
        if (excludeId == null) {
            if (configurationRepository.existsByDocumentTypeId(documentTypeId)) {
                throw new DuplicateResourceException("Numbering configuration already exists for this document type");
            }
        } else {
            configurationRepository.findByDocumentTypeId(documentTypeId)
                    .filter(config -> !config.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Numbering configuration already exists for this document type");
                    });
        }
    }

    /**
     * Creates a new numbering configuration.
     * @param request The request containing the details for the new configuration.
     * @return The response containing the created configuration.
     * @throws ResourceNotFoundException If the document type is not found.
     * @throws DuplicateResourceException If a configuration already exists for the document type.
     */
    @Transactional
    public NumberingConfigurationResponse createConfiguration(NumberingConfigurationRequest request) {
        log.debug("Creating numbering configuration for document type: {}", request.documentTypeId());

        validateDocumentTypeExists(request.documentTypeId());
        validateDocumentTypeUniqueness(request.documentTypeId(), null);

        NumberingConfiguration entity = configurationMapper.toEntity(request);

        // documentType is intentionally left unmapped by the mapper (see
        // NumberingConfigurationMapper). Resolve it here via a managed
        // reference rather than a transient stub, so Hibernate treats it
        // as an existing association instead of something it needs to
        // insert/version-check.
        entity.setDocumentType(documentTypeRepository.getReferenceById(request.documentTypeId()));

        entity.setCurrentSequence(0L);

        entity.setSequenceStart(request.sequenceStart() == null ? 1L : request.sequenceStart());
        entity.setPadding(request.padding() == null ? 6 : request.padding());

        NumberingConfiguration saved = configurationRepository.save(entity);
        log.info("Numbering configuration created for document type: {}", saved.getDocumentType().getCode());

        return configurationMapper.toResponse(saved);
    }

    /**
     * Updates an existing numbering configuration.
     * @param id The ID of the configuration to update.
     * @param request The request containing the updated details.
     * @return The response containing the updated configuration.
     * @throws ResourceNotFoundException If the configuration or document type is not found.
     * @throws DuplicateResourceException If a configuration already exists for the document type.
     */
    @Transactional
    public NumberingConfigurationResponse updateConfiguration(UUID id, NumberingConfigurationRequest request) {
        log.debug("Updating numbering configuration: {}", id);

        NumberingConfiguration existing = configurationRepository.findForUpdateById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Numbering configuration not found: " + id));

        validateDocumentTypeExists(request.documentTypeId());

        NumberingConfigurationRequest effective = new NumberingConfigurationRequest(
                request.documentTypeId(), request.prefix(),
                request.suffix() == null ? existing.getSuffix() : request.suffix(),
                request.sequenceStart() == null ? existing.getSequenceStart() : request.sequenceStart(),
                request.padding() == null ? existing.getPadding() : request.padding(),
                request.resetPolicy() == null ? existing.getResetPolicy().name() : request.resetPolicy());

        if (existing.getCurrentSequence() > 0 && (
                !Objects.equals(effective.documentTypeId(), existing.getDocumentType().getId())
                || !Objects.equals(effective.prefix(), existing.getPrefix())
                || !Objects.equals(effective.suffix(), existing.getSuffix())
                || !Objects.equals(effective.sequenceStart(), existing.getSequenceStart())
                || !Objects.equals(effective.padding(), existing.getPadding())
                || configurationMapper.toResetPolicy(effective.resetPolicy()) != existing.getResetPolicy())) {
            throw new IllegalStateException("Cannot change an issued numbering series; use a new document type and prefix");
        }

        if (!effective.documentTypeId().equals(existing.getDocumentType().getId())) {
            validateDocumentTypeUniqueness(request.documentTypeId(), id);
            // Only re-resolve the association when it actually changes —
            // same managed-reference approach as createConfiguration.
            existing.setDocumentType(documentTypeRepository.getReferenceById(request.documentTypeId()));
        }

        configurationMapper.updateEntityFromRequest(effective, existing);
        NumberingConfiguration saved = configurationRepository.save(existing);
        log.info("Numbering configuration updated for document type: {}", saved.getDocumentType().getCode());

        return configurationMapper.toResponse(saved);
    }

    /**
     * Soft-deletes a numbering configuration.
     * @param id The ID of the configuration to delete.
     * @throws ResourceNotFoundException If the configuration is not found.
     */
    @Transactional
    public void deleteConfiguration(UUID id) {
        log.debug("Soft-deleting numbering configuration: {}", id);
        NumberingConfiguration config = configurationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Numbering configuration not found: " + id));
        config.setActive(false);
        configurationRepository.save(config);
        log.info("Numbering configuration soft-deleted for document type: {}", config.getDocumentType().getCode());
    }

    /**
     * Purges a numbering configuration.
     * @param id The ID of the configuration to purge.
     * @throws ResourceNotFoundException If the configuration is not found.
     */
    @Transactional
    public void purgeConfiguration(UUID id) {
        log.debug("Purging numbering configuration: {}", id);
        NumberingConfiguration config = configurationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Numbering configuration not found: " + id));
        configurationRepository.delete(config);
        log.info("Numbering configuration purged for document type: {}", config.getDocumentType().getCode());
    }

    /**
     * Finds all numbering configurations.
     * @param filters The list of filters to apply.
     * @param search The search term to use.
     * @param pageable The pagination information.
     * @return The page of numbering configurations.
     */
    @Transactional(readOnly = true)
    public PageResponse<NumberingConfigurationResponse> findAllConfigurations(
            List<String> filters, String search, Pageable pageable) {
        // Build specification from filters (simplified – you can expand as needed)
        Specification<NumberingConfiguration> spec = (root, query, cb) -> {
            // Default: filter active = true
            return cb.isTrue(root.get("active"));
        };
        Page<NumberingConfiguration> page = configurationRepository.findAll(spec, pageable);
        return PageResponse.from(page.map(configurationMapper::toResponse));
    }

    /**
     * Finds all deleted numbering configurations.
     * @param filters The list of filters to apply.
     * @param search The search term to use.
     * @param pageable The pagination information.
     * @return The page of deleted numbering configurations.
     */
    @Transactional(readOnly = true)
    public PageResponse<NumberingConfigurationResponse> findAllDeletedConfigurations(
            List<String> filters, String search, Pageable pageable) {
        Specification<NumberingConfiguration> spec = (root, query, cb) -> {
            return cb.isFalse(root.get("active"));
        };
        Page<NumberingConfiguration> page = configurationRepository.findAll(spec, pageable);
        return PageResponse.from(page.map(configurationMapper::toResponse));
    }

    /**
     * Finds a numbering configuration by its ID.
     * @param id The ID of the configuration to find.
     * @return The response containing the found configuration.
     * @throws ResourceNotFoundException If the configuration is not found.
     */
    @Transactional(readOnly = true)
    public NumberingConfigurationResponse findConfigurationById(UUID id) {
        NumberingConfiguration config = configurationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Numbering configuration not found: " + id));
        return configurationMapper.toResponse(config);
    }

    /**
     * Finds a numbering configuration by its document type code.
     * @param documentTypeCode The code of the document type to find the configuration for.
     * @return The response containing the found configuration.
     * @throws ResourceNotFoundException If the configuration is not found.
     */
    @Transactional(readOnly = true)
    public NumberingConfigurationResponse findConfigurationByDocumentTypeCode(String documentTypeCode) {
        NumberingConfiguration config = configurationRepository.findByDocumentTypeCode(documentTypeCode)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Numbering configuration not found for document type: " + documentTypeCode));
        return configurationMapper.toResponse(config);
    }
}
