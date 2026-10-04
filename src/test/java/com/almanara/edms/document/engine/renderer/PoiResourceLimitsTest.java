package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;

/** E8a: the formula length / nesting rule and the ZIP-violation detection. */
class PoiResourceLimitsTest {

    private void check(String formula) {
        PoiResourceLimits.requireFormulaWithinLimits(formula, "S!A1");
    }

    @Test
    void ordinaryFormulasPass() {
        assertThatCode(() -> check(null)).doesNotThrowAnyException();
        assertThatCode(() -> check("")).doesNotThrowAnyException();
        assertThatCode(() -> check("SUM(B1:B10)*IF(A1>0,ROUND(A1,2),0)")).doesNotThrowAnyException();
        assertThatCode(() -> check("Other!A1*2")).doesNotThrowAnyException();
    }

    @Test
    void theLengthLimitIsInclusive() {
        String atLimit = "1" + "+1".repeat((PoiResourceLimits.MAX_FORMULA_LENGTH - 1) / 2);
        assertThat(atLimit.length()).isLessThanOrEqualTo(PoiResourceLimits.MAX_FORMULA_LENGTH);
        assertThatCode(() -> check(atLimit)).doesNotThrowAnyException();

        String over = "1" + "+1".repeat(PoiResourceLimits.MAX_FORMULA_LENGTH / 2);
        assertThat(over.length()).isGreaterThan(PoiResourceLimits.MAX_FORMULA_LENGTH);
        assertThatThrownBy(() -> check(over)).isInstanceOf(TemplateResourceLimitException.class)
                .hasMessageContaining("longer than 8192").hasMessageContaining("S!A1");
    }

    @Test
    void theNestingLimitIsInclusive() {
        String atLimit = "(".repeat(PoiResourceLimits.MAX_FORMULA_NESTING) + "1"
                + ")".repeat(PoiResourceLimits.MAX_FORMULA_NESTING);
        assertThatCode(() -> check(atLimit)).doesNotThrowAnyException();

        String over = "(".repeat(PoiResourceLimits.MAX_FORMULA_NESTING + 1) + "1"
                + ")".repeat(PoiResourceLimits.MAX_FORMULA_NESTING + 1);
        assertThatThrownBy(() -> check(over)).isInstanceOf(TemplateResourceLimitException.class)
                .hasMessageContaining("nested deeper than 64");
    }

    @Test
    void sequentialParenthesesAreNotNesting() {
        String flat = "(1)+".repeat(1000) + "1";

        assertThatCode(() -> check(flat)).doesNotThrowAnyException();
    }

    @Test
    void arrayConstantBracesCountAsNestingToo() {
        String over = "{".repeat(PoiResourceLimits.MAX_FORMULA_NESTING + 1) + "1";

        assertThatThrownBy(() -> check(over)).isInstanceOf(TemplateResourceLimitException.class);
    }

    @Test
    void parenthesesInsideStringLiteralsAndQuotedSheetNamesAreIgnored() {
        assertThatCode(() -> check("\"" + "(".repeat(500) + "\"&A1")).doesNotThrowAnyException();
        assertThatCode(() -> check("'Sheet " + "(".repeat(500) + "'!A1")).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------ ZIP violation detection

    @Test
    void zipProtectionFailuresAreRecognisedEvenWhenWrapped() {
        assertThat(PoiResourceLimits.isLimitViolation(new java.io.IOException(
                "Zip bomb detected! The file would exceed the max. ratio of compressed file size to the size of the"
                        + " expanded data."))).isTrue();
        assertThat(PoiResourceLimits.isLimitViolation(new IllegalStateException("wrapped",
                new java.io.IOException("The file would exceed the max size of the entry of 100 bytes")))).isTrue();
    }

    @Test
    void ordinaryFailuresAreNotLimitViolations() {
        assertThat(PoiResourceLimits.isLimitViolation(new java.io.IOException("Stream closed"))).isFalse();
        assertThat(PoiResourceLimits.isLimitViolation(new RuntimeException())).isFalse();
        assertThat(PoiResourceLimits.isLimitViolation(null)).isFalse();
    }
}
