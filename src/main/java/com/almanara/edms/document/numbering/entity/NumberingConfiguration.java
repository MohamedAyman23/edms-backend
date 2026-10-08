package com.almanara.edms.document.numbering.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.type.entity.DocumentType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "numbering_configurations")
public class NumberingConfiguration extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "document_type_id", nullable = false, unique = true)
    private DocumentType documentType;

    @Column(name = "prefix", nullable = false, length = 10)
    private String prefix;

    @Column(name = "suffix", length = 10)
    private String suffix;

    @Column(name = "sequence_start", nullable = false)
    private Long sequenceStart = 1L;

    @Column(name = "current_sequence", nullable = false)
    private Long currentSequence = 0L;

    // Null on migrated rows until the first allocation adopts the current period.
    @Column(name = "sequence_period", length = 7)
    private String sequencePeriod;

    @Column(name = "padding", nullable = false)
    private Integer padding = 6;

    @Column(name = "reset_policy", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private ResetPolicy resetPolicy = ResetPolicy.NEVER;

    public enum ResetPolicy {
        NEVER,
        YEARLY,
        MONTHLY
    }

    /**
     * The document type owns the numbering scheme; this row only keeps the counter plus a copy of
     * the scheme. Called under the row lock before every allocation so the copy cannot drift.
     * A type without a scheme (legacy rows) keeps this row's own values.
     */
    public void adoptScheme(DocumentType type) {
        if (type == null || !type.hasNumberingScheme()) {
            return;
        }
        prefix = type.getNumberingPrefix();
        suffix = type.getNumberingSuffix();
        padding = type.getNumberingPadding();
        sequenceStart = type.getNumberingSequenceStart();
        resetPolicy = type.getResetPolicy();
    }

    /** Pushes this row's scheme onto the document type (used by the legacy numbering-configuration API). */
    public void publishSchemeTo(DocumentType type) {
        type.setNumberingPrefix(prefix);
        type.setNumberingSuffix(suffix == null || suffix.isBlank() ? null : suffix);
        type.setNumberingPadding(padding);
        type.setNumberingSequenceStart(sequenceStart);
        type.setResetPolicy(resetPolicy);
    }

    /**
     * Reserve and format one number. The caller must hold a database write lock
     * on this configuration until the allocation transaction commits.
     * currentSequence always contains the last allocated value (zero if unused).
     */
    public String allocateNumber(LocalDate date) {
        if (sequenceStart == null || sequenceStart < 1 || currentSequence == null || currentSequence < 0
                || padding == null || padding < 1 || padding > 50 || resetPolicy == null || prefix == null) {
            throw new IllegalStateException("Invalid numbering configuration");
        }

        String period = switch (resetPolicy) {
            case NEVER -> null;
            case YEARLY -> String.format(Locale.ROOT, "%04d", date.getYear());
            case MONTHLY -> YearMonth.from(date).toString();
        };
        if (period != null && sequencePeriod != null && period.compareTo(sequencePeriod) < 0) {
            throw new IllegalStateException("Numbering period cannot move backwards");
        }

        // A null period on an existing counter is a migration baseline, not a
        // rollover: adopt today's period without resetting previously used values.
        boolean rollover = period != null && sequencePeriod != null && !period.equals(sequencePeriod);
        long next;
        try {
            next = currentSequence == 0 || rollover ? sequenceStart : Math.addExact(currentSequence, 1L);
        } catch (ArithmeticException e) {
            throw new IllegalStateException("Numbering sequence is exhausted", e);
        }

        String periodText = switch (resetPolicy) {
            case NEVER -> "";
            case YEARLY -> String.format(Locale.ROOT, "%02d", date.getYear() % 100);
            case MONTHLY -> period.replace("-", "");
        };
        String number = prefix + (suffix == null || suffix.isBlank() ? "" : suffix)
                + periodText + String.format(Locale.ROOT, "%0" + padding + "d", next);
        if (number.length() > 50) {
            throw new IllegalStateException("Generated document number exceeds 50 characters");
        }
        currentSequence = next;
        sequencePeriod = period;
        return number;
    }
}
