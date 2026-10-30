package com.almanara.edms.document.numbering.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.type.entity.DocumentType;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.regex.Pattern;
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

    // Spec 015 FR-N01: COMPACT is the format every configuration issued before V34; DASHED is opt-in (D15-01).
    @Column(name = "number_format", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private NumberFormat numberFormat = NumberFormat.COMPACT;

    public enum NumberFormat {
        /** prefix + suffix + period marker ({@code yy} / {@code yyMM}) + padded sequence, no separators. */
        COMPACT,
        /** {@code {code}-{yyyyMM|yyyy}-{sequence}}, or {@code {code}-{sequence}} for NEVER; no suffix. */
        DASHED
    }

    /** What a new configuration starts with; a document type without an active configuration reports these. */
    public static final int DEFAULT_PADDING = 6;
    public static final long DEFAULT_SEQUENCE_START = 1L;
    public static final ResetPolicy DEFAULT_RESET_POLICY = ResetPolicy.NEVER;
    public static final NumberFormat DEFAULT_NUMBER_FORMAT = NumberFormat.COMPACT;

    /**
     * Formats an already-issued sequence value. Each reset period carries its
     * own marker so numbers from different periods never collide:
     * YEARLY appends {@code yy}, MONTHLY appends {@code yyMM}.
     */
    public String formatNumber(long sequence, LocalDate issueDate) {
        return formatNumber(sequence, periodOf(issueDate));
    }

    /**
     * Formats an issued sequence value for a stored counter period ({@code yyyy}, {@code yyyy-MM}, or null for NEVER),
     * so the number always carries the period the counter was actually taken in (spec 015 FR-N14, FR-N15).
     * COMPACT: prefix + suffix + {@code yy} / {@code yyMM} + padded sequence. DASHED: code + {@code -yyyy-} /
     * {@code -yyyyMM-} + padded sequence ({@code code-sequence} for NEVER).
     */
    public String formatNumber(long sequence, String period) {
        String digits = String.format("%0" + padding + "d", sequence);
        if (resetPolicy != ResetPolicy.NEVER) {
            Objects.requireNonNull(period, "a " + resetPolicy + " number needs its period");
        }
        if (numberFormat == NumberFormat.DASHED) {
            return switch (resetPolicy) {
                case NEVER -> prefix + "-" + digits;
                case YEARLY -> prefix + "-" + period.substring(0, 4) + "-" + digits;
                case MONTHLY -> prefix + "-" + period.substring(0, 4) + period.substring(5, 7) + "-" + digits;
            };
        }
        return switch (resetPolicy) {
            case NEVER -> stem() + digits;
            case YEARLY -> stem() + period.substring(2, 4) + digits;
            case MONTHLY -> stem() + period.substring(2, 4) + period.substring(5, 7) + digits;
        };
    }

    /** The fixed text a COMPACT number starts with: the prefix, then the suffix when it is not blank. */
    public String stem() {
        return suffix != null && !suffix.isBlank() ? prefix + suffix : prefix;
    }

    /**
     * True when {@code number} is a number this scheme can produce, for any period: the exact stem or code, a valid
     * period marker for the reset policy, and a sequence of exactly {@code padding} digits or a longer one without a
     * leading zero (spec 015 FR-N11). Case-sensitive, like the formatter and the unique document number.
     */
    public boolean matchesNumber(String number) {
        return number != null && numberPattern().matcher(number).matches();
    }

    private Pattern numberPattern() {
        String sequence = "(?:\\d{" + padding + "}|[1-9]\\d{" + padding + ",})";
        String month = "(?:0[1-9]|1[0-2])";
        if (numberFormat == NumberFormat.DASHED) {
            String period = switch (resetPolicy) {
                case NEVER -> "";
                case YEARLY -> "\\d{4}-";
                case MONTHLY -> "\\d{4}" + month + "-";
            };
            return Pattern.compile(Pattern.quote(prefix + "-") + period + sequence);
        }
        String marker = switch (resetPolicy) {
            case NEVER -> "";
            case YEARLY -> "\\d{2}";
            case MONTHLY -> "\\d{2}" + month;
        };
        return Pattern.compile(Pattern.quote(stem()) + marker + sequence);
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