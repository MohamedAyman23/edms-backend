package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;

class NumberingConfigurationTest {

    private static final LocalDate OCT_2026 = LocalDate.of(2026, 10, 2);

    // D10: the issued sequence is formatted as-is (no extra +1)
    @Test
    void neverPolicyFormatsIssuedSequence() {
        assertThat(config(ResetPolicy.NEVER, null).formatNumber(7, OCT_2026)).isEqualTo("PRE000007");
    }

    // D11: YEARLY carries yy, MONTHLY carries yyMM, both before the padded sequence
    @Test
    void periodPoliciesIncludeTheirMarker() {
        assertThat(config(ResetPolicy.YEARLY, null).formatNumber(7, OCT_2026)).isEqualTo("PRE26000007");
        assertThat(config(ResetPolicy.MONTHLY, null).formatNumber(7, OCT_2026)).isEqualTo("PRE2610000007");
    }

    @Test
    void suffixKeepsItsPositionAfterPrefix() {
        assertThat(config(ResetPolicy.YEARLY, "-X").formatNumber(12, OCT_2026)).isEqualTo("PRE-X26000012");
    }

    @Test
    void periodMatchesPolicy() {
        assertThat(config(ResetPolicy.NEVER, null).periodOf(OCT_2026)).isNull();
        assertThat(config(ResetPolicy.YEARLY, null).periodOf(OCT_2026)).isEqualTo("2026");
        assertThat(config(ResetPolicy.MONTHLY, null).periodOf(OCT_2026)).isEqualTo("2026-10");
    }

    // ==================== Spec 015 ====================

    // FR-N02: DASHED {code}-{yyyyMM|yyyy}-{sequence}, NEVER {code}-{sequence}; widens past 10^padding - 1
    @Test
    void dashedFormatsCodePeriodAndSequence() {
        assertThat(dashed(ResetPolicy.MONTHLY).formatNumber(7, "2026-10")).isEqualTo("CI-202610-00007");
        assertThat(dashed(ResetPolicy.YEARLY).formatNumber(7, "2026")).isEqualTo("CI-2026-00007");
        assertThat(dashed(ResetPolicy.NEVER).formatNumber(7, (String) null)).isEqualTo("CI-00007");
        assertThat(dashed(ResetPolicy.MONTHLY).formatNumber(100000, "2026-10")).isEqualTo("CI-202610-100000");
        assertThat(dashed(ResetPolicy.MONTHLY).formatNumber(1, OCT_2026)).isEqualTo("CI-202610-00001");
    }

    // FR-N04: COMPACT output from a stored period string equals the date-based output it always had
    @Test
    void compactFromAPeriodEqualsCompactFromADate() {
        assertThat(config(ResetPolicy.MONTHLY, null).formatNumber(7, "2026-10")).isEqualTo("PRE2610000007");
        assertThat(config(ResetPolicy.YEARLY, "-X").formatNumber(12, "2026")).isEqualTo("PRE-X26000012");
        assertThat(config(ResetPolicy.NEVER, null).formatNumber(7, (String) null)).isEqualTo("PRE000007");
    }

    // FR-N11: exactly what the formatter can produce, for any period; case-sensitive
    @Test
    void matchesNumberAcceptsOnlyProducibleNumbers() {
        NumberingConfiguration monthly = dashed(ResetPolicy.MONTHLY);
        assertThat(monthly.matchesNumber("CI-202610-00045")).isTrue();
        assertThat(monthly.matchesNumber("CI-203001-123456")).isTrue();
        assertThat(monthly.matchesNumber("CI-202613-00045")).as("month 13").isFalse();
        assertThat(monthly.matchesNumber("CI-202610-0045")).as("too short").isFalse();
        assertThat(monthly.matchesNumber("CI-202610-012345")).as("leading zero beyond padding").isFalse();
        assertThat(monthly.matchesNumber("ci-202610-00045")).as("case").isFalse();
        assertThat(monthly.matchesNumber("CI-2026-00045")).as("yearly shape").isFalse();
        assertThat(dashed(ResetPolicy.NEVER).matchesNumber("CI-00045")).isTrue();
        assertThat(config(ResetPolicy.MONTHLY, "-X").matchesNumber("PRE-X2610000007")).isTrue();
        assertThat(config(ResetPolicy.MONTHLY, "-X").matchesNumber("PRE-X2613000007")).isFalse();
        assertThat(config(ResetPolicy.NEVER, null).matchesNumber("PRE000007")).isTrue();
        assertThat(config(ResetPolicy.NEVER, null).matchesNumber("PRE.00007")).isFalse();
    }

    private static NumberingConfiguration dashed(ResetPolicy policy) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setPrefix("CI");
        config.setPadding(5);
        config.setResetPolicy(policy);
        config.setNumberFormat(NumberingConfiguration.NumberFormat.DASHED);
        return config;
    }

    private static NumberingConfiguration config(ResetPolicy policy, String suffix) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setPrefix("PRE");
        config.setSuffix(suffix);
        config.setPadding(6);
        config.setResetPolicy(policy);
        return config;
    }
}
