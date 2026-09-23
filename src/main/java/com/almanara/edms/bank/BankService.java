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
 *
 * <p>Key design decisions:
 * <ul>
 * <li><b>SWIFT / IBAN / Account Number:</b> unique among ACTIVE records only —
 * allows reuse after soft‑delete.</li>
 * <li><b>Primary per currency:</b> at most one active primary per currency,
 * enforced by a partial unique index. Every write path that can set
 * isPrimary=true clears the previous primary for that currency first.</li>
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
        return Set.of("swiftCode", "iban", "currency", "isPrimary");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("bankName", "branch", "swiftCode", "iban", "beneficiaryName", "accountName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("bankName", "branch", "swiftCode", "iban", "beneficiaryName",
                "currency", "createdAt", "updatedAt");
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

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    private void validateSwiftCodeUniqueness(String swiftCode, UUID excludeId) {
        if (swiftCode == null || swiftCode.isBlank())
            return;

        if (excludeId == null) {
            if (repository.existsBySwiftCodeAndActiveTrue(swiftCode)) {
                throw new DuplicateResourceException("SWIFT code already exists: " + swiftCode);
            }
        } else {
            repository.findBySwiftCode(swiftCode)
                    .filter(bank -> bank.isActive() && !bank.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("SWIFT code already exists: " + swiftCode);
                    });
        }
    }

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

        // If this is becoming the primary for its currency, demote the
        // previous one BEFORE save so the partial unique index doesn't trip.
        if (bank.isPrimary()) {
            repository.clearOtherPrimaries(bank.getCurrency(), null);
        }

        Bank saved = repository.save(bank);
        log.info("Bank created successfully: {} ({}) currency={} primary={}",
                saved.getBankName(), saved.getSwiftCode(), saved.getCurrency(), saved.isPrimary());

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

        // After mapper applies the request, if this bank is marked primary
        // (or stayed primary while its currency changed), demote any other
        // active primary in that currency. Excludes self.
        if (existing.isPrimary()) {
            repository.clearOtherPrimaries(existing.getCurrency(), existing.getId());
        }

        Bank saved = repository.save(existing);
        log.info("Bank updated successfully: {} ({}) currency={} primary={}",
                saved.getBankName(), saved.getSwiftCode(), saved.getCurrency(), saved.isPrimary());

        return mapper.toResponse(saved);
    }

    // ==================== DELETE ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting bank: {}", id);
        Bank bank = getOrThrow(id);

        // If we're deleting the primary account, drop the flag so the
        // currency has no dangling primary (invoice generation will fail
        // loudly if a currency has no primary, which is the intended
        // behavior — see BankRepository.findByCurrencyAndIsPrimaryTrue...).
        if (bank.isPrimary()) {
            bank.setPrimary(false);
            repository.save(bank);
        }

        super.delete(id);
        log.info("Bank soft-deleted successfully: {} ({})", bank.getBankName(), bank.getSwiftCode());
    }

    // ==================== PRIMARY MANAGEMENT ====================

    /**
     * Sets this bank account as the primary for its currency. Demotes
     * any previously-primary active account in the same currency.
     * Idempotent — calling on an already-primary bank is a no-op.
     */
    @Transactional
    public BankResponse setAsPrimary(UUID id) {
        Bank bank = getOrThrow(id);

        repository.clearOtherPrimaries(bank.getCurrency(), id);
        bank.setPrimary(true);

        Bank saved = repository.save(bank);
        log.info("Bank set as primary: {} ({}) currency={}",
                saved.getBankName(), saved.getSwiftCode(), saved.getCurrency());
        return mapper.toResponse(saved);
    }

    /**
     * Returns the active primary bank for the given currency, or null if
     * none is configured. Consumed by the document generation engine when
     * resolving {{banks.*}} tokens in an invoice template.
     */
    @Transactional(readOnly = true)
    public Bank findPrimaryForCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            return null;
        }
        return repository.findByCurrencyAndIsPrimaryTrueAndActiveTrue(currency.toUpperCase()).orElse(null);
    }

    // ==================== CUSTOM QUERIES ====================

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