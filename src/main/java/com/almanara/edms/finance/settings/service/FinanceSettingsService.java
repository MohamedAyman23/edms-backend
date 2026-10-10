package com.almanara.edms.finance.settings.service;

import java.util.Currency;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.finance.settings.dto.FinanceSettingsRequest;
import com.almanara.edms.finance.settings.dto.FinanceSettingsResponse;
import com.almanara.edms.finance.settings.entity.FinanceSettings;
import com.almanara.edms.finance.settings.mapper.FinanceSettingsMapper;
import com.almanara.edms.finance.settings.repository.FinanceSettingsRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Singleton settings service - get() and update() only.
 *
 * Deliberately does NOT extend AbstractCrudService: finance settings is exactly one row.
 * When tenancy lands, get() and update() will resolve the current tenant's row (Hibernate @TenantId).
 *
 * BASE CURRENCY RULE: stored amounts carry no conversion, so changing the base currency after money
 * has been recorded would relabel history (100 USD becomes "100 EUR"). It is therefore only allowed
 * while no MoneyRecordProbe reports records. A real currency migration (FX rate, per-record base
 * snapshots) is a separate, deliberate process, not a settings update.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinanceSettingsService {

        private final FinanceSettingsRepository repository;
        private final FinanceSettingsMapper mapper;
        private final AuditLogService auditLogService;
        private final List<MoneyRecordProbe> moneyRecordProbes;

        @Transactional(readOnly = true)
        public FinanceSettingsResponse get() {
                return mapper.toResponse(loadOrThrow());
        }

        @Transactional
        public FinanceSettingsResponse update(FinanceSettingsRequest request) {
                FinanceSettings settings = loadOrThrow();

                // Snapshot the full old state for the audit trail (managed entities mutate in place).
                FinanceSettings oldSnapshot = cloneForAudit(settings);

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

        /**
         * Convenience accessor for other services. Fails loudly if the row is missing:
         * the old silent "USD" fallback would have labelled real money with the wrong currency.
         */
        @Transactional(readOnly = true)
        public String getBaseCurrency() {
                return loadOrThrow().getBaseCurrency();
        }

        /** Configured default payment terms in days, or null if unset. */
        @Transactional(readOnly = true)
        public Integer getDefaultPaymentTermsDays() {
                return loadOrThrow().getDefaultPaymentTermsDays();
        }

        // ---------------------------------------------------------------

        private FinanceSettings loadOrThrow() {
                return repository.findFirstByActiveTrue()
                                .orElseThrow(() -> new ConflictException(
                                                "Finance settings row is missing - expected the V10 migration to seed it. "
                                                                + "Restore from backup or re-run the seed."));
        }

        private void requireNoMoneyRecords(String oldBase, String newBase) {
                for (MoneyRecordProbe probe : moneyRecordProbes) {
                        if (probe.hasMoneyRecords()) {
                                throw new ConflictException(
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
                        throw new BadRequestException("Invalid ISO 4217 currency code: " + code);
                }
        }

        private FinanceSettings cloneForAudit(FinanceSettings source) {
                FinanceSettings copy = new FinanceSettings();
                copy.setId(source.getId());
                copy.setBaseCurrency(source.getBaseCurrency());
                copy.setFiscalYearStartMonth(source.getFiscalYearStartMonth());
                copy.setDefaultVatRate(source.getDefaultVatRate());
                copy.setDefaultPaymentTermsDays(source.getDefaultPaymentTermsDays());
                return copy;
        }
}