package com.almanara.edms.common.service;

import java.io.Serializable;
import java.util.List;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.filter.GenericSpecificationBuilder;
import com.almanara.edms.common.repository.BaseRepository;

/**
 * Reusable CRUD + search/filter/sort/pagination behaviour for a Master Data (or
 * any) module.
 * <p>
 * Concrete services only need to supply the repository, mapper, the entity's
 * display name,
 * and the field whitelists that control what a caller is allowed to
 * filter/search/sort on.
 * This keeps every module's list endpoint consistent and keeps the filter
 * surface explicit
 * and auditable per resource, rather than reflecting over arbitrary entity
 * fields.
 * <p>
 * <b>Enrichment hook:</b> modules whose response DTO includes fields sourced
 * from OTHER tables (e.g. an Employee response showing its department's name)
 * override {@link #enrich(List)} / {@link #enrichOne(BaseEntity)} to perform
 * a single batched lookup per referenced type, instead of issuing per-row
 * queries. This is the difference between "N+1" and "constant-query" listing.
 */
public abstract class AbstractCrudService<T extends BaseEntity, ID extends Serializable, RES, REQ> {

    protected abstract BaseRepository<T, ID> repository();

    protected abstract EntityMapper<T, RES, REQ> mapper();

    protected abstract String entityName();

    /** Fields a caller may pass in {@code ?filter=field:op:value}. */
    protected abstract Set<String> filterableFields();

    /**
     * Fields included in free-text {@code ?search=} matching (should be
     * String-typed columns).
     */
    protected abstract Set<String> searchableFields();

    /**
     * Fields a caller may sort on via {@code ?sort=field,dir}. Defaults to
     * filterable fields + audit columns.
     */
    protected Set<String> sortableFields() {
        return filterableFields();
    }

    /**
     * Override to block delete()/purge() when this record is still
     * referenced elsewhere (active shipments, non-completed documents,
     * etc). Default: no guard. Both delete() and purge() call this once,
     * so a module only needs to implement the check a single time instead
     * of duplicating it across two method bodies.
     */
    protected boolean isReferencedElsewhere(ID id) {
        return false;
    }

    /**
     * Message used when isReferencedElsewhere(id) returns true. Override
     * alongside isReferencedElsewhere() for a resource-specific message
     * (e.g. naming what kind of record is blocking removal).
     */
    protected String referencedElsewhereMessage(ID id) {
        return entityName() + " is still referenced by other records and cannot be removed.";
    }

    /**
     * Hook for subclasses that need to enrich responses with data from OTHER
     * tables — e.g. populating a department name on an Employee response.
     * <p>
     * The default implementation is a plain mapper pass-through. Modules
     * that need enrichment override this to batch-load referenced entities
     * in a single query PER TYPE (not per row), then build responses from
     * the pre-fetched maps. This is what keeps the list endpoint at a
     * constant query count regardless of page size.
     */
    protected List<RES> enrich(List<T> entities) {
        return entities.stream().map(mapper()::toResponse).toList();
    }

    /**
     * Single-entity variant of {@link #enrich(List)}. Called by findById().
     * Override alongside enrich() if the response needs additional fields
     * not present on the entity.
     */
    protected RES enrichOne(T entity) {
        return mapper().toResponse(entity);
    }

    /**
     * An extra restriction on what {@link #findAll} and {@link #findAllDeleted} list, e.g. to the records the caller
     * may read; null (the default) for none.
     */
    protected Specification<T> listRestriction() {
        return null;
    }

    @Transactional(readOnly = true)
    public PageResponse<RES> findAll(List<String> filters, String search, Pageable pageable) {
        validateSort(pageable.getSort());

        List<String> safeFilters = filters != null ? filters : List.of();

        Specification<T> spec = new GenericSpecificationBuilder<T>(filterableFields(), searchableFields())
                .withFilters(safeFilters)
                .build(search)
                .and((root, query, cb) -> cb.isTrue(root.get("active")));
        Specification<T> restriction = listRestriction();
        if (restriction != null) {
            spec = spec.and(restriction);
        }

        Page<T> page = repository().findAll(spec, pageable);
        List<RES> enriched = enrich(page.getContent());
        return new PageResponse<>(
                enriched,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isLast());
    }

    /**
     * Lists soft-deleted records only (active = false), paged. Mirrors
     * findAll()'s filter/search/sort support — same query-param shape, just
     * scoped to the inverse of the normal listing. Intended for an admin
     * "recently deleted" view, ahead of a potential purge().
     */
    @Transactional(readOnly = true)
    public PageResponse<RES> findAllDeleted(List<String> filters, String search, Pageable pageable) {
        validateSort(pageable.getSort());

        List<String> safeFilters = filters != null ? filters : List.of();

        Specification<T> spec = new GenericSpecificationBuilder<T>(filterableFields(), searchableFields())
                .withFilters(safeFilters)
                .build(search)
                .and((root, query, cb) -> cb.isFalse(root.get("active")));
        Specification<T> restriction = listRestriction();
        if (restriction != null) {
            spec = spec.and(restriction);
        }

        Page<T> page = repository().findAll(spec, pageable);
        List<RES> enriched = enrich(page.getContent());
        return new PageResponse<>(
                enriched,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isLast());
    }

    @Transactional(readOnly = true)
    public RES findById(ID id) {
        return enrichOne(getOrThrow(id));
    }

    @Transactional
    public RES create(REQ request) {
        T entity = mapper().toEntity(request);
        T saved = repository().save(entity);
        return enrichOne(saved);
    }

    @Transactional
    public RES update(ID id, REQ request) {
        T entity = getOrThrow(id);
        mapper().updateEntityFromRequest(request, entity);
        T saved = repository().save(entity);
        return enrichOne(saved);
    }

    /**
     * Soft delete — Master Data referenced by historical generated documents is
     * never hard-removed. Blocked when isReferencedElsewhere(id) returns true.
     */
    @Transactional
    public void delete(ID id) {
        T entity = getOrThrow(id);

        if (isReferencedElsewhere(id)) {
            throw new ConflictException(referencedElsewhereMessage(id));
        }

        entity.setActive(false);
        repository().save(entity);
    }

    /**
     * Permanently removes a soft-deleted record. Only allowed on rows that
     * are already inactive — this is cleanup for records already
     * soft-deleted, not a bypass around soft delete.
     */
    @Transactional
    public void purge(ID id) {
        T entity = repository().findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of(entityName(), id));

        if (entity.isActive()) {
            throw new ConflictException(
                    entityName() + " must be soft-deleted before it can be permanently purged: " + id);
        }

        if (isReferencedElsewhere(id)) {
            throw new ConflictException(referencedElsewhereMessage(id));
        }

        try {
            repository().delete(entity);
            repository().flush();
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException(
                    entityName() + " cannot be purged — it is still referenced by other records: " + id, e);
        }
    }

    protected T getOrThrow(ID id) {
        return repository().findById(id)
                .filter(entity -> entity.isActive())
                .orElseThrow(() -> ResourceNotFoundException.of(entityName(), id));
    }

    private void validateSort(Sort sort) {
        Set<String> allowed = sortableFields();
        for (Sort.Order order : sort) {
            if (!allowed.contains(order.getProperty())) {
                throw new InvalidFilterException(
                        "Field '" + order.getProperty() + "' is not sortable on this resource. Allowed: " + allowed);
            }
        }
    }
}