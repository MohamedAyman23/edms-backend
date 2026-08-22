package com.almanara.edms.bank;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.bank.dto.BankRequest;
import com.almanara.edms.bank.dto.BankResponse;
import com.almanara.edms.bank.entity.Bank;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Service for managing Bank entities.
 * Audit logging is handled centrally by AuditAspect – no manual audit calls
 * needed.
 *
 * <p>
 * Key design decisions:
 * <ul>
 * <li><b>SWIFT / IBAN / Account Number:</b> unique among ACTIVE records only –
 * allows reuse after soft‑delete.</li>
 * <li><b>Reference guard:</b> blocks deletion/purge if referenced in a
 * non‑completed document.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankService extends AbstractCrudService<Bank, UUID, BankResponse, BankRequest> {

    private static final List<String> COMPLETED_DOCUMENT_STATUSES = List.of("ISSUED", "ARCHIVED");

    private final BankRepository repository;
    private final BankMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Bank, UUID> repository() {
        return repository;
    }

    @Override
    protected BankMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Bank";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("swiftCode", "iban");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("bankName", "branch", "swiftCode", "iban", "beneficiaryName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("bankName", "branch", "swiftCode", "iban", "beneficiaryName", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return documentSelectionRepository.existsInNonCompletedDocument("banks", id, COMPLETED_DOCUMENT_STATUSES);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge bank – it is referenced in a draft, pending, or approved document. " +
                "Complete or delete those documents first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only)
    // ====================

    /**
     * Validates that the SWIFT code is unique among ACTIVE banks only.
     * Inactive (soft‑deleted) records are ignored, allowing reuse.
     */
    private void validateSwiftCodeUniqueness(String swiftCode, UUID excludeId) {
        if (swiftCode == null || swiftCode.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if an ACTIVE bank has this SWIFT
            if (repository.existsBySwiftCodeAndActiveTrue(swiftCode)) {
                throw new DuplicateResourceException("SWIFT code already exists: " + swiftCode);
            }
        } else {
            // check if an ACTIVE bank OTHER than this one has this SWIFT
            repository.findBySwiftCode(swiftCode)
                    .filter(bank -> bank.isActive() && !bank.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("SWIFT code already exists: " + swiftCode);
                    });
        }
    }

    /**
     * Validates that the IBAN is unique among ACTIVE banks only.
     */
    private void validateIbanUniqueness(String iban, UUID excludeId) {
        if (iban == null || iban.isBlank())
            return;

        if (excludeId == null) {
            if (repository.existsByIbanAndActiveTrue(iban)) {
                throw new DuplicateResourceException("IBAN already exists: " + iban);
            }
        } else {
            repository.findByIban(iban)
                    .filter(bank -> bank.isActive() && !bank.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("IBAN already exists: " + iban);
                    });
        }
    }

    /**
     * Validates that the account number is unique among ACTIVE banks only.
     */
    private void validateAccountNumberUniqueness(String accountNumber, UUID excludeId) {
        if (accountNumber == null || accountNumber.isBlank())
            return;

        if (excludeId == null) {
            if (repository.existsByAccountNumberAndActiveTrue(accountNumber)) {
                throw new DuplicateResourceException("Account number already exists: " + accountNumber);
            }
        } else {
            repository.findByAccountNumber(accountNumber)
                    .filter(bank -> bank.isActive() && !bank.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Account number already exists: " + accountNumber);
                    });
        }
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public BankResponse create(BankRequest request) {
        log.debug("Creating new bank: {}", request.bankName());

        if (request.bankName() == null || request.bankName().isBlank()) {
            throw new IllegalArgumentException("Bank name is required");
        }

        validateSwiftCodeUniqueness(request.swiftCode(), null);
        validateIbanUniqueness(request.iban(), null);
        validateAccountNumberUniqueness(request.accountNumber(), null);

        Bank bank = mapper.toEntity(request);
        Bank saved = repository.save(bank);
        log.info("Bank created successfully: {} ({})", saved.getBankName(), saved.getSwiftCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public BankResponse update(UUID id, BankRequest request) {
        log.debug("Updating bank: {}", id);

        Bank existing = getOrThrow(id);

        String newSwiftCode = request.swiftCode();
        if (newSwiftCode != null && !newSwiftCode.isBlank() && !newSwiftCode.equals(existing.getSwiftCode())) {
            validateSwiftCodeUniqueness(newSwiftCode, id);
        }

        String newIban = request.iban();
        if (newIban != null && !newIban.isBlank() && !newIban.equals(existing.getIban())) {
            validateIbanUniqueness(newIban, id);
        }

        String newAccountNumber = request.accountNumber();
        if (newAccountNumber != null && !newAccountNumber.isBlank()
                && !newAccountNumber.equals(existing.getAccountNumber())) {
            validateAccountNumberUniqueness(newAccountNumber, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Bank saved = repository.save(existing);
        log.info("Bank updated successfully: {} ({})", saved.getBankName(), saved.getSwiftCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting bank: {}", id);
        Bank bank = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Bank soft-deleted successfully: {} ({})", bank.getBankName(), bank.getSwiftCode());
    }

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public BankResponse findBySwiftCode(String swiftCode) {
        Optional<Bank> activeBank = repository.findBySwiftCode(swiftCode)
                .filter(candidate -> candidate.isActive());
        Bank bank = activeBank.orElseThrow(
                () -> new ResourceNotFoundException("Active Bank not found with SWIFT code: " + swiftCode));
        return mapper.toResponse(bank);
    }

    @Transactional(readOnly = true)
    public BankResponse findByIban(String iban) {
        Optional<Bank> activeBank = repository.findByIban(iban)
                .filter(candidate -> candidate.isActive());
        Bank bank = activeBank.orElseThrow(
                () -> new ResourceNotFoundException("Active Bank not found with IBAN: " + iban));
        return mapper.toResponse(bank);
    }

    @Transactional(readOnly = true)
    public boolean existsBySwiftCode(String swiftCode) {
        return repository.findBySwiftCode(swiftCode)
                .filter(bank -> bank.isActive())
                .isPresent();
    }

    @Transactional(readOnly = true)
    public boolean existsByIban(String iban) {
        return repository.findByIban(iban)
                .filter(bank -> bank.isActive())
                .isPresent();
    }
}