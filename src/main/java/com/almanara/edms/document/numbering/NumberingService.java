package com.almanara.edms.document.numbering;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationResponse;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;

import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class NumberingService {

    /**
     * Issues the next sequence value in one atomic, row-locked statement.
     * current_sequence holds the last number issued; sequence_start is the
     * first number to issue and wins when it is above the counter. A
     * period-based policy restarts at sequence_start when the stored period
     * differs from the requested one.
     */
    static final String NEXT_SEQUENCE_SQL = """
            UPDATE numbering_configurations
            SET current_sequence = CASE
                    WHEN reset_policy <> 'NEVER' AND current_period IS DISTINCT FROM CAST(:period AS VARCHAR)
                        THEN sequence_start
                    ELSE GREATEST(current_sequence + 1, sequence_start)
                END,
                current_period = CAST(:period AS VARCHAR)
            WHERE id = :id AND is_active = TRUE
            RETURNING current_sequence
            """;

    private final NumberingConfigurationRepository configurationRepository;
    private final NumberingConfigurationMapper configurationMapper;
    private final AuditLogService auditLogService;
    private final DocumentTypeRepository documentTypeRepository;
    private final EntityManager entityManager;
    private final Clock clock;
    private final String numberingZone;

    // Explicit (not Lombok-generated) so @Value lands on the constructor
    // parameter; Lombok does not copy field annotations to its constructor.
    public NumberingService(NumberingConfigurationRepository configurationRepository,
            NumberingConfigurationMapper configurationMapper,
            AuditLogService auditLogService,
            DocumentTypeRepository documentTypeRepository,
            EntityManager entityManager,
            Clock clock,
            @Value("${app.numbering.zone:Africa/Cairo}") String numberingZone) {
        this.configurationRepository = configurationRepository;
        this.configurationMapper = configurationMapper;
        this.auditLogService = auditLogService;
        this.documentTypeRepository = documentTypeRepository;
        this.entityManager = entityManager;
        this.clock = clock;
        this.numberingZone = numberingZone;
    }

    /**
     * Generates the next number for the specified document type.
     * <p>
     * Runs in the caller's transaction: the configuration row stays locked
     * until it commits, and a rollback returns the number, so numbering is
     * gap-free per document type.
     * @param documentTypeCode The code of the document type for which to generate the next number.
     * @return The generated number.
     * @throws ResourceNotFoundException If the document type or numbering configuration is not found.
     */
    @Transactional
    public String generateNextNumber(String documentTypeCode) {
        log.debug("Generating next number for document type: {}", documentTypeCode);

        if (!documentTypeRepository.existsByCode(documentTypeCode)) {
            throw new ResourceNotFoundException("Document type not found: " + documentTypeCode);
        }

        NumberingConfiguration config = configurationRepository.findByDocumentTypeCode(documentTypeCode)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Numbering configuration not found for document type: " + documentTypeCode));

        // A soft-deleted configuration never allocates, and nothing falls back to another one (BR-012).
        if (!config.isActive()) {
            throw deactivated(documentTypeCode);
        }

        LocalDate issueDate = LocalDate.now(clock.withZone(ZoneId.of(numberingZone)));
        long sequence;
        try {
            sequence = ((Number) entityManager.createNativeQuery(NEXT_SEQUENCE_SQL, Long.class)
                    .setParameter("period", config.periodOf(issueDate))
                    .setParameter("id", config.getId())
                    .getSingleResult()).longValue();
        } catch (jakarta.persistence.NoResultException e) {
            // deactivated between the read above and the atomic update
            throw deactivated(documentTypeCode);
        }

        String generatedNumber = config.formatNumber(sequence, issueDate);

        // Fail-closed: an audit failure rolls the number allocation back with it.
        auditLogService.logAction(
                "Numbering",
                documentTypeCode,
                "GENERATE",
                "Previous sequence: " + (config.getCurrentSequence()),
                "Generated number: " + generatedNumber);

        log.info("Generated document number: {} for type: {}", generatedNumber, documentTypeCode);
        return generatedNumber;
    }

    private static ConflictException deactivated(String documentTypeCode) {
        return new NumberingInactiveException("Numbering is deactivated for document type: " + documentTypeCode);
    }

    /**
     * Applies the numbering fields of a document-type request to the type's configuration, the only place numbering
     * is stored (spec 010 D3/Q4). A null field leaves that value unchanged; this never clears a configuration or
     * deactivates a counter. Removing or deleting numbering goes through the numbering-configuration API. Without an
     * active configuration, the default values are a no-op; a soft-deleted configuration refuses changes (409).
     */
    @Transactional
    public void applyDocumentTypeNumbering(DocumentType type, String prefix, String suffix, Integer padding,
            Long sequenceStart, NumberingConfiguration.ResetPolicy resetPolicy) {
        if (prefix == null && suffix == null && padding == null && sequenceStart == null && resetPolicy == null) {
            return;
        }
        NumberingConfiguration config = configurationRepository.findByDocumentTypeIdForUpdate(type.getId())
                .orElse(null);
        if (config == null || !config.isActive()) {
            // The type reports no numbering (no prefix or suffix, the default values); sending that back is a no-op,
            // and a blank prefix means the same as an omitted one.
            if (isBlank(prefix) && isBlank(suffix) && isDefaultScheme(padding, sequenceStart, resetPolicy)) {
                return;
            }
            if (config != null) {
                // A soft-deleted configuration is never edited or reactivated from here.
                throw new ConflictException("The numbering configuration of this document type is deactivated; "
                        + "manage it through /api/v1/numbering/configurations");
            }
            if (isBlank(prefix)) {
                throw new BadRequestException(
                        "numberingPrefix is required to create the numbering configuration of this document type");
            }
            config = new NumberingConfiguration();
            config.setDocumentType(type);
            config.setCurrentSequence(0L);
        } else if (prefix != null && prefix.isBlank()) {
            throw new BadRequestException(
                    "numberingPrefix cannot be blank; remove numbering through /api/v1/numbering/configurations");
        }
        NumberingConfiguration before = schemeOf(config);
        // Validate a candidate first so a refused request leaves the configuration untouched.
        NumberingConfiguration candidate = schemeOf(config);
        if (prefix != null) {
            candidate.setPrefix(prefix.trim());
        }
        if (suffix != null) {
            candidate.setSuffix(suffix.isBlank() ? null : suffix.trim());
        }
        if (padding != null) {
            candidate.setPadding(padding);
        }
        if (sequenceStart != null) {
            candidate.setSequenceStart(sequenceStart);
        }
        if (resetPolicy != null) {
            candidate.setResetPolicy(resetPolicy);
        }
        if (config.getId() != null && !schemeChanged(before, candidate)) {
            return; // identical effective settings: no-op
        }
        requireIssuedSeriesUnchanged(before, candidate);
        requireSchemeFits(candidate);
        config.setPrefix(candidate.getPrefix());
        config.setSuffix(candidate.getSuffix());
        config.setPadding(candidate.getPadding());
        config.setSequenceStart(candidate.getSequenceStart());
        config.setResetPolicy(candidate.getResetPolicy());
        NumberingConfiguration saved = configurationRepository.saveAndFlush(config);
        if (before.getId() != null && before.getResetPolicy() != saved.getResetPolicy()) {
            configurationRepository.clearCurrentPeriod(saved.getId());
        }
    }

    /** Active configurations of the given document types, by document-type id (read side of the pass-through). */
    @Transactional(readOnly = true)
    public Map<UUID, NumberingConfiguration> findActiveByDocumentTypeIds(Collection<UUID> documentTypeIds) {
        if (documentTypeIds.isEmpty()) {
            return Map.of();
        }
        return configurationRepository.findByDocumentTypeIdIn(documentTypeIds).stream()
                .filter(NumberingConfiguration::isActive)
                .collect(Collectors.toMap(config -> config.getDocumentType().getId(), Function.identity()));
    }

    private static NumberingConfiguration schemeOf(NumberingConfiguration config) {
        NumberingConfiguration copy = new NumberingConfiguration();
        copy.setId(config.getId());
        copy.setPrefix(config.getPrefix());
        copy.setSuffix(config.getSuffix());
        copy.setPadding(config.getPadding());
        copy.setSequenceStart(config.getSequenceStart());
        copy.setResetPolicy(config.getResetPolicy());
        copy.setCurrentSequence(config.getCurrentSequence());
        return copy;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean isDefaultScheme(Integer padding, Long sequenceStart,
            NumberingConfiguration.ResetPolicy resetPolicy) {
        return (padding == null || padding == NumberingConfiguration.DEFAULT_PADDING)
                && (sequenceStart == null || sequenceStart == NumberingConfiguration.DEFAULT_SEQUENCE_START)
                && (resetPolicy == null || resetPolicy == NumberingConfiguration.DEFAULT_RESET_POLICY);
    }

    // A blank suffix and no suffix format the same number, so they count as equal.
    private static boolean schemeChanged(NumberingConfiguration before, NumberingConfiguration after) {
        return !Objects.equals(before.getPrefix(), after.getPrefix())
                || !Objects.equals(isBlank(before.getSuffix()) ? null : before.getSuffix(),
                        isBlank(after.getSuffix()) ? null : after.getSuffix())
                || !Objects.equals(before.getPadding(), after.getPadding())
                || !Objects.equals(before.getSequenceStart(), after.getSequenceStart())
                || before.getResetPolicy() != after.getResetPolicy();
    }

    /** FR-005: once numbers are issued, prefix, suffix, padding, start and reset policy are fixed (409). */
    private static void requireIssuedSeriesUnchanged(NumberingConfiguration before, NumberingConfiguration after) {
        if (before.getCurrentSequence() != null && before.getCurrentSequence() > 0 && schemeChanged(before, after)) {
            throw new ConflictException("Cannot change an issued numbering series; use a new document type and prefix");
        }
    }

    /** FR-005: document numbers are VARCHAR(50): prefix + suffix + up to 6 period characters + padding. */
    private static void requireSchemeFits(NumberingConfiguration config) {
        int length = (config.getPrefix() == null ? 0 : config.getPrefix().length())
                + (config.getSuffix() == null ? 0 : config.getSuffix().length())
                + 6 + (config.getPadding() == null ? 0 : config.getPadding());
        if (length > 50) {
            throw new BadRequestException("Numbering scheme is too long: document numbers are limited to 50 characters");
        }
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
        if (entity.getSequenceStart() == null) {
            entity.setSequenceStart(1L);
        }
        if (entity.getPadding() == null) {
            entity.setPadding(6);
        }
        if (entity.getResetPolicy() == null) {
            entity.setResetPolicy(NumberingConfiguration.ResetPolicy.NEVER);
        }

        if (request.sequenceStart() != null) {
            entity.setSequenceStart(request.sequenceStart());
        }

        requireSchemeFits(entity);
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

        NumberingConfiguration existing = configurationRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Numbering configuration not found: " + id));

        validateDocumentTypeExists(request.documentTypeId());

        if (!request.documentTypeId().equals(existing.getDocumentType().getId())) {
            // An issued series stays with its document type, or the old type could restart and repeat its numbers.
            if (configurationRepository.hasIssuedNumbers(id)) {
                throw new ConflictException(
                        "Cannot move a numbering configuration that has issued numbers to another document type");
            }
            validateDocumentTypeUniqueness(request.documentTypeId(), id);
            // Only re-resolve the association when it actually changes —
            // same managed-reference approach as createConfiguration.
            existing.setDocumentType(documentTypeRepository.getReferenceById(request.documentTypeId()));
        }

        NumberingConfiguration.ResetPolicy previousPolicy = existing.getResetPolicy();
        NumberingConfiguration before = schemeOf(existing);
        configurationMapper.updateEntityFromRequest(request, existing);
        requireIssuedSeriesUnchanged(before, existing);
        requireSchemeFits(existing);
        NumberingConfiguration saved = configurationRepository.save(existing);

        // A different reset policy uses a different period format; forget the
        // stored period so the next number starts a fresh period at sequence_start.
        if (saved.getResetPolicy() != previousPolicy) {
            configurationRepository.clearCurrentPeriod(id);
        }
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
        NumberingConfiguration config = configurationRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Numbering configuration not found: " + id));
        // Purging an issued series would lose its counter; a new configuration would then repeat its numbers.
        if (configurationRepository.hasIssuedNumbers(id)) {
            throw new ConflictException(
                    "Cannot purge a numbering configuration that has issued numbers; deactivate it instead");
        }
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