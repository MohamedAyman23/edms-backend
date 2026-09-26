package com.almanara.edms.finance.expensecategory.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.finance.expensecategory.dto.ExpenseCategoryRequest;
import com.almanara.edms.finance.expensecategory.dto.ExpenseCategoryResponse;
import com.almanara.edms.finance.expensecategory.entity.ExpenseCategory;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

@Mapper(componentModel = "spring")
public interface ExpenseCategoryMapper
        extends EntityMapper<ExpenseCategory, ExpenseCategoryResponse, ExpenseCategoryRequest> {

    @Override
    ExpenseCategoryResponse toResponse(ExpenseCategory entity);

    /**
     * Create: {@code code} is ignored — the service assigns it (user's
     * value if provided, auto-generated otherwise).
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "code", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    ExpenseCategory toEntity(ExpenseCategoryRequest request);

    /**
     * Update: {@code code} is IGNORED — immutable once assigned.
     * Historical expense rows snapshot the category, but audit logs
     * and reports reference the code.
     */
    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "code", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "sortOrder", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)// Ignore null sortOrder on update, so that it doesn't overwrite existing value
    void updateEntityFromRequest(ExpenseCategoryRequest request, @MappingTarget ExpenseCategory entity);
}