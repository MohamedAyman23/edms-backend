package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

class NumberingServiceTest {

    // 22:30 UTC on 31 Dec 2026 is already 00:30 on 1 Jan 2027 in Africa/Cairo (UTC+2)
    private static final Clock NEW_YEAR_IN_CAIRO =
            Clock.fixed(Instant.parse("2026-12-31T22:30:00Z"), ZoneOffset.UTC);

    private final NumberingConfigurationRepository repository = mock(NumberingConfigurationRepository.class);
    private final NumberingConfigurationMapper mapper = mock(NumberingConfigurationMapper.class);
    private final DocumentTypeRepository documentTypes = mock(DocumentTypeRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query query = mock(Query.class);

    private final NumberingService service = new NumberingService(repository, mapper,
            mock(AuditLogService.class), documentTypes, entityManager, NEW_YEAR_IN_CAIRO, "Africa/Cairo");

    private final UUID configId = UUID.randomUUID();

    // D10 + D11: the requested period comes from the business zone (both shapes are sent; the row's own reset policy
    // picks one), and the sequence and period returned by the atomic UPDATE are formatted unchanged (spec 015 FR-N15)
    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "NEVER,   null,    PRE000007",
            "YEARLY,  2027,    PRE27000007",
            "MONTHLY, 2027-01, PRE2701000007" })
    void issuesNumberForBusinessZonePeriod(ResetPolicy policy, String period, String expectedNumber) {
        givenConfig(policy);
        when(query.getSingleResult()).thenReturn(row(7, period, "PRE", null, 6, policy, "COMPACT", period));

        String number = service.generateNextNumber("INV");

        assertThat(number).isEqualTo(expectedNumber);
        verify(entityManager).createNativeQuery(NumberingService.NEXT_SEQUENCE_SQL);
        verify(query).setParameter("year", "2027");
        verify(query).setParameter("month", "2027-01");
        verify(query).setParameter("id", configId);
    }

    // Spec 015 AC-1: the Cairo month boundary of 2026-10-31T22:00:00Z decides the requested period (injected Clock).
    // The May/June rows fall in Egyptian summer time (UTC+3, reinstated in 2023): they fail on outdated tzdata.
    @ParameterizedTest
    @CsvSource({ "2026-10-31T21:59:59Z, 2026-10", "2026-10-31T22:00:00Z, 2026-11",
            "2026-05-31T20:59:59Z, 2026-05", "2026-05-31T21:00:00Z, 2026-06" })
    void theRequestedMonthFollowsTheCairoBoundary(String instant, String month) {
        NumberingService atBoundary = new NumberingService(repository, mapper, mock(AuditLogService.class),
                documentTypes, entityManager, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), "Africa/Cairo");
        givenConfig(ResetPolicy.MONTHLY);
        when(query.getSingleResult()).thenReturn(row(1, month, "CI", null, 5, ResetPolicy.MONTHLY, "DASHED", month));

        String number = atBoundary.generateNextNumber("INV");

        verify(query).setParameter("month", month);
        assertThat(number).isEqualTo("CI-" + month.replace("-", "") + "-00001");
    }

    // Spec 015 FR-N15 (B4): the number uses the scheme the locked statement returned, not the unlocked pre-read
    @Test
    void theNumberIsFormattedFromTheLockedRowNotThePreRead() {
        givenConfig(ResetPolicy.NEVER);
        when(query.getSingleResult()).thenReturn(row(1, "2027-01", "CI", null, 5, ResetPolicy.MONTHLY, "DASHED",
                "2027-01"));

        assertThat(service.generateNextNumber("INV")).isEqualTo("CI-202701-00001");
    }

    // Spec 015 FR-N14 / D15-12 option A: a stored period later than the requested one is kept, never moved back
    @Test
    void aStoredPeriodLaterThanTheRequestedOneIsKept() {
        givenConfig(ResetPolicy.MONTHLY);
        when(query.getSingleResult()).thenReturn(row(2, "2027-02", "PRE", null, 6, ResetPolicy.MONTHLY, "COMPACT",
                "2027-01"));

        assertThat(service.generateNextNumber("INV")).isEqualTo("PRE2702000002");
    }

    // Spec 015 FR-N17: a number already registered (manual, or another series) is skipped under the same row lock
    @Test
    void allocationSkipsRegisteredNumbers() {
        givenConfig(ResetPolicy.NEVER);
        when(query.getSingleResult()).thenReturn(row(41, null, "PRE", null, 6, ResetPolicy.NEVER, "COMPACT", null),
                row(42, null, "PRE", null, 6, ResetPolicy.NEVER, "COMPACT", null),
                row(43, null, "PRE", null, 6, ResetPolicy.NEVER, "COMPACT", null));
        when(repository.isDocumentNumberRegistered("PRE000041")).thenReturn(true);
        when(repository.isDocumentNumberRegistered("PRE000042")).thenReturn(true);

        assertThat(service.generateNextNumber("INV")).isEqualTo("PRE000043");
        verify(query, org.mockito.Mockito.times(3)).getSingleResult();
    }

    // FR-N17/FR-N21: skipping is driven only by the existence check; any database failure propagates unchanged
    @Test
    void aDatabaseFailureDuringTheSkipCheckPropagatesWithoutSkipping() {
        givenConfig(ResetPolicy.NEVER);
        when(query.getSingleResult()).thenReturn(row(1, null, "PRE", null, 6, ResetPolicy.NEVER, "COMPACT", null));
        org.springframework.dao.DataAccessResourceFailureException down =
                new org.springframework.dao.DataAccessResourceFailureException("connection lost");
        when(repository.isDocumentNumberRegistered("PRE000001")).thenThrow(down);

        assertThatThrownBy(() -> service.generateNextNumber("INV")).isSameAs(down);
        verify(query, org.mockito.Mockito.times(1)).getSingleResult();
    }

    @Test
    void aDatabaseFailureOfTheCounterStatementPropagates() {
        givenConfig(ResetPolicy.NEVER);
        jakarta.persistence.PersistenceException failure = new jakarta.persistence.PersistenceException("boom");
        when(query.getSingleResult()).thenThrow(failure);

        assertThatThrownBy(() -> service.generateNextNumber("INV")).isSameAs(failure);
        verify(repository, never()).isDocumentNumberRegistered(anyString());
    }

    @Test
    void aNumberLongerThanTheColumnIsRefusedNotTruncated() {
        givenConfig(ResetPolicy.NEVER);
        when(query.getSingleResult()).thenReturn(
                row(1, null, "P".repeat(10), "S".repeat(10), 31, ResetPolicy.NEVER, "COMPACT", null));

        assertThatThrownBy(() -> service.generateNextNumber("INV"))
                .isInstanceOf(com.almanara.edms.common.exception.ConflictException.class)
                .hasMessageContaining("no number left");
    }

    @Test
    void changingResetPolicyClearsStoredPeriod() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.NEVER);
        doAnswer(inv -> {
            inv.<NumberingConfiguration>getArgument(1).setResetPolicy(ResetPolicy.YEARLY);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        service.updateConfiguration(configId, request(existing, "YEARLY"));

        verify(repository).clearCurrentPeriod(configId);
    }

    @Test
    void keepingResetPolicyKeepsStoredPeriod() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.YEARLY);

        service.updateConfiguration(configId, request(existing, "YEARLY"));

        verify(repository, never()).clearCurrentPeriod(any());
    }

    // Spec 010 FR-005: document numbers are VARCHAR(50); a scheme that can exceed it is refused (400)
    @Test
    void createConfigurationRefusesASchemeLongerThanFiftyCharacters() {
        DocumentType type = new DocumentType();
        type.setId(UUID.randomUUID());
        NumberingConfiguration entity = new NumberingConfiguration();
        entity.setPrefix("PREFIX1234");
        entity.setSuffix("SUFFIX1234");
        entity.setPadding(40);
        when(mapper.toEntity(any())).thenReturn(entity);
        when(documentTypes.existsById(type.getId())).thenReturn(true);
        when(documentTypes.getReferenceById(type.getId())).thenReturn(type);

        assertThatThrownBy(() -> service.createConfiguration(
                new NumberingConfigurationRequest(type.getId(), "PREFIX1234", "SUFFIX1234", 1L, 40, "NEVER", null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateConfigurationRefusesASchemeLongerThanFiftyCharacters() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.NEVER);
        existing.setPrefix("PRE");
        doAnswer(inv -> {
            inv.<NumberingConfiguration>getArgument(1).setPadding(45);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        assertThatThrownBy(() -> service.updateConfiguration(configId, request(existing, "NEVER")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).save(any());
    }

    // Spec 010 FR-005 / Q4: an issued series refuses real changes (409) but accepts identical settings
    @Test
    void updateConfigurationRefusesChangingAnIssuedSeries() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.NEVER);
        existing.setPrefix("PRE");
        existing.setCurrentSequence(3L);
        doAnswer(inv -> {
            inv.<NumberingConfiguration>getArgument(1).setPrefix("OTHER");
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        assertThatThrownBy(() -> service.updateConfiguration(configId, request(existing, "NEVER")))
                .isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void identicalSettingsOnAnIssuedSeriesAreAccepted() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.NEVER);
        existing.setPrefix("PRE");
        existing.setCurrentSequence(3L);

        service.updateConfiguration(configId, request(existing, "NEVER"));

        assertThat(existing.getPrefix()).isEqualTo("PRE");
        verify(repository, never()).clearCurrentPeriod(any());
    }

    @Test
    void aBlankSuffixAndNoSuffixAreTheSameSettingOnAnIssuedSeries() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.NEVER);
        existing.setPrefix("PRE");
        existing.setSuffix("");
        existing.setCurrentSequence(3L);
        doAnswer(inv -> {
            inv.<NumberingConfiguration>getArgument(1).setSuffix(null);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        service.updateConfiguration(configId, request(existing, "NEVER"));

        verify(repository).save(existing);
    }

    // T030.1: both deactivation sites throw the typed subtype, still a ConflictException with the same message
    @Test
    void deactivatedConfigurationThrowsNumberingInactiveException() {
        givenConfig(ResetPolicy.NEVER);
        NumberingConfiguration config = repository.findByDocumentTypeCode("INV").orElseThrow();
        config.setActive(false);

        assertThatThrownBy(() -> service.generateNextNumber("INV"))
                .isExactlyInstanceOf(NumberingInactiveException.class)
                .isInstanceOf(com.almanara.edms.common.exception.ConflictException.class)
                .hasMessage("Numbering is deactivated for document type: INV");
        verify(entityManager, never()).createNativeQuery(anyString());
    }

    @Test
    void configurationDeactivatedBeforeTheAtomicUpdateThrowsNumberingInactiveException() {
        givenConfig(ResetPolicy.NEVER);
        when(query.getSingleResult()).thenThrow(new jakarta.persistence.NoResultException());

        assertThatThrownBy(() -> service.generateNextNumber("INV"))
                .isExactlyInstanceOf(NumberingInactiveException.class)
                .hasMessage("Numbering is deactivated for document type: INV");
    }

    private void givenConfig(ResetPolicy policy) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setId(configId);
        config.setPrefix("PRE");
        config.setPadding(6);
        config.setResetPolicy(policy);
        when(documentTypes.existsByCode("INV")).thenReturn(true);
        when(repository.findByDocumentTypeCode("INV")).thenReturn(Optional.of(config));
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
    }

    /** A row of NEXT_SEQUENCE_SQL's RETURNING clause. */
    private static Object[] row(long sequence, String period, String prefix, String suffix, int padding,
            ResetPolicy policy, String format, String requestedPeriod) {
        return new Object[] { sequence, period, prefix, suffix, padding, policy.name(), format, requestedPeriod };
    }

    /** A row of NumberingConfigurationRepository.SCHEME_COLUMNS. */
    private static Object[] scheme(UUID id, UUID typeId, String prefix, String suffix, int padding, ResetPolicy policy,
            String format) {
        return new Object[] { id, typeId, prefix, suffix, padding, policy.name(), format, 1L, true };
    }

    // ==================== Spec 015: scheme rules on every scheme write ====================

    @Test
    void everySchemeWriteTakesTheSchemeLockFirst() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.NEVER);

        service.updateConfiguration(configId, request(existing, "NEVER"));

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(repository);
        order.verify(repository).lockNumberingScheme(NumberingService.NUMBERING_SCHEME_LOCK_KEY);
        order.verify(repository).findByIdForUpdate(configId);
    }

    @Test
    void aDashedCodeOutsideTheRuleIsRefused() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.MONTHLY);
        doAnswer(inv -> {
            NumberingConfiguration target = inv.getArgument(1);
            target.setPrefix("ci");
            target.setNumberFormat(NumberingConfiguration.NumberFormat.DASHED);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        assertThatThrownBy(() -> service.updateConfiguration(configId, request(existing, "MONTHLY")))
                .isInstanceOf(com.almanara.edms.common.exception.BadRequestException.class)
                .hasMessageContaining("upper-case");
        verify(repository, never()).save(any());
    }

    @Test
    void aDashedConfigurationWithASuffixIsRefused() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.MONTHLY);
        doAnswer(inv -> {
            NumberingConfiguration target = inv.getArgument(1);
            target.setPrefix("CI");
            target.setSuffix("-X");
            target.setNumberFormat(NumberingConfiguration.NumberFormat.DASHED);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        assertThatThrownBy(() -> service.updateConfiguration(configId, request(existing, "MONTHLY")))
                .isInstanceOf(com.almanara.edms.common.exception.BadRequestException.class)
                .hasMessageContaining("no suffix");
    }

    // FR-N10: a COMPACT stem that can produce DASHED CI's numbers is refused, also when it is deactivated
    @Test
    void anOverlappingSchemeIsRefused() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.MONTHLY);
        doAnswer(inv -> {
            NumberingConfiguration target = inv.getArgument(1);
            target.setPrefix("CI");
            target.setNumberFormat(NumberingConfiguration.NumberFormat.DASHED);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());
        Object[] compact = scheme(UUID.randomUUID(), UUID.randomUUID(), "CI-2026", "10-", 5, ResetPolicy.NEVER,
                "COMPACT");
        compact[8] = false;
        when(repository.findAllSchemes()).thenReturn(java.util.List.<Object[]>of(compact));

        assertThatThrownBy(() -> service.updateConfiguration(configId, request(existing, "MONTHLY")))
                .isInstanceOf(com.almanara.edms.common.exception.ConflictException.class)
                .hasMessageContaining("overlaps");
        verify(repository, never()).save(any());
    }

    // FR-N06: a stored period alone marks a series issued (the hasIssuedNumbers rule), so its format is fixed
    @Test
    void aSeriesIssuedOnlyByItsPeriodRefusesAFormatChange() {
        NumberingConfiguration existing = existingConfig(ResetPolicy.MONTHLY);
        existing.setPrefix("PRE");
        when(repository.hasIssuedNumbers(configId)).thenReturn(true);
        doAnswer(inv -> {
            inv.<NumberingConfiguration>getArgument(1).setNumberFormat(NumberingConfiguration.NumberFormat.DASHED);
            return null;
        }).when(mapper).updateEntityFromRequest(any(), any());

        assertThatThrownBy(() -> service.updateConfiguration(configId, request(existing, "MONTHLY")))
                .isInstanceOf(com.almanara.edms.common.exception.ConflictException.class)
                .hasMessageContaining("issued");
    }

    // ==================== Spec 015: manual numbers ====================

    @ParameterizedTest
    @CsvSource({ "' '", "-CI-1", "CI 1", "CI#1", "Ç1" })
    void aManualNumberWithInvalidCharactersIsRefused(String number) {
        assertThatThrownBy(() -> service.checkManualNumber(UUID.randomUUID(), number))
                .isInstanceOf(com.almanara.edms.common.exception.BadRequestException.class);
        verify(repository, never()).lockSchemesInIdOrder(any());
    }

    @Test
    void aManualNumberOfATypeWithoutConfigurationIsTrimmedAndAccepted() {
        assertThat(service.checkManualNumber(UUID.randomUUID(), "  FREE/2026.1 ")).isEqualTo("FREE/2026.1");
        verify(repository, never()).lockSchemesInIdOrder(any());
    }

    @Test
    void aManualNumberMustMatchItsOwnConfigurationAndLocksEveryMatchingOne() {
        UUID type = UUID.randomUUID();
        UUID own = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID unrelated = UUID.randomUUID();
        Object[] ownRow = scheme(own, type, "CI", null, 5, ResetPolicy.MONTHLY, "DASHED");
        Object[] otherRow = scheme(other, UUID.randomUUID(), "CI-202610-", null, 5, ResetPolicy.NEVER, "COMPACT");
        when(repository.findAllSchemes()).thenReturn(java.util.List.of(ownRow, otherRow,
                scheme(unrelated, UUID.randomUUID(), "PX1-", null, 6, ResetPolicy.NEVER, "COMPACT")));
        when(repository.lockSchemesInIdOrder(any())).thenReturn(java.util.List.of(ownRow, otherRow));

        assertThat(service.checkManualNumber(type, "CI-202610-00045")).isEqualTo("CI-202610-00045");
        verify(repository).lockSchemesInIdOrder(java.util.List.of(own, other));
    }

    @ParameterizedTest
    @CsvSource({ "CI-202613-00045", "CI-2026-00045", "CI-202610-0045", "CI-202610-045678", "ci-202610-00045" })
    void aManualNumberNotProducibleByItsConfigurationIsRefused(String number) {
        UUID type = UUID.randomUUID();
        Object[] ownRow = scheme(UUID.randomUUID(), type, "CI", null, 5, ResetPolicy.MONTHLY, "DASHED");
        when(repository.findAllSchemes()).thenReturn(java.util.List.<Object[]>of(ownRow));
        when(repository.lockSchemesInIdOrder(any())).thenReturn(java.util.List.<Object[]>of(ownRow));

        assertThatThrownBy(() -> service.checkManualNumber(type, number))
                .isInstanceOf(com.almanara.edms.common.exception.BadRequestException.class)
                .hasMessageContaining("for example CI-202701-00001");
    }

    private NumberingConfiguration existingConfig(ResetPolicy policy) {
        DocumentType type = new DocumentType();
        type.setId(UUID.randomUUID());
        type.setCode("INV");
        NumberingConfiguration existing = new NumberingConfiguration();
        existing.setId(configId);
        existing.setDocumentType(type);
        existing.setResetPolicy(policy);
        when(repository.findByIdForUpdate(configId)).thenReturn(Optional.of(existing));
        when(documentTypes.existsById(type.getId())).thenReturn(true);
        when(repository.save(any(NumberingConfiguration.class))).thenAnswer(inv -> inv.getArgument(0));
        return existing;
    }

    private static NumberingConfigurationRequest request(NumberingConfiguration existing, String policy) {
        return new NumberingConfigurationRequest(existing.getDocumentType().getId(), "PRE", null, 1L, 6, policy, null);
    }
}
