package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;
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

    // D10 + D11: the period comes from the business zone, and the sequence
    // returned by the atomic UPDATE is formatted unchanged
    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "NEVER,   null,    PRE000007",
            "YEARLY,  2027,    PRE27000007",
            "MONTHLY, 2027-01, PRE2701000007" })
    void issuesNumberForBusinessZonePeriod(ResetPolicy policy, String expectedPeriod, String expectedNumber) {
        givenConfig(policy);
        when(query.getSingleResult()).thenReturn(7L);

        String number = service.generateNextNumber("INV");

        assertThat(number).isEqualTo(expectedNumber);
        verify(entityManager).createNativeQuery(NumberingService.NEXT_SEQUENCE_SQL, Long.class);
        verify(query).setParameter("period", expectedPeriod);
        verify(query).setParameter("id", configId);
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

    private void givenConfig(ResetPolicy policy) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setId(configId);
        config.setPrefix("PRE");
        config.setPadding(6);
        config.setResetPolicy(policy);
        when(documentTypes.existsByCode("INV")).thenReturn(true);
        when(repository.findByDocumentTypeCode("INV")).thenReturn(Optional.of(config));
        when(entityManager.createNativeQuery(anyString(), eq(Long.class))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
    }

    private NumberingConfiguration existingConfig(ResetPolicy policy) {
        DocumentType type = new DocumentType();
        type.setId(UUID.randomUUID());
        type.setCode("INV");
        NumberingConfiguration existing = new NumberingConfiguration();
        existing.setId(configId);
        existing.setDocumentType(type);
        existing.setResetPolicy(policy);
        when(repository.findById(configId)).thenReturn(Optional.of(existing));
        when(documentTypes.existsById(type.getId())).thenReturn(true);
        when(repository.save(any(NumberingConfiguration.class))).thenAnswer(inv -> inv.getArgument(0));
        return existing;
    }

    private static NumberingConfigurationRequest request(NumberingConfiguration existing, String policy) {
        return new NumberingConfigurationRequest(existing.getDocumentType().getId(), "PRE", null, 1L, 6, policy);
    }
}
