package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.NumberFormat;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;

/** Spec 015 FR-N05, FR-N10, FR-N12 and the decisions §2.4 overlap table, against the real formatter. */
class NumberingSchemeRulesTest {

    // decisions §2.4: DASHED code CI against a COMPACT stem (prefix + suffix), for each DASHED reset policy
    @ParameterizedTest(name = "{0}+{1} vs DASHED CI {2}: overlaps={3}")
    @CsvSource(nullValues = "null", value = {
            "CI-202610-, null, MONTHLY, true",
            "CI-202610-, null, NEVER,   false",
            "CI-202610-, null, YEARLY,  false",
            "CI-,        null, NEVER,   true",
            "CI,         -,    NEVER,   true",
            "C,          I-,   NEVER,   true",
            "CI-,        null, YEARLY,  false",
            "CI-2026-,   null, YEARLY,  true",
            "CI-2026-0,  null, YEARLY,  true",
            "CI-2026,    null, NEVER,   true",
            "CI-2026,    null, YEARLY,  false",
            "CI-2026,    null, MONTHLY, false",
            "CI-202613-, null, MONTHLY, false",
            "CI-EXP,     null, NEVER,   false",
            "CI-A,       null, MONTHLY, false",
            "CI,         null, NEVER,   false",
            "CIX,        null, MONTHLY, false",
            "CI2,        null, YEARLY,  false",
            "ci-,        null, NEVER,   true" })
    void overlapTable(String prefix, String suffix, ResetPolicy dashedPolicy, boolean overlaps) {
        NumberingConfiguration compact = compact(prefix, suffix, ResetPolicy.NEVER, 5);
        NumberingConfiguration dashed = dashed("CI", dashedPolicy, 5);

        assertThat(NumberingSchemeRules.overlaps(dashed, compact)).isEqualTo(overlaps);
        assertThat(NumberingSchemeRules.overlaps(compact, dashed)).as("both directions").isEqualTo(overlaps);
    }

    @Test
    void twoDashedConfigurationsOverlapExactlyWhenTheirCodesAreEqualIgnoringCase() {
        assertThat(NumberingSchemeRules.overlaps(dashed("CI", ResetPolicy.MONTHLY, 5),
                dashed("CI", ResetPolicy.NEVER, 6))).isTrue();
        assertThat(NumberingSchemeRules.overlaps(dashed("CI", ResetPolicy.MONTHLY, 5),
                dashed("CIX", ResetPolicy.MONTHLY, 5))).isFalse();
    }

    @Test
    void compactAgainstCompactIsOutOfScope() {
        assertThat(NumberingSchemeRules.overlaps(compact("A", null, ResetPolicy.NEVER, 6),
                compact("A0", null, ResetPolicy.NEVER, 5))).isFalse();
    }

    /**
     * The rule never admits a colliding pair: for every allowed pair of the table, outputs over a range of sequences,
     * paddings and periods (both formatters, every COMPACT policy) never coincide, case-insensitively.
     */
    @Test
    void allowedPairsNeverProduceTheSameNumber() {
        String[][] stems = { { "CI-202610-", null }, { "CI-", null }, { "CI-2026-", null }, { "CI-2026", null },
                { "CI-202613-", null }, { "CI-EXP", null }, { "CI-A", null }, { "CI", null }, { "CIX", null },
                { "CI2", null }, { "CI", "-" }, { "CI-2026-0", null } };
        String[] periods = { "2025-12", "2026-01", "2026-10", "2027-06" };
        for (String[] stem : stems) {
            for (ResetPolicy dashedPolicy : ResetPolicy.values()) {
                for (int dashedPadding : new int[] { 1, 4, 5, 6 }) {
                    NumberingConfiguration dashed = dashed("CI", dashedPolicy, dashedPadding);
                    for (ResetPolicy compactPolicy : ResetPolicy.values()) {
                        for (int compactPadding : new int[] { 1, 4, 5, 6 }) {
                            NumberingConfiguration compact = compact(stem[0], stem[1], compactPolicy, compactPadding);
                            if (!NumberingSchemeRules.overlaps(dashed, compact)) {
                                assertThat(intersection(outputs(dashed, periods), outputs(compact, periods)))
                                        .as("%s+%s %s/%d vs CI %s/%d", stem[0], stem[1], compactPolicy, compactPadding,
                                                dashedPolicy, dashedPadding)
                                        .isEmpty();
                            }
                        }
                    }
                }
            }
        }
    }

    // A refused example with a stated collision really collides (decisions §2.4 "Why" column)
    @Test
    void refusedExamplesReallyCollide() {
        assertThat(dashed("CI", ResetPolicy.MONTHLY, 5).formatNumber(1, "2026-10"))
                .isEqualTo(compact("CI-202610-", null, ResetPolicy.NEVER, 5).formatNumber(1, (String) null));
        assertThat(dashed("CI", ResetPolicy.NEVER, 5).formatNumber(100000, (String) null))
                .isEqualTo(compact("CI-", null, ResetPolicy.NEVER, 6).formatNumber(100000, (String) null));
        assertThat(dashed("CI", ResetPolicy.YEARLY, 5).formatNumber(1, "2026"))
                .isEqualTo(compact("CI-2026-0", null, ResetPolicy.NEVER, 4).formatNumber(1, (String) null));
    }

    @ParameterizedTest
    @CsvSource({ "ci", "C", "1CI", "CI-", "CI_X", "ABCDEFGHIJK" })
    void aDashedCodeOutsideTheRuleIsRefused(String code) {
        assertThatThrownBy(() -> NumberingSchemeRules.requireValid(dashed(code, ResetPolicy.MONTHLY, 5)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void aDashedSchemeMustFitFiftyCharacters() {
        NumberingSchemeRules.requireValid(dashed("ABCDEFGHIJ", ResetPolicy.MONTHLY, 32)); // 10 + 2 + 6 + 32 = 50
        assertThatThrownBy(() -> NumberingSchemeRules.requireValid(dashed("ABCDEFGHIJ", ResetPolicy.MONTHLY, 33)))
                .isInstanceOf(BadRequestException.class);
    }

    private static Set<String> outputs(NumberingConfiguration scheme, String[] periods) {
        Set<String> out = new HashSet<>();
        long[] sequences = { 0, 1, 9, 10, 99, 100, 999, 1000, 9999, 10000, 99999, 100000, 999999, 1000000, 202600001 };
        for (long sequence : sequences) {
            for (String month : periods) {
                String period = switch (scheme.getResetPolicy()) {
                    case NEVER -> null;
                    case YEARLY -> month.substring(0, 4);
                    case MONTHLY -> month;
                };
                out.add(scheme.formatNumber(sequence, period).toUpperCase(Locale.ROOT));
            }
        }
        return out;
    }

    private static Set<String> intersection(Set<String> a, Set<String> b) {
        Set<String> both = new HashSet<>(a);
        both.retainAll(b);
        return both;
    }

    private static NumberingConfiguration dashed(String code, ResetPolicy policy, int padding) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setPrefix(code);
        config.setPadding(padding);
        config.setResetPolicy(policy);
        config.setNumberFormat(NumberFormat.DASHED);
        return config;
    }

    private static NumberingConfiguration compact(String prefix, String suffix, ResetPolicy policy, int padding) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setPrefix(prefix);
        config.setSuffix(suffix);
        config.setPadding(padding);
        config.setResetPolicy(policy);
        return config;
    }
}
