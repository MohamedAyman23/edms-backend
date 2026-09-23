package com.almanara.edms.finance.summary.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.summary.entity.FinanceSummary;

public interface FinanceSummaryRepository extends BaseRepository<FinanceSummary, UUID> {

    /**
     * At most one active row today; one per tenant later. findFirst
     * is defensive against a buggy restore accidentally producing
     * two active rows.
     */
    Optional<FinanceSummary> findFirstByActiveTrue();
}