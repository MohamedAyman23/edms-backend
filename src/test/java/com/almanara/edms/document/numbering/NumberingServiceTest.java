package com.almanara.edms.document.numbering;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationResponse;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;

class NumberingServiceTest {

    private final NumberingConfigurationRepository repository = mock(NumberingConfigurationRepository.class);
    private final NumberingConfigurationMapper mapper = Mappers.getMapper(NumberingConfigurationMapper.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final DocumentTypeRepository documentTypeRepository = mock(DocumentTypeRepository.class);
    // Midnight has passed in the business timezone, while UTC is still December 31.
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T22:30:00Z"), ZoneId.of("Africa/Cairo"));
    private final NumberingService service = new NumberingService(repository, mapper, auditLogService,
            documentTypeRepository, clock);

    @Test
    void allocationUsesLockedConfigurationAndBusinessTimezone() {
        NumberingConfiguration config = configuration();
        config.setResetPolicy(ResetPolicy.MONTHLY);
        config.setCurrentSequence(500L);
        config.setSequencePeriod("2026-12");
        givenAllocationConfiguration(config);

        assertEquals("INV202701000001", service.generateNextNumber("INV"));
        assertEquals("INV202701000002", service.generateNextNumber("INV"));
        assertEquals(2L, config.getCurrentSequence());
        assertEquals("2027-01", config.getSequencePeriod());
        verify(repository, never()).findByDocumentTypeCode(any());
        verify(repository, never()).findById(any());
    }

    @Test
    void dateIsReadAfterAnAllocationWaitsForTheLockAcrossMidnight() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-31T23:59:59Z"));
        Clock advancingClock = mock(Clock.class);
        when(advancingClock.getZone()).thenReturn(ZoneId.of("UTC"));
        when(advancingClock.instant()).thenAnswer(invocation -> now.get());
        NumberingService midnightService = new NumberingService(repository, mapper, auditLogService,
                documentTypeRepository, advancingClock);
        NumberingConfiguration config = configuration();
        config.setResetPolicy(ResetPolicy.YEARLY);
        config.setCurrentSequence(500L);
        config.setSequencePeriod("2026");
        when(documentTypeRepository.existsByCode("INV")).thenReturn(true);
        when(repository.findForUpdateByDocumentTypeCode("INV")).thenAnswer(invocation -> {
            now.set(Instant.parse("2027-01-01T00:00:01Z"));
            return Optional.of(config);
        });

        assertEquals("INV27000001", midnightService.generateNextNumber("INV"));
        assertEquals("2027", config.getSequencePeriod());
    }

    @Test
    void savedSequenceMatchesReturnedNumber() {
        NumberingConfiguration config = configuration();
        config.setCurrentSequence(500L);
        givenAllocationConfiguration(config);

        assertEquals("INV000501", service.generateNextNumber("INV"));

        ArgumentCaptor<NumberingConfiguration> saved = ArgumentCaptor.forClass(NumberingConfiguration.class);
        verify(repository).save(saved.capture());
        assertSame(config, saved.getValue());
        assertEquals(501L, saved.getValue().getCurrentSequence());
        verify(auditLogService).logAction("Numbering", "INV", "GENERATE", "Previous sequence: 500",
                "Generated number: INV000501");
    }

    @Test
    void missingDocumentTypeDoesNotAllocate() {
        assertThrows(ResourceNotFoundException.class, () -> service.generateNextNumber("MISSING"));

        verifyNoInteractions(repository, auditLogService);
    }

    @Test
    void unavailableActiveConfigurationDoesNotAllocate() {
        when(documentTypeRepository.existsByCode("INV")).thenReturn(true);
        when(repository.findForUpdateByDocumentTypeCode("INV")).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.generateNextNumber("INV"));

