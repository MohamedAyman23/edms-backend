package com.almanara.edms.settings.service;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.settings.dto.SystemSettingRequest;
import com.almanara.edms.settings.dto.SystemSettingResponse;
import com.almanara.edms.settings.entity.SystemSetting;
import com.almanara.edms.settings.mapper.SystemSettingMapper;
import com.almanara.edms.settings.repository.SystemSettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SystemSettingService extends AbstractCrudService<SystemSetting, UUID, SystemSettingResponse, SystemSettingRequest> {

    private final SystemSettingRepository repository;
    private final SystemSettingMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<SystemSetting, UUID> repository() {
        return repository;
    }

    @Override
    protected SystemSettingMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "SystemSetting";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("key");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("key", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("key", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // System settings are not referenced by other entities.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateKeyUniqueness(String key, UUID excludeId) {
        if (key == null || key.isBlank()) return;

        repository.findByKey(key)
                .filter(setting -> setting.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("System setting key already exists: " + key);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "systemSettings", allEntries = true)
    public SystemSettingResponse create(SystemSettingRequest request) {
        log.debug("Creating system setting: {}", request.key());

        if (request.key() == null || request.key().isBlank()) {
            throw new IllegalArgumentException("Setting key is required");
        }

        validateKeyUniqueness(request.key(), null);

        SystemSetting entity = mapper.toEntity(request);
        SystemSetting saved = repository.save(entity);
        log.info("System setting created: {} = {}", saved.getKey(), saved.getValue());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "systemSettings", allEntries = true)
    public SystemSettingResponse update(UUID id, SystemSettingRequest request) {
        log.debug("Updating system setting: {}", id);

        SystemSetting existing = getOrThrow(id);

        String newKey = request.key();
        if (newKey != null && !newKey.isBlank() && !newKey.equals(existing.getKey())) {
            validateKeyUniqueness(newKey, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        SystemSetting saved = repository.save(existing);
        log.info("System setting updated: {} = {}", saved.getKey(), saved.getValue());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    @CacheEvict(value = "systemSettings", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting system setting: {}", id);
        SystemSetting setting = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() and sets active=false
        log.info("System setting soft-deleted: {}", setting.getKey());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Cacheable(value = "systemSettings", key = "#key", unless = "#result == null")
    public Optional<String> getValue(String key) {
        log.debug("Fetching setting from DB: {}", key);
        return repository.findByKeyAndActiveTrue(key)
                .map(setting -> setting.getValue());
    }

    public String getValue(String key, String defaultValue) {
        return getValue(key).orElse(defaultValue);
    }

    @Transactional
    @CacheEvict(value = "systemSettings", key = "#key")
    public void setValue(String key, String value) {
        log.debug("Upserting setting: {} = {}", key, value);

        // Try to find active setting
        Optional<SystemSetting> optional = repository.findByKeyAndActiveTrue(key);
        if (optional.isPresent()) {
            SystemSetting setting = optional.get();
            setting.setValue(value);
            repository.save(setting);
            // Audit is handled by AuditAspect (update operation)
            log.info("Setting updated: {} = {}", key, value);
        } else {
            // Try to find inactive setting (reactivate)
            Optional<SystemSetting> inactive = repository.findByKey(key);
            if (inactive.isPresent()) {
                SystemSetting setting = inactive.get();
                setting.setActive(true);
                setting.setValue(value);
                repository.save(setting);
                // Audit is handled by AuditAspect (update operation)
                log.info("Setting reactivated: {} = {}", key, value);
            } else {
                // Create new setting
                SystemSetting setting = new SystemSetting();
                setting.setKey(key);
                setting.setValue(value);
                repository.save(setting);
                // Audit is handled by AuditAspect (create operation)
                log.info("Setting created: {} = {}", key, value);
            }
        }
    }

    @Transactional
    @CacheEvict(value = "systemSettings", key = "#key")
    public void deleteByKey(String key) {
        log.debug("Deleting setting by key: {}", key);
        repository.findByKey(key).ifPresent(setting -> {
            setting.setActive(false);
            repository.save(setting);
            // Audit is handled by AuditAspect (delete operation)
            log.info("Setting soft-deleted by key: {}", key);
        });
    }
}