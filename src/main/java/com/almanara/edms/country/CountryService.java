package com.almanara.edms.country;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.country.dto.CountryRequest;
import com.almanara.edms.country.dto.CountryResponse;
import com.almanara.edms.country.entity.Country;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing Country entities.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CountryService extends AbstractCrudService<Country, UUID, CountryResponse, CountryRequest> {

    private final CountryRepository repository;
    private final CountryMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Country, UUID> repository() {
        return repository;
    }

    @Override
    protected CountryMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Country";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name", "isoCode");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "isoCode");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "isoCode", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        Country country = repository.findById(id).orElse(null);
        if (country == null) {
            return false;
        }
        return repository.hasActiveCustomers(country.getName())
                || repository.hasActivePorts(country.getName());
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge country – it has active customers or ports. Archive or delete those first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    /**
     * Validates that the country name is unique among ACTIVE countries.
     * Inactive (soft‑deleted) records are ignored so that a new country can be
     * created after the previous one was soft‑deleted.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(country -> country.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Country name already exists: " + name);
                    }
                });
    }

    /**
     * Validates that the ISO code is unique among ACTIVE countries.
     * Inactive (soft‑deleted) records are ignored so that a new country can be
     * created after the previous one was soft‑deleted.
     */
    private void validateIsoCodeUniqueness(String isoCode, UUID excludeId) {
        if (isoCode == null || isoCode.isBlank()) return;

        repository.findByIsoCode(isoCode)
                .filter(country -> country.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("ISO code already exists: " + isoCode);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public CountryResponse create(CountryRequest request) {
        log.debug("Creating new country: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Country name is required");
        }
        if (request.isoCode() == null || request.isoCode().isBlank()) {
            throw new IllegalArgumentException("ISO code is required");
        }

        validateNameUniqueness(request.name(), null);
        validateIsoCodeUniqueness(request.isoCode(), null);

        Country country = mapper.toEntity(request);
        Country saved = repository.save(country);
        log.info("Country created successfully: {} ({})", saved.getName(), saved.getIsoCode());

        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public CountryResponse update(UUID id, CountryRequest request) {
        log.debug("Updating country: {}", id);

        Country existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        String newIsoCode = request.isoCode();
        if (newIsoCode != null && !newIsoCode.isBlank() && !newIsoCode.equals(existing.getIsoCode())) {
            validateIsoCodeUniqueness(newIsoCode, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Country saved = repository.save(existing);
        log.info("Country updated successfully: {} ({})", saved.getName(), saved.getIsoCode());

        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting country: {}", id);
        Country country = getOrThrow(id); // for logging
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Country soft-deleted successfully: {} ({})", country.getName(), country.getIsoCode());
    }

    // purge() is handled by the base class – no override needed

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public CountryResponse findByName(String name) {
        Country country = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Country not found with name: " + name));
        return mapper.toResponse(country);
    }

    @Transactional(readOnly = true)
    public CountryResponse findByIsoCode(String isoCode) {
        Country country = repository.findByIsoCode(isoCode)
                .orElseThrow(() -> new ResourceNotFoundException("Country not found with ISO code: " + isoCode));
        return mapper.toResponse(country);
    }

    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.existsByName(name);
    }

    @Transactional(readOnly = true)
    public boolean existsByIsoCode(String isoCode) {
        return repository.existsByIsoCode(isoCode);
    }
}