        verify(repository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void auditFailureDoesNotLoseTheAllocatedNumber() {
        NumberingConfiguration config = configuration();
        givenAllocationConfiguration(config);
        doThrow(new IllegalStateException("Audit service unavailable"))
                .when(auditLogService).logAction(any(), any(), any(), any(), any());

        assertEquals("INV000001", service.generateNextNumber("INV"));
        assertEquals(1L, config.getCurrentSequence());
        verify(repository).save(config);
    }

    @Test
    void customStartIsHonoredByConfigurationCreationAndFirstAllocation() {
        DocumentType type = documentType();
        when(documentTypeRepository.existsById(type.getId())).thenReturn(true);
        when(documentTypeRepository.getReferenceById(type.getId())).thenReturn(type);
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        NumberingConfigurationRequest request = new NumberingConfigurationRequest(type.getId(), "INV", null,
                100L, 6, "MONTHLY");

        NumberingConfigurationResponse created = service.createConfiguration(request);

        assertEquals(100L, created.sequenceStart());
        assertEquals(0L, created.currentSequence());
        ArgumentCaptor<NumberingConfiguration> saved = ArgumentCaptor.forClass(NumberingConfiguration.class);
        verify(repository).save(saved.capture());
        givenAllocationConfiguration(saved.getValue());
        assertEquals("INV202701000100", service.generateNextNumber("INV"));
    }

    @Test
    void omittedOptionalCreationValuesRetainUsableDefaults() {
        DocumentType type = documentType();
        when(documentTypeRepository.existsById(type.getId())).thenReturn(true);
        when(documentTypeRepository.getReferenceById(type.getId())).thenReturn(type);
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        NumberingConfigurationRequest request = new NumberingConfigurationRequest(type.getId(), "INV", null,
                null, null, null);

        NumberingConfigurationResponse created = service.createConfiguration(request);

        assertAll(
                () -> assertEquals(1L, created.sequenceStart()),
                () -> assertEquals(6, created.padding()),
                () -> assertEquals("NEVER", created.resetPolicy()),
                () -> assertEquals(0L, created.currentSequence()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "documentType", "prefix", "suffix", "sequenceStart", "padding", "resetPolicy" })
    void issuedSeriesCannotBeReconfiguredToReuseExistingNumbers(String changedField) {
        NumberingConfiguration config = issuedConfiguration();
        givenUpdateConfiguration(config);
        UUID documentTypeId = changedField.equals("documentType") ? UUID.randomUUID() : config.getDocumentType().getId();
        NumberingConfigurationRequest request = new NumberingConfigurationRequest(documentTypeId,
                changedField.equals("prefix") ? "PO" : "INV",
                changedField.equals("suffix") ? "-OTHER-" : "-EX-",
                changedField.equals("sequenceStart") ? 100L : 1L,
                changedField.equals("padding") ? 8 : 6,
                changedField.equals("resetPolicy") ? "MONTHLY" : "YEARLY");
        when(documentTypeRepository.existsById(documentTypeId)).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> service.updateConfiguration(config.getId(), request));

        verify(repository, never()).save(any());
        assertAll(
                () -> assertEquals("INV", config.getPrefix()),
                () -> assertEquals("-EX-", config.getSuffix()),
                () -> assertEquals(1L, config.getSequenceStart()),
                () -> assertEquals(6, config.getPadding()),
                () -> assertEquals(ResetPolicy.YEARLY, config.getResetPolicy()),
                () -> assertEquals(10L, config.getCurrentSequence()),
                () -> assertEquals("2027", config.getSequencePeriod()));
    }

    @Test
    void unchangedIssuedSeriesCanBeSavedWithoutResettingItsCounterOrPeriod() {
        NumberingConfiguration config = issuedConfiguration();
        givenUpdateConfiguration(config);
        NumberingConfigurationRequest request = new NumberingConfigurationRequest(config.getDocumentType().getId(),
                "INV", "-EX-", 1L, 6, "YEARLY");

        NumberingConfigurationResponse updated = service.updateConfiguration(config.getId(), request);

        assertEquals(10L, updated.currentSequence());
        assertEquals("2027", config.getSequencePeriod());
        verify(repository).save(config);
    }

    @Test
    void omittedOptionalUpdateValuesPreserveIssuedSeriesAndItsPeriod() {
        NumberingConfiguration config = issuedConfiguration();
        givenUpdateConfiguration(config);
        NumberingConfigurationRequest request = new NumberingConfigurationRequest(config.getDocumentType().getId(),
                "INV", null, null, null, null);

        NumberingConfigurationResponse updated = service.updateConfiguration(config.getId(), request);

        assertAll(
                () -> assertEquals("-EX-", updated.suffix()),
                () -> assertEquals(1L, updated.sequenceStart()),
                () -> assertEquals(6, updated.padding()),
                () -> assertEquals("YEARLY", updated.resetPolicy()),
                () -> assertEquals(10L, updated.currentSequence()),
                () -> assertEquals("2027", config.getSequencePeriod()));
    }

    private void givenAllocationConfiguration(NumberingConfiguration config) {
        when(documentTypeRepository.existsByCode("INV")).thenReturn(true);
        when(repository.findForUpdateByDocumentTypeCode("INV")).thenReturn(Optional.of(config));
    }

    private void givenUpdateConfiguration(NumberingConfiguration config) {
        when(repository.findForUpdateById(config.getId())).thenReturn(Optional.of(config));
        when(documentTypeRepository.existsById(config.getDocumentType().getId())).thenReturn(true);
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private NumberingConfiguration issuedConfiguration() {
        NumberingConfiguration config = configuration();
        config.setSuffix("-EX-");
        config.setResetPolicy(ResetPolicy.YEARLY);
        config.setCurrentSequence(10L);
        config.setSequencePeriod("2027");
        return config;
    }

    private NumberingConfiguration configuration() {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setId(UUID.randomUUID());
        config.setDocumentType(documentType());
        config.setPrefix("INV");
        return config;
    }

    private DocumentType documentType() {
        DocumentType type = new DocumentType();
        type.setId(UUID.randomUUID());
        type.setCode("INV");
        type.setName("Invoice");
        return type;
    }
}
