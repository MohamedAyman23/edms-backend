package com.almanara.edms.finance.expensecategory.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.expensecategory.entity.ExpenseCategory;

public interface ExpenseCategoryRepository extends BaseRepository<ExpenseCategory, UUID> {

    Optional<ExpenseCategory> findByCode(String code);

    boolean existsByCode(String code);
}