package com.almanara.edms.finance.expensecategory.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.expensecategory.entity.ExpenseCategory;

public interface ExpenseCategoryRepository extends BaseRepository<ExpenseCategory, UUID> {

    Optional<ExpenseCategory> findByCode(String code);

    boolean existsByCode(String code);

    /**
     * Finds the maximum sort order of all active expense categories.
     *
     * @return the maximum sort order, or null if no active expense categories exist
     */
    @Query("SELECT MAX(ec.sortOrder) FROM ExpenseCategory ec WHERE ec.active = TRUE")
    Integer findMaxSortOrder();
}