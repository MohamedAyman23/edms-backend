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

    private static NumberingConfiguration config(ResetPolicy policy, String suffix) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setPrefix("PRE");
        config.setSuffix(suffix);
        config.setPadding(6);
        config.setResetPolicy(policy);
        return config;
    }
}
