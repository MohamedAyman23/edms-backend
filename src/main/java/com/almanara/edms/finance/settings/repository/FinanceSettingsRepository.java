package com.almanara.edms.finance.settings.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.settings.entity.FinanceSettings;

public interface FinanceSettingsRepository extends BaseRepository<FinanceSettings, UUID> {

    /**
     * There is at most one active finance settings row (single row
     * today; one per tenant later). findFirst is defensive — if the
     * DB ever ends up with more than one active row (e.g. a buggy
     * restore), we still return a well-defined row rather than
     * blowing up with NonUniqueResultException.
     */
    Optional<FinanceSettings> findFirstByActiveTrue();
}