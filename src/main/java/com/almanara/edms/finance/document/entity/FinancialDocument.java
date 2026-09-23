package com.almanara.edms.finance.document.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The financial side of a generated document.
 *
 * Not every generated document is financial — a Packing List, an
 * Offer Letter, or a Certificate of Origin has no amount. Only
 * documents that represent money (invoices, payslips, supplier
 * bills) get a row here.
 *
 * Populated by FinancialDocumentService.recordFromGeneratedDocument()
 * when the async generation pipeline completes. The amount is
 * extracted from the document's selections — e.g. an invoice that
 * references an `orders` selection reads orders.total_amount.
 *
 * Managed internally. There is no public create/update/delete API —
 * the row's lifecycle is tied to the generated document.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "financial_documents")
public class FinancialDocument extends BaseEntity {

    @Column(name = "document_id", nullable = false, unique = true)
    private UUID documentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_role", nullable = false, length = 20)
    private DocumentRole documentRole;

    @Column(name = "counterparty_type", length = 20)
    private String counterpartyType;

    @Column(name = "counterparty_id")
    private UUID counterpartyId;

    @Column(name = "counterparty_name", length = 200)
    private String counterpartyName;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "fx_rate_to_base", precision = 18, scale = 6)
    private BigDecimal fxRateToBase;

    @Column(name = "base_amount", precision = 19, scale = 4)
    private BigDecimal baseAmount;

    @Column(name = "vat_rate", precision = 5, scale = 2)
    private BigDecimal vatRate;

    @Column(name = "vat_amount", precision = 19, scale = 4)
    private BigDecimal vatAmount;

    @Column(name = "document_date", nullable = false)
    private LocalDate documentDate;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "external_reference", length = 100)
    private String externalReference;

    public enum DocumentRole {
        RECEIVABLE,   // invoice we issued — customer owes us
        PAYABLE,      // bill we received — we owe a supplier
        PAYROLL       // payslip — outflow to employee
    }
}