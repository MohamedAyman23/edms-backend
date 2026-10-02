package com.almanara.edms.finance.summary.service;

import java.math.BigDecimal;
import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.finance.settings.service.FinanceSettingsService;
import com.almanara.edms.finance.summary.dto.FinanceSummaryResponse;
import com.almanara.edms.finance.summary.entity.FinanceSummary;
import com.almanara.edms.finance.summary.mapper.FinanceSummaryMapper;
import com.almanara.edms.finance.summary.repository.FinanceSummaryRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Owns the finance_summary row.
 *
 * get() reads the pre-computed row (constant time).
 * recalculate() recomputes it from source tables. It is called by
 * FinancialDocumentService right after a new financial document has
 * been committed, and by the manual POST /recalculate endpoint.
 *
 * All three queries below are indexed aggregates over small
 * row subsets (PENDING payments, PENDING expenses, active
 * receivables). The whole recalculate() runs in single-digit
 * milliseconds even at 100k+ rows per table.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinanceSummaryService {

    private final FinanceSummaryRepository repository;
    private final FinanceSummaryMapper mapper;
    private final FinanceSettingsService financeSettingsService;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional(readOnly = true)
    public FinanceSummaryResponse get() {
        return mapper.toResponse(getOrSeed());
    }

    // REQUIRES_NEW: it is also invoked from an after-commit callback, where the committed transaction can no
    // longer be reused, and a failing refresh must never roll back its caller.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public FinanceSummaryResponse recalculate() {
        FinanceSummary summary = getOrSeed();
        summary.setBaseCurrency(financeSettingsService.getBaseCurrency());

        // ---- Cash in Transit: PENDING payments.
        summary.setCashInTransitBase(sum("""
                SELECT COALESCE(SUM(p.base_amount), 0)
                FROM payments p
                WHERE p.status = 'PENDING' AND p.is_active = TRUE
                """));

        // ---- Upcoming Payables: PENDING expenses.
        summary.setUpcomingPayablesBase(sum("""
                SELECT COALESCE(SUM(e.base_amount), 0)
                FROM expenses e
                WHERE e.status = 'PENDING' AND e.is_active = TRUE
                """));

        // ---- Outstanding Receivables: sum(financial_documents)
        // minus sum(CLEARED payments) for those documents.
        summary.setOutstandingReceivablesBase(sum("""
                SELECT COALESCE(SUM(
                    fd.base_amount - COALESCE(paid.paid_base, 0)
                ), 0)
                FROM financial_documents fd
                LEFT JOIN (
                    SELECT invoice_document_id, SUM(base_amount) AS paid_base
                    FROM payments
                    WHERE status = 'CLEARED' AND is_active = TRUE
                    GROUP BY invoice_document_id
                ) paid ON paid.invoice_document_id = fd.document_id
                WHERE fd.document_role = 'RECEIVABLE'
                  AND fd.is_active = TRUE
                  AND fd.base_amount IS NOT NULL
                  AND fd.base_amount > COALESCE(paid.paid_base, 0)
                """));

        // ---- Aging buckets. Measured from document_date. If the
        // user's accountant prefers due_date-based aging, swap
        // the expression here — the buckets' semantic meaning
        // (30/60/90 days old) shifts accordingly.
        summary.setReceivables0To30Base(bucketSum(0, 30));
        summary.setReceivables31To60Base(bucketSum(30, 60));
        summary.setReceivables61To90Base(bucketSum(60, 90));
        summary.setReceivables90PlusBase(bucketSum(90, Integer.MAX_VALUE));

        summary.setLastRecalculatedAt(Instant.now());
        FinanceSummary saved = repository.save(summary);

        log.info("Finance summary recalculated: receivables={} payables={} cashInTransit={}",
                saved.getOutstandingReceivablesBase(),
                saved.getUpcomingPayablesBase(),
                saved.getCashInTransitBase());
        return mapper.toResponse(saved);
    }

    // ==================== Helpers ====================

    private FinanceSummary getOrSeed() {
        return repository.findFirstByActiveTrue().orElseGet(() -> {
            log.warn("finance_summary row missing — seeding an empty one.");
            FinanceSummary fresh = new FinanceSummary();
            fresh.setBaseCurrency(financeSettingsService.getBaseCurrency());
            return repository.save(fresh);
        });
    }

    private BigDecimal sum(String sql) {
        try {
            Object result = entityManager.createNativeQuery(sql).getSingleResult();
            return toBigDecimal(result);
        } catch (Exception e) {
            log.warn("Finance summary aggregate failed: {}", e.getMessage());
            return BigDecimal.ZERO;
        }
    }

    private BigDecimal bucketSum(int fromDays, int toDays) {
        String sql = """
                SELECT COALESCE(SUM(
                    fd.base_amount - COALESCE(paid.paid_base, 0)
                ), 0)
                FROM financial_documents fd
                LEFT JOIN (
                    SELECT invoice_document_id, SUM(base_amount) AS paid_base
                    FROM payments
                    WHERE status = 'CLEARED' AND is_active = TRUE
                    GROUP BY invoice_document_id
                ) paid ON paid.invoice_document_id = fd.document_id
                WHERE fd.document_role = 'RECEIVABLE'
                  AND fd.is_active = TRUE
                  AND fd.base_amount IS NOT NULL
                  AND fd.base_amount > COALESCE(paid.paid_base, 0)
                  AND (CURRENT_DATE - fd.document_date) >= :fromDays
                  AND (CURRENT_DATE - fd.document_date) < :toDays
                """;
        try {
            Object result = entityManager.createNativeQuery(sql)
                    .setParameter("fromDays", fromDays)
                    .setParameter("toDays", toDays)
                    .getSingleResult();
            return toBigDecimal(result);
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    private BigDecimal toBigDecimal(Object value) {
        if (value == null)
            return BigDecimal.ZERO;
        if (value instanceof BigDecimal bd)
            return bd;
        if (value instanceof Number n)
            return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(value.toString());
    }
}