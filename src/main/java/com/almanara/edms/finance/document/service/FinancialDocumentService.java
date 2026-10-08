package com.almanara.edms.finance.document.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.finance.document.dto.FinancialDocumentResponse;
import com.almanara.edms.finance.document.entity.FinancialDocument;
import com.almanara.edms.finance.document.mapper.FinancialDocumentMapper;
import com.almanara.edms.finance.document.repository.FinancialDocumentRepository;
import com.almanara.edms.finance.settings.service.FinanceSettingsService;
import com.almanara.edms.finance.summary.service.FinanceSummaryService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.NoResultException;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Manages the financial side of generated documents.
 *
 * Two modes:
 * - recordFromGeneratedDocument() — called by the generation
 * pipeline on success. Best-effort: failures here must not
 * fail the generation. Runs in its own transaction so it can
 * commit independently.
 * - Read methods for the API and reporting.
 *
 * Amount extraction strategy (Way 2): look at the document's
 * selections, find one that references a "source" table (orders
 * for now), read the amount + currency + counterparty from that
 * row. No user input required — the invoice's amount comes from
 * the order it was generated from.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinancialDocumentService {

    /**
     * Document type codes that produce financial records. Anything
     * not in this map is treated as a non-financial document and
     * gets no financial_documents row.
     *
     * Add new document types here as they're introduced. When a new
     * document type is financial, its corresponding extraction path
     * (extractFromOrders / extractFromSupplierBill / etc.) also
     * needs a case in extractFinancialData().
     */
    private static final java.util.Map<String, FinancialDocument.DocumentRole> FINANCIAL_DOCUMENT_TYPES = java.util.Map
            .of(
                    "COMMERCIAL_INVOICE", FinancialDocument.DocumentRole.RECEIVABLE,
                    "PROFORMA_INVOICE", FinancialDocument.DocumentRole.RECEIVABLE,
                    "PAYSLIP", FinancialDocument.DocumentRole.PAYROLL
            // Add SUPPLIER_BILL → PAYABLE when that document type exists
            );

    /** Default payment terms when finance_settings doesn't specify. */
    private static final int DEFAULT_PAYMENT_TERMS_DAYS = 30;

    private final FinancialDocumentRepository repository;
    private final FinancialDocumentMapper mapper;
    private final GeneratedDocumentRepository generatedDocumentRepository;
    private final DocumentSelectionRepository documentSelectionRepository;
    private final FinanceSettingsService financeSettingsService;
    private final FinanceSummaryService financeSummaryService;

    @PersistenceContext
    private EntityManager entityManager;

    // ==================== Recording from generation ====================

    /**
     * Called by the generation pipeline when a document completes.
     * Idempotent — if a financial row already exists for this
     * document, returns it unchanged.
     *
     * Runs in its own transaction (REQUIRES_NEW) so a failure here
     * cannot roll back the generation that already succeeded. If it
     * throws, the caller logs and moves on.
     *
     * After a NEW row is committed, the finance dashboard summary is
     * recalculated (best-effort, in its own transaction) so it does not
     * stay at its old totals.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<FinancialDocumentResponse> recordFromGeneratedDocument(UUID documentId) {
        if (documentId == null) {
            return Optional.empty();
        }

        // Already recorded? Idempotent — return as-is.
        Optional<FinancialDocument> existing = repository.findByDocumentId(documentId);
        if (existing.isPresent()) {
            log.debug("Financial document already exists for {} — skipping", documentId);
            return existing.map(mapper::toResponse);
        }

        GeneratedDocument doc = generatedDocumentRepository.findById(documentId).orElse(null);
        if (doc == null) {
            log.warn("Cannot record financial document: generated document {} not found", documentId);
            return Optional.empty();
        }

        String documentTypeCode = doc.getDocumentType() != null
                ? doc.getDocumentType().getCode()
                : null;
        if (documentTypeCode == null) {
            return Optional.empty();
        }

        FinancialDocument.DocumentRole role = FINANCIAL_DOCUMENT_TYPES.get(
                documentTypeCode.toUpperCase());
        if (role == null) {
            // Not a financial document — Packing List, Offer Letter,
            // Certificate, etc. Nothing to record.
            log.debug("Document {} type '{}' is not financial — no financial record",
                    documentId, documentTypeCode);
            return Optional.empty();
        }

        List<DocumentSelection> selections = documentSelectionRepository
                .findByGeneratedDocumentIdAndActiveTrue(documentId);

        FinancialExtraction extracted = extractFinancialData(role, selections);
        if (extracted == null) {
            log.warn("No financial data extractable for document {} (role {}). " +
                    "The document was generated without a recognizable source row " +
                    "(expected an 'orders' selection for a receivable).",
                    documentId, role);
            return Optional.empty();
        }

        String baseCurrency = financeSettingsService.getBaseCurrency();
        BigDecimal fxRate = resolveFxRate(extracted.currency(), baseCurrency);
        BigDecimal baseAmount = extracted.amount().multiply(fxRate);

        FinancialDocument entity = new FinancialDocument();
        entity.setDocumentId(documentId);
        entity.setDocumentRole(role);
        entity.setCounterpartyType(extracted.counterpartyType());
        entity.setCounterpartyId(extracted.counterpartyId());
        entity.setCounterpartyName(extracted.counterpartyName());
        entity.setAmount(extracted.amount());
        entity.setCurrency(extracted.currency().toUpperCase());
        entity.setFxRateToBase(fxRate);
        entity.setBaseAmount(baseAmount);
        entity.setDocumentDate(LocalDate.now());
        entity.setDueDate(calculateDueDate(role));
        entity.setExternalReference(extracted.externalReference());

        FinancialDocument saved = repository.save(entity);
        log.info("Financial document recorded: docId={} role={} amount={} {} (base={} {})",
                documentId, role, extracted.amount(), extracted.currency(),
                baseAmount, baseCurrency);

        refreshSummaryAfterCommit();

        return Optional.of(mapper.toResponse(saved));
    }

    /**
     * The summary aggregates over committed rows, so it must run after this transaction commits, and a
     * failure there must not affect the recording (after-commit exceptions are only logged).
     */
    private void refreshSummaryAfterCommit() {
        Runnable refresh = () -> {
            try {
                financeSummaryService.recalculate();
            } catch (Exception e) {
                log.warn("Finance summary refresh failed after recording a financial document: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    refresh.run();
                }
            });
        } else {
            refresh.run();
        }
    }

    // ==================== Read API ====================

    @Transactional(readOnly = true)
    public FinancialDocumentResponse getById(UUID id) {
        return mapper.toResponse(getOrThrow(id));
    }

    @Transactional(readOnly = true)
    public FinancialDocumentResponse getByDocumentId(UUID documentId) {
        return repository.findByDocumentId(documentId)
                .filter(financialDocument -> financialDocument.isActive())
                .map(mapper::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Financial document not found for generated document: " + documentId));
    }

    @Transactional(readOnly = true)
    public PageResponse<FinancialDocumentResponse> findAll(
            org.springframework.data.domain.Pageable pageable) {
        org.springframework.data.domain.Page<FinancialDocument> page = repository.findAll(pageable);
        return PageResponse.from(page.map(mapper::toResponse));
    }

    // ==================== Extraction logic ====================

    /**
     * Delegates extraction based on the document role. Each role
     * knows where its amount comes from.
     *
     * Currently only RECEIVABLE is implemented (reads from `orders`).
     * PAYABLE and PAYROLL will need their own extractors when those
     * document types are introduced.
     */
    private FinancialExtraction extractFinancialData(
            FinancialDocument.DocumentRole role,
            List<DocumentSelection> selections) {
        return switch (role) {
            case RECEIVABLE -> extractFromOrders(selections);
            case PAYABLE -> {
                log.info("PAYABLE extraction not implemented yet — skipping");
                yield null;
            }
            case PAYROLL -> {
                log.info("PAYROLL extraction not implemented yet — skipping");
                yield null;
            }
        };
    }

    /**
     * Reads the amount from an `orders` selection.
     *
     * Why native SQL: the amount lives in a table whose Java entity
     * this service shouldn't have to know about. We query the
     * columns we need directly, using the table name that the
     * selection provides. If the schema changes (a column is
     * renamed), only this one query needs updating.
     */
    private FinancialExtraction extractFromOrders(List<DocumentSelection> selections) {
        Optional<UUID> orderId = selections.stream()
                .filter(s -> "orders".equalsIgnoreCase(s.getTableName()))
                .flatMap(s -> s.getRowIds() != null ? s.getRowIds().stream() : java.util.stream.Stream.empty())
                .findFirst();

        if (orderId.isEmpty()) {
            return null;
        }

        try {
            Object[] row = (Object[]) entityManager.createNativeQuery("""
                    SELECT
                        o.total_amount,
                        o.currency,
                        o.customer_id,
                        c.company_name AS customer_name,
                        o.order_number
                    FROM edms.orders o
                    LEFT JOIN edms.customers c ON c.id = o.customer_id
                    WHERE o.id = :id AND o.is_active = TRUE
                    """)
                    .setParameter("id", orderId.get())
                    .getSingleResult();

            if (row == null || row[0] == null || row[1] == null) {
                log.warn("Order {} has no amount or currency — cannot record financial document",
                        orderId.get());
                return null;
            }

            return new FinancialExtraction(
                    toBigDecimal(row[0]),
                    (String) row[1],
                    "CUSTOMER",
                    (UUID) row[2],
                    (String) row[3],
                    (String) row[4]);

        } catch (NoResultException e) {
            log.warn("Order {} not found (or inactive) — cannot record financial document",
                    orderId.get());
            return null;
        } catch (Exception e) {
            log.warn("Failed to extract order data for financial document: {}", e.getMessage());
            return null;
        }
    }

    // ==================== Helpers ====================

    /**
     * Looks up the exchange rate from currencies table. Assumes the
     * rate is expressed relative to the tenant's base currency
     * (i.e. "1 USD = X EGP").
     *
     * Fallback behavior: if the rate is missing, assume 1:1 and log
     * a warning. The user can correct by setting currencies.exchange_rate.
     * This is a pragmatic MVP choice — the alternative (excluding
     * foreign-currency rows from the summary) hides money the user
     * expects to see.
     */
    private BigDecimal resolveFxRate(String fromCurrency, String toCurrency) {
        if (fromCurrency == null || toCurrency == null) {
            return BigDecimal.ONE;
        }
        if (fromCurrency.equalsIgnoreCase(toCurrency)) {
            return BigDecimal.ONE;
        }
        try {
            List<?> results = entityManager.createNativeQuery("""
                    SELECT exchange_rate FROM edms.currencies
                    WHERE code = :code AND is_active = TRUE
                    """)
                    .setParameter("code", fromCurrency.toUpperCase())
                    .getResultList();

            Object rate = results.isEmpty() ? null : results.get(0);

            if (rate == null) {
                log.warn("No FX rate for {}->{}; using 1:1. " +
                        "Set currencies.exchange_rate to fix.", fromCurrency, toCurrency);
                return BigDecimal.ONE;
            }
            return toBigDecimal(rate);
        } catch (Exception e) {
            log.warn("Failed to resolve FX rate {}->{}: {}", fromCurrency, toCurrency, e.getMessage());
            return BigDecimal.ONE;
        }
    }

    private LocalDate calculateDueDate(FinancialDocument.DocumentRole role) {
        if (role != FinancialDocument.DocumentRole.RECEIVABLE) {
            return null;
        }
        Integer days = null;
        try {
            days = financeSettingsService.getDefaultPaymentTermsDays();
        } catch (Exception e) {
            log.debug("Could not read default payment terms: {}", e.getMessage());
        }
        if (days == null || days < 0) {
            days = DEFAULT_PAYMENT_TERMS_DAYS;
        }
        return LocalDate.now().plusDays(days);
    }

    private BigDecimal toBigDecimal(Object value) {
        if (value == null)
            return null;
        if (value instanceof BigDecimal bd)
            return bd;
        if (value instanceof Number n)
            return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(value.toString());
    }

    private FinancialDocument getOrThrow(UUID id) {
        return repository.findById(id)
                .filter(financialDocument -> financialDocument.isActive())
                .orElseThrow(() -> ResourceNotFoundException.of("FinancialDocument", id));
    }

    /** Internal carrier for the extracted fields. */
    private record FinancialExtraction(
            BigDecimal amount,
            String currency,
            String counterpartyType,
            UUID counterpartyId,
            String counterpartyName,
            String externalReference) {
    }
}