package com.almanara.edms.document.numbering.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.type.entity.DocumentType;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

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

    // Advanced only by NumberingService.NEXT_SEQUENCE_SQL, which does not bump the version: an entity update must
    // never write a stale counter back (spec 010 T034). Set on insert only.
    @Column(name = "current_sequence", nullable = false, updatable = false)
    private Long currentSequence = 0L;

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

    /** What a new configuration starts with; a document type without an active configuration reports these. */
    public static final int DEFAULT_PADDING = 6;
    public static final long DEFAULT_SEQUENCE_START = 1L;
    public static final ResetPolicy DEFAULT_RESET_POLICY = ResetPolicy.NEVER;

    /**
     * Formats an already-issued sequence value. Each reset period carries its
     * own marker so numbers from different periods never collide:
     * YEARLY appends {@code yy}, MONTHLY appends {@code yyMM}.
     */
    public String formatNumber(long sequence, LocalDate issueDate) {
        String result = prefix;
        if (suffix != null && !suffix.isBlank()) {
            result += suffix;
        }
        switch (resetPolicy) {
            case YEARLY -> result += issueDate.format(YEAR_MARKER);
            case MONTHLY -> result += issueDate.format(MONTH_MARKER);
            case NEVER -> {
            }
        }
        return result + String.format("%0" + padding + "d", sequence);
    }

    /**
     * The counter period an issue date belongs to, as stored in
     * {@code current_period}: null for NEVER, {@code yyyy} for YEARLY,
     * {@code yyyy-MM} for MONTHLY.
     */
    public String periodOf(LocalDate issueDate) {
        return switch (resetPolicy) {
            case NEVER -> null;
            case YEARLY -> issueDate.format(YEAR_PERIOD);
            case MONTHLY -> issueDate.format(MONTH_PERIOD);
        };
    }

    private static final DateTimeFormatter YEAR_MARKER = DateTimeFormatter.ofPattern("yy");
    private static final DateTimeFormatter MONTH_MARKER = DateTimeFormatter.ofPattern("yyMM");
    private static final DateTimeFormatter YEAR_PERIOD = DateTimeFormatter.ofPattern("yyyy");
    private static final DateTimeFormatter MONTH_PERIOD = DateTimeFormatter.ofPattern("yyyy-MM");
}