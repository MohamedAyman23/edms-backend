package com.almanara.edms.finance.settings.service;

import java.util.Currency;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.dto.FinanceSettingsResponse;
import com.almanara.edms.finance.settings.entity.FinanceSettings;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapper;
import com.almanara.edms.finance.settings.repository.FinanceSettingsRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Singleton settings service — get() and update() only.
 *
 * Deliberately does NOT extend AbstractCrudService: that base class
 * models a list of resources with CRUD-by-id. Finance settings is
 * exactly one row; exposing "list", "create", "delete", "purge"
 * would be lying about the resource's shape.
 *
 * When tenancy lands, get() and update() will resolve the current
 * tenant's row (via Hibernate @TenantId). Nothing else changes.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinanceSettingsService {

        private final FinanceSettingsRepository repository;
        private final FinanceSettingsMapper mapper;
        private final AuditLogService auditLogService;
        private final List<MoneyRecordProbe> moneyRecordProbes;

        /**
         * Returns the current tenant's finance settings. The row is
         * seeded by migration — a missing row means something went
         * wrong (manual delete, botched restore), not a normal state.
         */
        @Transactional(readOnly = true)
        public FinanceSettingsResponse get() {
                FinanceSettings settings = repository.findFirstByActiveTrue()
                                .orElseThrow(() -> new IllegalStateException(
                                                "Finance settings row is missing — expected the V10 migration to seed it. "
                                                                +
                                                                "Restore from backup or re-run the seed."));
                return mapper.toResponse(settings);
        }

        /**
         * Full update. Partial updates are not supported — the frontend
         * always sends the whole object on save.
         */
        @Transactional
        public FinanceSettingsResponse update(FinanceSettingsRequest request) {
                FinanceSettings settings = repository.findFirstByActiveTrue()
                                .orElseThrow(() -> new IllegalStateException(
                                                "Finance settings row is missing — expected the V10 migration to seed it."));

                // Snapshot the full old state for the audit trail — every field is
                // configurable, and an audit line that only captures base_currency
                // loses any trace of a fiscal-year or VAT-rate change.
                FinanceSettings oldSnapshot = cloneForAudit(settings);

                // BASE CURRENCY RULE: stored amounts carry no conversion, so changing the base currency after
                // money has been recorded would relabel history (100 USD becomes "100 EUR").
                String oldBase = settings.getBaseCurrency();
                String newBase = request.baseCurrency() == null
                                ? oldBase
                                : normalizeCurrency(request.baseCurrency());
                if (oldBase != null && !oldBase.equalsIgnoreCase(newBase)) {
                        requireNoMoneyRecords(oldBase, newBase);
                }

                mapper.updateEntityFromRequest(request, settings);
                settings.setBaseCurrency(newBase); // normalised ISO 4217 code
                FinanceSettings saved = repository.save(settings);

                auditLogService.logAction(
                                "FinanceSettings",
                                saved.getId().toString(),
                                "UPDATE",
                                oldSnapshot,
                                saved);

                log.info("Finance settings updated: baseCurrency={} fiscalYearStartMonth={} vatRate={} termsDays={}",
                                saved.getBaseCurrency(), saved.getFiscalYearStartMonth(),
                                saved.getDefaultVatRate(), saved.getDefaultPaymentTermsDays());

                return mapper.toResponse(saved);
        }

        private void requireNoMoneyRecords(String oldBase, String newBase) {
                for (MoneyRecordProbe probe : moneyRecordProbes) {
                        if (probe.hasMoneyRecords()) {
                                throw new IllegalStateException(
                                                "Base currency cannot be changed from " + oldBase + " to " + newBase
                                                                + ": " + probe.source() + " already hold money records. "
                                                                + "Stored amounts are not converted, so the change would "
                                                                + "relabel them. A currency migration is required.");
                        }
                }
        }

        private static String normalizeCurrency(String code) {
                try {
                        return Currency.getInstance(code.trim().toUpperCase(Locale.ROOT)).getCurrencyCode();
                } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException("Invalid ISO 4217 currency code: " + code);
                }
        }

        /**
         * Shallow copy of the settings row so the audit trail captures the
         * pre-update values. JPA-managed entities get mutated in place during
         * the update; without this copy, old and new in the audit log would be
         * the same object.
         */
        private FinanceSettings cloneForAudit(FinanceSettings source) {
                FinanceSettings copy = new FinanceSettings();
                copy.setId(source.getId());
                copy.setBaseCurrency(source.getBaseCurrency());
                copy.setFiscalYearStartMonth(source.getFiscalYearStartMonth());
                copy.setDefaultVatRate(source.getDefaultVatRate());
                copy.setDefaultPaymentTermsDays(source.getDefaultPaymentTermsDays());
                return copy;
        }

        /**
         * Convenience accessor for other services — e.g. the Finance
         * dashboard reads base_currency to know which currency to display
         * totals in. Bypasses the DTO to avoid churn.
         */
        @Transactional(readOnly = true)
        public String getBaseCurrency() {
                return repository.findFirstByActiveTrue()
                                .map(financeSettings -> financeSettings.getBaseCurrency())
                                .orElse("USD"); // fallback if the row is missing, though that should never happen
        }

        /**
         * Convenience accessor for other services. Returns the configured
         * default payment terms in days, or null if unset.
         */
        @Transactional(readOnly = true)
        public Integer getDefaultPaymentTermsDays() {
                return repository.findFirstByActiveTrue()
                                .map(financeSettings -> financeSettings.getDefaultPaymentTermsDays())
                                .orElse(null);
        }
}