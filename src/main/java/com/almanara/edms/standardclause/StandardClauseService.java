package com.almanara.edms.standardclause;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.standardclause.dto.StandardClauseRequest;
import com.almanara.edms.standardclause.dto.StandardClauseResponse;
import com.almanara.edms.standardclause.entity.StandardClause;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class StandardClauseService
        extends AbstractCrudService<StandardClause, UUID, StandardClauseResponse, StandardClauseRequest> {

    private final StandardClauseRepository repository;
    private final StandardClauseMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<StandardClause, UUID> repository() {
        return repository;
    }

    @Override
    protected StandardClauseMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "StandardClause";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("category", "title");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("title", "category", "content");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("title", "category", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        // Check if the clause title appears in any active document template content.
        // This is a weak reference check (text search), but better than nothing.
        return repository.findById(id)
                .map(clause -> repository.hasActiveReferences(clause.getTitle()))
                .orElse(false);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge standard clause – it is referenced in active document templates. " +
                "Remove the reference from templates first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateTitleUniqueness(String title, UUID excludeId) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Clause title is required");
        }

        repository.findByTitle(title)
                .filter(clause -> clause.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Standard clause title already exists: " + title);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "standardClauses", allEntries = true)
    public StandardClauseResponse create(StandardClauseRequest request) {
        log.debug("Creating standard clause: {}", request.title());

        validateTitleUniqueness(request.title(), null);

        StandardClause entity = mapper.toEntity(request);
        StandardClause saved = repository.save(entity);
        log.info("Standard clause created: {}", saved.getTitle());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "standardClauses", allEntries = true)
    public StandardClauseResponse update(UUID id, StandardClauseRequest request) {
        log.debug("Updating standard clause: {}", id);

        StandardClause existing = getOrThrow(id);

        String newTitle = request.title();
        if (newTitle != null && !newTitle.isBlank() && !newTitle.equals(existing.getTitle())) {
            validateTitleUniqueness(newTitle, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        StandardClause saved = repository.save(existing);
        log.info("Standard clause updated: {}", saved.getTitle());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    @CacheEvict(value = "standardClauses", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting standard clause: {}", id);
        StandardClause clause = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Standard clause soft-deleted: {}", clause.getTitle());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Cacheable(value = "standardClauses", key = "#title", unless = "#result == null")
    public StandardClauseResponse findByTitle(String title) {
        StandardClause entity = repository.findByTitle(title)
                .orElseThrow(() -> new ResourceNotFoundException("Standard clause not found with title: " + title));
        return mapper.toResponse(entity);
    }

    @Cacheable(value = "standardClauses", key = "'category:' + #category", unless = "#result == null || #result.isEmpty()")
    public List<StandardClauseResponse> findByCategory(String category) {
        List<StandardClause> entities = repository.findByCategory(category);
        return entities.stream()
                .map(mapper::toResponse)
                .collect(Collectors.toList());
    }

    @Override
    @Cacheable(value = "standardClauses", key = "#id", unless = "#result == null")
    public StandardClauseResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(
            value = "standardClauses",
            key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)",
            unless = "#result == null")
    public PageResponse<StandardClauseResponse> findAll(
            List<String> filters, String search, org.springframework.data.domain.Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }
}