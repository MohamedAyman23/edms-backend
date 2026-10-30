package com.almanara.edms.document.numbering;

import java.util.Locale;
import java.util.regex.Pattern;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.NumberFormat;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;

/**
 * Spec 015 scheme rules that need no database: the DASHED code rule (FR-N05), the length bound (FR-N12) and the
 * grammar-derived overlap rule between two configurations (FR-N10, decisions §2.4). Comparisons are upper-cased so
 * look-alike numbers that differ only by case never come from two series (filenames collide on case-insensitive
 * filesystems).
 */
final class NumberingSchemeRules {

    /** FR-N05: a DASHED code is 2-10 characters, upper-case letters and digits, starting with a letter. */
    static final Pattern DASHED_CODE = Pattern.compile("[A-Z][A-Z0-9]{1,9}");

    private static final Pattern NEVER_REST = Pattern.compile("[0-9]*");
    private static final Pattern YEARLY_REST = Pattern.compile("[0-9]{4}-[0-9]*");
    private static final Pattern MONTHLY_REST = Pattern.compile("[0-9]{4}(0[1-9]|1[0-2])-[0-9]*");

    private NumberingSchemeRules() {
    }

    /** FR-N05 and FR-N12: refuses (400) a DASHED code outside the rule, a DASHED suffix, and a scheme over 50 chars. */
    static void requireValid(NumberingConfiguration scheme) {
        if (scheme.getNumberFormat() == NumberFormat.DASHED) {
            if (scheme.getPrefix() == null || !DASHED_CODE.matcher(scheme.getPrefix()).matches()) {
                throw new BadRequestException("A DASHED document code must be 2-10 upper-case letters or digits, "
                        + "starting with a letter");
            }
            if (scheme.getSuffix() != null && !scheme.getSuffix().isBlank()) {
                throw new BadRequestException("A DASHED numbering configuration has no suffix");
            }
        }
        requireFits(scheme);
    }

    /**
     * Document numbers are VARCHAR(50). COMPACT: prefix + suffix + up to 6 period characters + padding (unchanged).
     * DASHED: code + two separators + up to 6 period characters + padding.
     */
    private static void requireFits(NumberingConfiguration scheme) {
        int prefix = scheme.getPrefix() == null ? 0 : scheme.getPrefix().length();
        int padding = scheme.getPadding() == null ? 0 : scheme.getPadding();
        int length = scheme.getNumberFormat() == NumberFormat.DASHED
                ? prefix + 2 + 6 + padding
                : prefix + (scheme.getSuffix() == null ? 0 : scheme.getSuffix().length()) + 6 + padding;
        if (length > 50) {
            throw new BadRequestException(
                    "Numbering scheme is too long: document numbers are limited to 50 characters");
        }
    }

    /**
     * FR-N10: true when the two schemes could produce the same document number (case-insensitive), or are two DASHED
     * schemes with the same code. COMPACT against COMPACT is out of scope (decisions §4) and is never reported here.
     */
    static boolean overlaps(NumberingConfiguration a, NumberingConfiguration b) {
        boolean aDashed = a.getNumberFormat() == NumberFormat.DASHED;
        boolean bDashed = b.getNumberFormat() == NumberFormat.DASHED;
        if (aDashed && bDashed) {
            return upper(a.getPrefix()).equals(upper(b.getPrefix()));
        }
        if (aDashed) {
            return dashedMeetsCompact(a, b);
        }
        return bDashed && dashedMeetsCompact(b, a);
    }

    /**
     * A COMPACT number is its stem P followed only by digits, and a DASHED number with code K is {@code K-} followed by
     * the period and separators of its reset policy, then digits. They can be equal only if upper(P) = upper(K) + "-" +
     * R, where R is a possible start of the DASHED remainder up to and including its last separator (decisions §2.4).
     */
    private static boolean dashedMeetsCompact(NumberingConfiguration dashed, NumberingConfiguration compact) {
        String code = upper(dashed.getPrefix()) + "-";
        String stem = upper(compact.stem());
        if (!stem.startsWith(code)) {
            return false;
        }
        String rest = stem.substring(code.length());
        Pattern possible = switch (dashed.getResetPolicy() == null ? ResetPolicy.NEVER : dashed.getResetPolicy()) {
            case NEVER -> NEVER_REST;
            case YEARLY -> YEARLY_REST;
            case MONTHLY -> MONTHLY_REST;
        };
        return possible.matcher(rest).matches();
    }

    private static String upper(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT);
    }
}
