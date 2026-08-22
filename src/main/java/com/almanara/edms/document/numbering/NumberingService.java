package com.almanara.edms.document.numbering;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.type.DocumentTypeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Year;

@Slf4j
@Service
@RequiredArgsConstructor
public class NumberingService {

    private final NumberingConfigurationRepository configurationRepository;
    private final AuditLogService auditLogService;
    private final DocumentTypeRepository documentTypeRepository;

    /**
     * Generates the next document number.
     * Uses retry for optimistic lock failures.
     */
    @Transactional
    @Retryable(retryFor = { OptimisticLockingFailureException.class }, maxAttempts = 3, backoff = @Backoff(delay = 50))
    public String generateNextNumber(String documentTypeCode) {
        log.debug("Generating next number for document type: {}", documentTypeCode);

        // 1. Validate document type exists
        if (!documentTypeRepository.existsByCode(documentTypeCode)) {
            throw new ResourceNotFoundException("Document type not found: " + documentTypeCode);
        }

        // 2. Fetch configuration
        NumberingConfiguration config = configurationRepository.findByDocumentTypeCode(documentTypeCode)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Numbering configuration not found for document type: " + documentTypeCode));

        // 3. Calculate year if reset policy is YEARLY
        Integer year = null;
        if (config.getResetPolicy() == NumberingConfiguration.ResetPolicy.YEARLY) {
            year = Year.now().getValue();
        }

        // 4. Increment sequence atomically
        int updated = configurationRepository.incrementSequence(config.getId());
        if (updated != 1) {
            throw new RuntimeException("Failed to increment sequence for configuration: " + config.getId());
        }

        // 5. Refresh entity
        NumberingConfiguration updatedConfig = configurationRepository.findById(config.getId())
                .orElseThrow(() -> new RuntimeException("Configuration disappeared after update?"));

        // 6. Generate number
        String generatedNumber = updatedConfig.generateNumber(year);

        // 7. Audit log
        try {
            auditLogService.logAction(
                    "Numbering",
                    documentTypeCode,
                    "GENERATE",
                    "Previous sequence: " + (config.getCurrentSequence()),
                    "Generated number: " + generatedNumber);
        } catch (Exception e) {
            log.warn("Failed to audit number generation: {}", e.getMessage());
        }

        log.info("Generated document number: {} for type: {}", generatedNumber, documentTypeCode);

        return generatedNumber;
    }
}