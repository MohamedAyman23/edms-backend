package com.almanara.edms.document.numbering;

import java.math.BigInteger;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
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
     * Issues the next sequence value in one atomic, row-locked statement, and returns the scheme it must be formatted
     * with from the same locked row (spec 015 FR-N15). current_sequence holds the last number issued; sequence_start
     * is the first number to issue and wins when it is above the counter. The requested period R is :year (YEARLY) or
     * :month (MONTHLY), chosen by the row's own reset policy. The stored period never moves backwards (FR-N14): a
     * period-based policy restarts at sequence_start when no period is stored or the stored one is older than R, and
     * otherwise continues in the stored period, also when that is later than R (D15-12 option A). Columns: sequence,
     * effective period, prefix, suffix, padding, reset policy, number format, requested period.
     */
    static final String NEXT_SEQUENCE_SQL = """
            UPDATE numbering_configurations
            SET current_sequence = CASE
                    WHEN reset_policy <> 'NEVER' AND (current_period IS NULL OR current_period COLLATE "C"
                            < CASE reset_policy WHEN 'YEARLY' THEN CAST(:year AS VARCHAR) ELSE CAST(:month AS VARCHAR) END)
                        THEN sequence_start
                    ELSE GREATEST(current_sequence + 1, sequence_start)
                END,
                current_period = CASE
                    WHEN reset_policy = 'NEVER' THEN NULL
                    WHEN current_period IS NULL OR current_period COLLATE "C"
                            < CASE reset_policy WHEN 'YEARLY' THEN CAST(:year AS VARCHAR) ELSE CAST(:month AS VARCHAR) END
                        THEN CASE reset_policy WHEN 'YEARLY' THEN CAST(:year AS VARCHAR) ELSE CAST(:month AS VARCHAR) END
                    ELSE current_period
                END
            WHERE id = :id AND is_active = TRUE
            RETURNING current_sequence, current_period, prefix, suffix, padding, reset_policy, number_format,
                CASE reset_policy WHEN 'NEVER' THEN NULL WHEN 'YEARLY' THEN CAST(:year AS VARCHAR)
                    ELSE CAST(:month AS VARCHAR) END
            """;

    /** Spec 015 FR-N10b: advisory-lock key of the numbering-scheme lock (distinct from the shipment-defaults key). */
    static final long NUMBERING_SCHEME_LOCK_KEY = 7_015_000_001L;

    /** {@code generated_documents.document_number} is VARCHAR(50). */
    static final int MAX_DOCUMENT_NUMBER_LENGTH = 50;

    /** Spec 015 FR-N11: what a caller-supplied document number may contain (after trimming). */
    static final Pattern MANUAL_NUMBER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/-]{0,49}");

    private static final DateTimeFormatter YEAR_PERIOD = DateTimeFormatter.ofPattern("yyyy");
    private static final DateTimeFormatter MONTH_PERIOD = DateTimeFormatter.ofPattern("yyyy-MM");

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
        String year = issueDate.format(YEAR_PERIOD);
        String month = issueDate.format(MONTH_PERIOD);

        // FR-N17: a number already registered by a document (a manual number, or another series' number) is skipped;
        // the counter moves past it under the same row lock. The loop ends: each pass consumes one registered number.
        Allocation allocation = allocate(config.getId(), year, month, documentTypeCode);
        int skipped = 0;
        while (configurationRepository.isDocumentNumberRegistered(allocation.number())) {
            skipped++;
            allocation = allocate(config.getId(), year, month, documentTypeCode);
        }
        if (skipped > 0) {
            log.info("Skipped {} registered number(s) for document type {}", skipped, documentTypeCode);
        }
        if (allocation.requestedPeriod() != null && allocation.period() != null
                && allocation.period().compareTo(allocation.requestedPeriod()) > 0) {
            // D15-12 option A: the stored period is later than this instance's clock; the number stays in it.
            log.warn("Numbering period {} of document type {} is later than the requested period {}; check clocks",
                    allocation.period(), documentTypeCode, allocation.requestedPeriod());
        }
        if (BigInteger.TEN.pow(allocation.scheme().getPadding()).equals(BigInteger.valueOf(allocation.sequence()))) {
            log.warn("Numbering sequence of document type {} exceeds its padding of {} digits",
                    documentTypeCode, allocation.scheme().getPadding());
        }

        // Fail-closed: an audit failure rolls the number allocation back with it.
        auditLogService.logAction(
                "Numbering",
                documentTypeCode,
                "GENERATE",
                "Sequence: " + allocation.sequence()
                        + (allocation.period() == null ? "" : ", period: " + allocation.period())
                        + (skipped == 0 ? "" : ", skipped registered numbers: " + skipped),
                "Generated number: " + allocation.number());

        log.info("Generated document number: {} for type: {}", allocation.number(), documentTypeCode);
        return allocation.number();
    }

    /** One locked counter step and its number, formatted only from the row the statement returned (FR-N15). */
    private Allocation allocate(UUID configId, String year, String month, String documentTypeCode) {
        Object[] row;
        try {
            row = (Object[]) entityManager.createNativeQuery(NEXT_SEQUENCE_SQL)
                    .setParameter("year", year)
                    .setParameter("month", month)
                    .setParameter("id", configId)
                    .getSingleResult();
        } catch (jakarta.persistence.NoResultException e) {
            // deactivated between the read above and the atomic update
            throw deactivated(documentTypeCode);
        }
        NumberingConfiguration scheme = new NumberingConfiguration();
        scheme.setPrefix((String) row[2]);
        scheme.setSuffix((String) row[3]);
        scheme.setPadding(((Number) row[4]).intValue());
        scheme.setResetPolicy(NumberingConfiguration.ResetPolicy.valueOf((String) row[5]));
        scheme.setNumberFormat(NumberingConfiguration.NumberFormat.valueOf((String) row[6]));
        long sequence = ((Number) row[0]).longValue();
        String period = (String) row[1];
        String number = scheme.formatNumber(sequence, period);
        if (number.length() > MAX_DOCUMENT_NUMBER_LENGTH) {
            throw new ConflictException("The numbering series of document type " + documentTypeCode
                    + " has no number left within " + MAX_DOCUMENT_NUMBER_LENGTH + " characters");
        }
        return new Allocation(sequence, period, (String) row[7], scheme, number);
    }

    private record Allocation(long sequence, String period, String requestedPeriod, NumberingConfiguration scheme,
            String number) {
    }

    /**
     * Spec 015 FR-N11: checks a caller-supplied document number before the caller registers it by inserting its
     * document in the same transaction (the document row is the reservation; allocation then skips it, FR-N17).
     * Returns the trimmed number.
     * <ul>
     * <li>Characters: letters, digits, {@code . _ / -}, starting with a letter or digit, at most 50 (400 otherwise).
     * <li>When the document type has a numbering configuration (active or deactivated), the number must be one that
     * configuration can produce, for any period (400 otherwise). Without one, any valid number is accepted.
     * <li>Locks, in id order, the type's own configuration and every other configuration whose scheme matches the
     * number (FR-N11c), so a concurrent allocation of an equal number either commits first (the caller's duplicate
     * check then refuses with 409) or waits and skips the manual number.
     * </ul>
     * Whether the number is already used is the caller's check, made after this call under the same locks.
     */
    @Transactional
    public String checkManualNumber(UUID documentTypeId, String requested) {
        String number = requested == null ? "" : requested.trim();
        if (!MANUAL_NUMBER.matcher(number).matches()) {
            throw new BadRequestException("A document number may contain only letters, digits, '.', '_', '/' and '-', "
                    + "must start with a letter or digit and be at most " + MAX_DOCUMENT_NUMBER_LENGTH + " characters");
        }
        List<UUID> candidates = schemes(configurationRepository.findAllSchemes()).stream()
                .filter(row -> row.documentTypeId().equals(documentTypeId) || row.scheme().matchesNumber(number))
                .map(SchemeRow::id)
                .toList();
        if (candidates.isEmpty()) {
            return number;
        }
        for (SchemeRow row : schemes(configurationRepository.lockSchemesInIdOrder(candidates))) {
            if (row.documentTypeId().equals(documentTypeId) && !row.scheme().matchesNumber(number)) {
                throw new BadRequestException("Document number " + number + " does not match the numbering format "
                        + "of this document type, for example " + example(row.scheme()));
            }
        }
        return number;
    }

    private String example(NumberingConfiguration scheme) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(numberingZone)));
        return scheme.formatNumber(Math.max(1L, scheme.getSequenceStart()), today);
    }

    /** A configuration's id, document type and scheme, read with native SQL so no managed entity can be stale. */
    record SchemeRow(UUID id, UUID documentTypeId, NumberingConfiguration scheme) {
    }

    /** Rows of {@link NumberingConfigurationRepository#SCHEME_COLUMNS}. */
    static List<SchemeRow> schemes(List<Object[]> rows) {
        return rows.stream().map(row -> {
            NumberingConfiguration scheme = new NumberingConfiguration();
            scheme.setId((UUID) row[0]);
            scheme.setPrefix((String) row[2]);
            scheme.setSuffix((String) row[3]);
            scheme.setPadding(((Number) row[4]).intValue());
            scheme.setResetPolicy(NumberingConfiguration.ResetPolicy.valueOf((String) row[5]));
            scheme.setNumberFormat(NumberingConfiguration.NumberFormat.valueOf((String) row[6]));
            scheme.setSequenceStart(((Number) row[7]).longValue());
            scheme.setActive((Boolean) row[8]);
            return new SchemeRow((UUID) row[0], (UUID) row[1], scheme);
        }).toList();
    }

    /** Spec 015 FR-N10b: the numbering-scheme lock, first in every scheme-writing transaction. */
    private void lockNumberingScheme() {
        configurationRepository.lockNumberingScheme(NUMBERING_SCHEME_LOCK_KEY);
    }

    /**
     * FR-N10/N10a: refuses (409) a scheme that could issue a number another configuration (active or deactivated) can
     * issue, checked under the scheme lock in both directions. {@code selfId} is the configuration being written.
     */
    private void requireNoOverlap(NumberingConfiguration candidate, UUID selfId) {
        for (SchemeRow other : schemes(configurationRepository.findAllSchemes())) {
            if (!other.id().equals(selfId) && NumberingSchemeRules.overlaps(candidate, other.scheme())) {
                throw new ConflictException("The numbering scheme overlaps the numbering configuration with prefix '"
                        + other.scheme().getPrefix() + "': both could issue the same document numbers");
            }
        }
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
            Long sequenceStart, NumberingConfiguration.ResetPolicy resetPolicy,
            NumberingConfiguration.NumberFormat numberFormat) {
        if (prefix == null && suffix == null && padding == null && sequenceStart == null && resetPolicy == null
                && numberFormat == null) {
            return;
        }
        // FR-N10b: scheme lock first, then the configuration row; the document type's own row is written after both.
        lockNumberingScheme();
        NumberingConfiguration config = configurationRepository.findByDocumentTypeIdForUpdate(type.getId())
                .orElse(null);
        if (config == null || !config.isActive()) {
            // The type reports no numbering (no prefix or suffix, the default values); sending that back is a no-op,
            // and a blank prefix means the same as an omitted one.
            if (isBlank(prefix) && isBlank(suffix) && isDefaultScheme(padding, sequenceStart, resetPolicy, numberFormat)) {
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
        if (numberFormat != null) {
            candidate.setNumberFormat(numberFormat);
        }
        if (config.getId() != null && !schemeChanged(before, candidate)) {
            return; // identical effective settings: no-op
        }
        requireIssuedSeriesUnchanged(before, candidate);
        NumberingSchemeRules.requireValid(candidate);
        requireNoOverlap(candidate, config.getId());
        config.setPrefix(candidate.getPrefix());
        config.setSuffix(candidate.getSuffix());
        config.setPadding(candidate.getPadding());
        config.setSequenceStart(candidate.getSequenceStart());
        config.setResetPolicy(candidate.getResetPolicy());
        config.setNumberFormat(candidate.getNumberFormat());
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
        copy.setNumberFormat(config.getNumberFormat());
        copy.setCurrentSequence(config.getCurrentSequence());
        return copy;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean isDefaultScheme(Integer padding, Long sequenceStart,
            NumberingConfiguration.ResetPolicy resetPolicy, NumberingConfiguration.NumberFormat numberFormat) {
        return (padding == null || padding == NumberingConfiguration.DEFAULT_PADDING)
                && (sequenceStart == null || sequenceStart == NumberingConfiguration.DEFAULT_SEQUENCE_START)
                && (resetPolicy == null || resetPolicy == NumberingConfiguration.DEFAULT_RESET_POLICY)
                && (numberFormat == null || numberFormat == NumberingConfiguration.DEFAULT_NUMBER_FORMAT);
    }

    // A blank suffix and no suffix format the same number, so they count as equal.
    private static boolean schemeChanged(NumberingConfiguration before, NumberingConfiguration after) {
        return !Objects.equals(before.getPrefix(), after.getPrefix())
                || !Objects.equals(isBlank(before.getSuffix()) ? null : before.getSuffix(),
                        isBlank(after.getSuffix()) ? null : after.getSuffix())
                || !Objects.equals(before.getPadding(), after.getPadding())
                || !Objects.equals(before.getSequenceStart(), after.getSequenceStart())
                || before.getResetPolicy() != after.getResetPolicy()
                || before.getNumberFormat() != after.getNumberFormat();
    }

    /**
     * FR-005 / spec 015 FR-N06: once numbers are issued, prefix, suffix, padding, start, reset policy and number format
     * are fixed (409). Issued means a positive counter or a stored period (the hasIssuedNumbers rule).
     */
    private void requireIssuedSeriesUnchanged(NumberingConfiguration before, NumberingConfiguration after) {
        if (!schemeChanged(before, after)) {
            return;
        }
        boolean issued = (before.getCurrentSequence() != null && before.getCurrentSequence() > 0)
                || (before.getId() != null && configurationRepository.hasIssuedNumbers(before.getId()));
        if (issued) {
            throw new ConflictException("Cannot change an issued numbering series; use a new document type and prefix");
        }
    }

    /** New prefix and suffix input is trimmed on every path before it is checked or stored (FR-N10a). */
    private static NumberingConfigurationRequest trimmed(NumberingConfigurationRequest request) {
        return new NumberingConfigurationRequest(request.documentTypeId(),
                request.prefix() == null ? null : request.prefix().trim(),
                request.suffix() == null ? null : request.suffix().isBlank() ? null : request.suffix().trim(),
                request.sequenceStart(), request.padding(), request.resetPolicy(), request.numberFormat());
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
        lockNumberingScheme(); // FR-N10b: first statement of the transaction
        request = trimmed(request);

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

        if (entity.getNumberFormat() == null) {
            entity.setNumberFormat(NumberingConfiguration.DEFAULT_NUMBER_FORMAT);
        }

        if (request.sequenceStart() != null) {
            entity.setSequenceStart(request.sequenceStart());
        }

        NumberingSchemeRules.requireValid(entity);
        requireNoOverlap(entity, null);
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
        lockNumberingScheme(); // FR-N10b: first statement of the transaction
        request = trimmed(request);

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
        NumberingSchemeRules.requireValid(existing);
        if (schemeChanged(before, existing)) {
            requireNoOverlap(existing, id);
        }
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