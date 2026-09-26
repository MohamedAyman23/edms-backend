package com.almanara.edms.finance.expensecategory.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.finance.expensecategory.dto.ExpenseCategoryRequest;
import com.almanara.edms.finance.expensecategory.dto.ExpenseCategoryResponse;
import com.almanara.edms.finance.expensecategory.entity.ExpenseCategory;
import com.almanara.edms.finance.expensecategory.mapper.ExpenseCategoryMapper;
import com.almanara.edms.finance.expensecategory.repository.ExpenseCategoryRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExpenseCategoryService
        extends AbstractCrudService<ExpenseCategory, UUID, ExpenseCategoryResponse, ExpenseCategoryRequest> {

    /**
     * Sequence key. In a multi-tenant world this becomes "expense_category_code_" +
     * tenantId.
     */
    private static final String CODE_SEQUENCE_KEY = "expense_category_code";
    private static final String CODE_PREFIX = "EXPCAT-";

    private final ExpenseCategoryRepository repository;
    private final ExpenseCategoryMapper mapper;
    private final SequenceNumberService sequenceNumberService;

    // ==================== AbstractCrudService hooks ====================

    @Override
    protected BaseRepository<ExpenseCategory, UUID> repository() {
        return repository;
    }

    @Override
    protected ExpenseCategoryMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "ExpenseCategory";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "name", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "sortOrder", "createdAt", "updatedAt");
    }

    // ==================== Create ====================

    @Override
    @Transactional
    public ExpenseCategoryResponse create(ExpenseCategoryRequest request) {
        String code = resolveCodeForCreate(request.code());

        ExpenseCategory entity = mapper.toEntity(request);
        entity.setCode(code);
        if (entity.getSortOrder() == null) {
            entity.setSortOrder(0);
        }
        if (request.sortOrder() == null) {
            Integer maxOrder = repository.findMaxSortOrder();
            entity.setSortOrder(maxOrder == null ? 0 : maxOrder + 1);
        } else {
            entity.setSortOrder(request.sortOrder());
        }

        ExpenseCategory saved = repository.save(entity);
        log.info("Expense category created: code={}, name={}", saved.getCode(), saved.getName());
        return mapper.toResponse(saved);
    }

    // ==================== Update ====================

    /**
     * Code is IMMUTABLE — enforced declaratively by ExpenseCategoryMapper
     * via @Mapping(target = "code", ignore = true) on updateEntityFromRequest.
     */
    @Override
    @Transactional
    public ExpenseCategoryResponse update(UUID id, ExpenseCategoryRequest request) {
        ExpenseCategory existing = getOrThrow(id);
        mapper.updateEntityFromRequest(request, existing);
        ExpenseCategory saved = repository.save(existing);
        log.info("Expense category updated: code={}, name={}", saved.getCode(), saved.getName());
        return mapper.toResponse(saved);
    }

    // ==================== Code resolution ====================

    private String resolveCodeForCreate(String providedCode) {
        if (providedCode != null && !providedCode.isBlank()) {
            String trimmed = providedCode.trim();
            if (repository.existsByCode(trimmed)) {
                throw new DuplicateResourceException("Expense category code already exists: " + trimmed);
            }
            return trimmed;
        }

        for (int attempt = 0; attempt < 10; attempt++) {
            long seq = sequenceNumberService.getNextSequenceForKey(CODE_SEQUENCE_KEY);
            String generated = String.format("%s%03d", CODE_PREFIX, seq);
            if (!repository.existsByCode(generated)) {
                return generated;
            }
            log.warn("Generated code {} already exists — retrying with next sequence value", generated);
        }
        throw new IllegalStateException(
                "Could not generate a unique expense category code after 10 attempts. "
                        + "Consider changing the code prefix or migrating colliding rows.");
    }
}