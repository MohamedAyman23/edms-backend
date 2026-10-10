package com.almanara.edms.currency;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.currency.dto.CurrencyRequest;
import com.almanara.edms.currency.dto.CurrencyResponse;
import com.almanara.edms.currency.entity.Currency;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing Currency entities.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CurrencyService extends AbstractCrudService<Currency, UUID, CurrencyResponse, CurrencyRequest> {

    private final CurrencyRepository repository;
    private final CurrencyMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Currency, UUID> repository() {
        return repository;
    }

    @Override
    protected CurrencyMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Currency";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "name");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        Currency currency = repository.findById(id).orElse(null);
        if (currency == null) {
            return false;
        }
        return repository.hasActiveCustomers(currency.getCode());
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge currency – it is used as preferred currency by active customers. " +
                "Reassign or archive those customers first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    /**
     * Validates that the currency code is unique among ACTIVE currencies.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateCodeUniqueness(String code, UUID excludeId) {
        if (code == null || code.isBlank()) return;

        repository.findByCode(code)
                .filter(currency -> currency.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Currency code already exists: " + code);
                    }
                });
    }

    /**
     * Validates that the currency name is unique among ACTIVE currencies.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(currency -> currency.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Currency name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public CurrencyResponse create(CurrencyRequest request) {
        log.debug("Creating new currency: {}", request.code());

        if (request.code() == null || request.code().isBlank()) {
            throw new BadRequestException("Currency code is required");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new BadRequestException("Currency name is required");
        }

        validateCodeUniqueness(request.code(), null);
        validateNameUniqueness(request.name(), null);

        Currency currency = mapper.toEntity(request);
        Currency saved = repository.save(currency);
        log.info("Currency created successfully: {} ({})", saved.getCode(), saved.getName());

        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public CurrencyResponse update(UUID id, CurrencyRequest request) {
        log.debug("Updating currency: {}", id);

        Currency existing = getOrThrow(id);

        String newCode = request.code();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getCode())) {
            validateCodeUniqueness(newCode, id);
        }

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Currency saved = repository.save(existing);
        log.info("Currency updated successfully: {} ({})", saved.getCode(), saved.getName());

        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting currency: {}", id);
        Currency currency = getOrThrow(id); // for logging
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Currency soft-deleted successfully: {} ({})", currency.getCode(), currency.getName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public CurrencyResponse findByCode(String code) {
        Currency currency = repository.findByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Currency not found with code: " + code));
        return mapper.toResponse(currency);
    }

    @Transactional(readOnly = true)
    public CurrencyResponse findByName(String name) {
        Currency currency = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Currency not found with name: " + name));
        return mapper.toResponse(currency);
    }

    @Transactional(readOnly = true)
    public boolean existsByCode(String code) {
        return repository.existsByCode(code);
    }

    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.existsByName(name);
    }
}