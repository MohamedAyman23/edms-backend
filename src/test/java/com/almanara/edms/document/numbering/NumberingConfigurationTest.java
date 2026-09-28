package com.almanara.edms.document.numbering;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;

class NumberingConfigurationTest {

    @ParameterizedTest
    @CsvSource({
            "NEVER, INV000001, ''",
            "YEARLY, INV26000001, 2026",
            "MONTHLY, INV202612000001, 2026-12"
    })
    void firstAllocationReturnsAndPersistsTheSameSequence(ResetPolicy policy, String expectedNumber,
            String expectedPeriod) {
        NumberingConfiguration config = configuration(policy);

        assertEquals(expectedNumber, config.allocateNumber(LocalDate.of(2026, 12, 31)));
        assertEquals(1L, config.getCurrentSequence());
        assertEquals(expectedPeriod.isEmpty() ? null : expectedPeriod, config.getSequencePeriod());
    }

    @ParameterizedTest
    @CsvSource({
            "NEVER, INV000100",
            "YEARLY, INV27000100",
            "MONTHLY, INV202701000100"
    })
    void customSequenceStartIsUsedForAnUnusedConfiguration(ResetPolicy policy, String expectedNumber) {
        NumberingConfiguration config = configuration(policy);
        config.setSequenceStart(100L);

        assertEquals(expectedNumber, config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals(100L, config.getCurrentSequence());
    }

    @ParameterizedTest
    @CsvSource({
            "YEARLY, 2026, 2027, INV27000001",
            "MONTHLY, 2026-12, 2027-01, INV202701000001"
    })
    void januaryRolloverResetsToTheStart(ResetPolicy policy, String previousPeriod, String nextPeriod,
            String expectedNumber) {
        NumberingConfiguration config = configuration(policy);
        config.setCurrentSequence(500L);
        config.setSequencePeriod(previousPeriod);

        assertEquals(expectedNumber, config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals(1L, config.getCurrentSequence());
        assertEquals(nextPeriod, config.getSequencePeriod());
    }

    @ParameterizedTest
    @CsvSource({
            "2027-01, 2027-02-01, INV202702000100",
            "2027-02, 2027-03-01, INV202703000100",
            "2026-01, 2027-06-01, INV202706000100"
    })
    void monthlyResetHonorsCustomStartEvenAfterSkippedMonths(String previousPeriod, LocalDate date,
            String expectedNumber) {
        NumberingConfiguration config = configuration(ResetPolicy.MONTHLY);
        config.setSequenceStart(100L);
        config.setCurrentSequence(789L);
        config.setSequencePeriod(previousPeriod);

        assertEquals(expectedNumber, config.allocateNumber(date));
        assertEquals(100L, config.getCurrentSequence());
    }

    @Test
    void yearlyResetHonorsCustomStartAfterSkippedYears() {
        NumberingConfiguration config = configuration(ResetPolicy.YEARLY);
        config.setSequenceStart(100L);
        config.setCurrentSequence(789L);
        config.setSequencePeriod("2024");

        assertEquals("INV27000100", config.allocateNumber(LocalDate.of(2027, 6, 30)));
        assertEquals("INV27000101", config.allocateNumber(LocalDate.of(2027, 12, 31)));
        assertEquals(101L, config.getCurrentSequence());
        assertEquals("2027", config.getSequencePeriod());
    }

    @ParameterizedTest
    @CsvSource({
            "YEARLY, 2026, INV26000501, INV26000502",
            "MONTHLY, 2026-12, INV202612000501, INV202612000502"
    })
    void successiveAllocationsWithinOnePeriodIncrementExactlyOnce(ResetPolicy policy, String period,
            String firstNumber, String secondNumber) {
        NumberingConfiguration config = configuration(policy);
        config.setCurrentSequence(500L);
        config.setSequencePeriod(period);

        assertEquals(firstNumber, config.allocateNumber(LocalDate.of(2026, 12, 1)));
        assertEquals(secondNumber, config.allocateNumber(LocalDate.of(2026, 12, 31)));
        assertEquals(502L, config.getCurrentSequence());
        assertEquals(period, config.getSequencePeriod());
    }

    @Test
    void neverPolicyContinuesAcrossYearAndMonthBoundaries() {
        NumberingConfiguration config = configuration(ResetPolicy.NEVER);
        config.setCurrentSequence(500L);

        assertEquals("INV000501", config.allocateNumber(LocalDate.of(2026, 12, 31)));
        assertEquals("INV000502", config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals("INV000503", config.allocateNumber(LocalDate.of(2027, 2, 1)));
        assertEquals(503L, config.getCurrentSequence());
        assertNull(config.getSequencePeriod());
    }

    @ParameterizedTest
    @CsvSource({
            "YEARLY, 2027, INV27000501, INV28000001",
            "MONTHLY, 2027-01, INV202701000501, INV202801000001"
    })
    void legacyCounterWithoutPeriodIsAdoptedWithoutReset(ResetPolicy policy, String currentPeriod,
            String firstNumber, String nextPeriodNumber) {
        NumberingConfiguration config = configuration(policy);
        config.setCurrentSequence(500L);

        assertEquals(firstNumber, config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals(501L, config.getCurrentSequence());
        assertEquals(currentPeriod, config.getSequencePeriod());
        assertEquals(nextPeriodNumber, config.allocateNumber(LocalDate.of(2028, 1, 1)));
        assertEquals(1L, config.getCurrentSequence());
    }

    @ParameterizedTest
    @CsvSource({
            "YEARLY, 2027, 2026-12-31",
            "MONTHLY, 2027-01, 2026-12-31"
    })
    void movingBackToAnOlderPeriodDoesNotReuseNumbers(ResetPolicy policy, String period, LocalDate date) {
        NumberingConfiguration config = configuration(policy);
        config.setCurrentSequence(500L);
        config.setSequencePeriod(period);

        assertThrows(IllegalStateException.class, () -> config.allocateNumber(date));
        assertAll(
                () -> assertEquals(500L, config.getCurrentSequence()),
                () -> assertEquals(period, config.getSequencePeriod()));
    }

    @Test
    void suffixPrecedesPeriodAndPaddingDoesNotTruncateLargeSequences() {
        NumberingConfiguration config = configuration(ResetPolicy.MONTHLY);
        config.setSuffix("-EX-");
        config.setPadding(2);
        config.setCurrentSequence(999L);
        config.setSequencePeriod("2027-01");

        assertEquals("INV-EX-2027011000", config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals(1000L, config.getCurrentSequence());
    }

    @ParameterizedTest
    @EnumSource(ResetPolicy.class)
    void blankSuffixIsOmitted(ResetPolicy policy) {
        NumberingConfiguration withoutSuffix = configuration(policy);
        NumberingConfiguration withBlankSuffix = configuration(policy);
        withBlankSuffix.setSuffix("  ");
        LocalDate date = LocalDate.of(2027, 1, 1);

        assertEquals(withoutSuffix.allocateNumber(date), withBlankSuffix.allocateNumber(date));
    }

    @Test
    void exhaustedSequenceDoesNotWrapAroundOrChangeItsPeriod() {
        NumberingConfiguration config = configuration(ResetPolicy.YEARLY);
        config.setCurrentSequence(Long.MAX_VALUE);
        config.setSequencePeriod("2027");

        assertThrows(IllegalStateException.class, () -> config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals(Long.MAX_VALUE, config.getCurrentSequence());
        assertEquals("2027", config.getSequencePeriod());
    }

    @Test
    void oversizedNumberDoesNotConsumeASequenceOrAdvanceThePeriod() {
        NumberingConfiguration config = configuration(ResetPolicy.MONTHLY);
        config.setCurrentSequence(500L);
        config.setSequencePeriod("2026-12");
        config.setPadding(50);

        assertThrows(IllegalStateException.class, () -> config.allocateNumber(LocalDate.of(2027, 1, 1)));
        assertEquals(500L, config.getCurrentSequence());
        assertEquals("2026-12", config.getSequencePeriod());
    }

    private NumberingConfiguration configuration(ResetPolicy policy) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setPrefix("INV");
        config.setResetPolicy(policy);
        return config;
    }
}
