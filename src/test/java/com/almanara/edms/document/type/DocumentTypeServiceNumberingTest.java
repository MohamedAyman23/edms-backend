package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.numbering.NumberingConfigurationMapper;
import com.almanara.edms.document.numbering.NumberingConfigurationRepository;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.type.dto.DocumentTypeRequest;
import com.almanara.edms.document.type.dto.DocumentTypeResponse;
import com.almanara.edms.document.type.entity.DocumentType;

import jakarta.persistence.EntityManager;

/**
 * Spec 010 FR-006/FR-007 (D3, D4, Q4): document-type numbering fields are pass-throughs to the type's
 * NumberingConfiguration. An omitted (null) field leaves the configuration unchanged; a document-type update never
 * clears a configuration or deactivates a counter; an issued series only refuses real changes. The default template
 * is independent of numbering and keeps clear-on-omit.
 */
class DocumentTypeServiceNumberingTest {

    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final DocumentTypeMapper mapper = mock(DocumentTypeMapper.class);
    private final NumberingConfigurationRepository configurations = mock(NumberingConfigurationRepository.class);
    private final NumberingService numberingService = new NumberingService(configurations,
            mock(NumberingConfigurationMapper.class), mock(AuditLogService.class), types, mock(EntityManager.class),
            Clock.fixed(Instant.parse("2026-01-15T10:00:00Z"), ZoneOffset.UTC), "Africa/Cairo");
    private final DocumentTypeService service = new DocumentTypeService(types, mapper,
            mock(DocumentCodeGenerator.class), numberingService, mock(TemplateRepository.class));

    private final UUID typeId = UUID.randomUUID();
    private DocumentType type;

    @BeforeEach
    void storedType() {
        type = new DocumentType();
        type.setId(typeId);
        type.setCode("INV");
        type.setName("Invoice");
        when(types.findById(typeId)).thenReturn(Optional.of(type));
        when(types.save(any(DocumentType.class))).thenAnswer(inv -> inv.getArgument(0));
        when(configurations.save(any(NumberingConfiguration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(configurations.saveAndFlush(any(NumberingConfiguration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toResponse(any(DocumentType.class))).thenReturn(new DocumentTypeResponse(typeId, "INV", "Invoice",
                null, null, null, null, null, null, null, null, null, true, null, null, null, null));
    }

    private NumberingConfiguration storedConfiguration(long issued) {
        NumberingConfiguration config = new NumberingConfiguration();
        config.setId(UUID.randomUUID());
        config.setDocumentType(type);
        config.setPrefix("INV");
        config.setSuffix("-A");
        config.setPadding(6);
        config.setSequenceStart(1L);
        config.setResetPolicy(ResetPolicy.YEARLY);
        config.setCurrentSequence(issued);
        when(configurations.findByDocumentTypeIdForUpdate(typeId)).thenReturn(Optional.of(config));
        return config;
    }

    private static DocumentTypeRequest nameOnly(String name) {
        return new DocumentTypeRequest(null, name, "desc", null, null, null, null, null, null);
    }

    private static void assertUnchanged(NumberingConfiguration config) {
        assertThat(config.isActive()).isTrue();
        assertThat(config.getPrefix()).isEqualTo("INV");
        assertThat(config.getSuffix()).isEqualTo("-A");
        assertThat(config.getPadding()).isEqualTo(6);
        assertThat(config.getSequenceStart()).isEqualTo(1L);
        assertThat(config.getResetPolicy()).isEqualTo(ResetPolicy.YEARLY);
    }

    @Test
    void updateWithoutNumberingFieldsLeavesAnIssuedConfigurationActiveAndUnchanged() {
        NumberingConfiguration config = storedConfiguration(5);

        service.update(typeId, nameOnly("Renamed"));

        assertUnchanged(config);
        verify(configurations, never()).clearCurrentPeriod(any());
    }

    @Test
    void updateWithoutNumberingFieldsNeverDeactivatesAnUnusedCounter() {
        NumberingConfiguration config = storedConfiguration(0);

        service.update(typeId, nameOnly("Renamed"));

        assertUnchanged(config);
    }

    @Test
    void aSingleNumberingFieldChangesOnlyThatValue() {
        NumberingConfiguration config = storedConfiguration(0);

        service.update(typeId, new DocumentTypeRequest(null, "Invoice", null, null, null, 4, null, null, null));

        assertThat(config.isActive()).isTrue();
        assertThat(config.getPadding()).isEqualTo(4);
        assertThat(config.getPrefix()).isEqualTo("INV");
        assertThat(config.getSuffix()).isEqualTo("-A");
        assertThat(config.getResetPolicy()).isEqualTo(ResetPolicy.YEARLY);
    }

    @Test
    void identicalSettingsOnAnIssuedSeriesAreANoOp() {
        NumberingConfiguration config = storedConfiguration(5);

        service.update(typeId, new DocumentTypeRequest(null, "Invoice", null, "INV", "-A", 6, 1L, "YEARLY", null));

        assertUnchanged(config);
        verify(configurations, never()).clearCurrentPeriod(any());
    }

    @Test
    void changingAProtectedSettingOfAnIssuedSeriesIsRefused() {
        NumberingConfiguration config = storedConfiguration(5);

        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, "OTH", null, null, null, null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, null, null, null, null, "MONTHLY", null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(config.getPrefix()).isEqualTo("INV");
    }

    @Test
    void numberingFieldsWithoutAConfigurationOrPrefixAreRejected() {
        when(configurations.findByDocumentTypeIdForUpdate(typeId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, null, null, 4, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPrefixCreatesTheConfigurationWhenTheTypeHasNone() {
        when(configurations.findByDocumentTypeIdForUpdate(typeId)).thenReturn(Optional.empty());

        service.update(typeId, new DocumentTypeRequest(null, "Invoice", null, "NEW", null, 5, null, "MONTHLY", null));

        org.mockito.ArgumentCaptor<NumberingConfiguration> saved =
                org.mockito.ArgumentCaptor.forClass(NumberingConfiguration.class);
        verify(configurations).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getPrefix()).isEqualTo("NEW");
        assertThat(saved.getValue().getPadding()).isEqualTo(5);
        assertThat(saved.getValue().getSequenceStart()).isEqualTo(1L);
        assertThat(saved.getValue().getResetPolicy()).isEqualTo(ResetPolicy.MONTHLY);
        assertThat(saved.getValue().getCurrentSequence()).isZero();
        assertThat(saved.getValue().getDocumentType()).isSameAs(type);
    }

    @Test
    void omittedDefaultTemplateIsClearedIndependentlyOfNumbering() {
        NumberingConfiguration config = storedConfiguration(5);
        type.setDefaultTemplate(new Template());

        service.update(typeId, nameOnly("Renamed"));

        assertThat(type.getDefaultTemplate()).isNull();
        assertUnchanged(config);
    }

    // ----- Review follow-up: response defaults, blank values, soft-deleted configurations -----

    private NumberingConfiguration inactiveConfiguration(long issued) {
        NumberingConfiguration config = storedConfiguration(issued);
        config.setActive(false);
        when(configurations.findByDocumentTypeIdIn(any())).thenReturn(List.of(config));
        return config;
    }

    private static void assertInactiveAndUnchanged(NumberingConfiguration config) {
        assertThat(config.isActive()).isFalse();
        assertThat(config.getPrefix()).isEqualTo("INV");
        assertThat(config.getSuffix()).isEqualTo("-A");
        assertThat(config.getPadding()).isEqualTo(6);
        assertThat(config.getSequenceStart()).isEqualTo(1L);
        assertThat(config.getResetPolicy()).isEqualTo(ResetPolicy.YEARLY);
    }

    private static DocumentTypeRequest sentBack(DocumentTypeResponse read) {
        return new DocumentTypeRequest(read.code(), read.name(), read.description(), read.numberingPrefix(),
                read.numberingSuffix(), read.numberingPadding(), read.numberingSequenceStart(), read.resetPolicy(),
                read.defaultTemplateId());
    }

    private static void assertResponseDefaults(DocumentTypeResponse response) {
        assertThat(response.numberingPrefix()).isNull();
        assertThat(response.numberingSuffix()).isNull();
        assertThat(response.numberingPadding()).isEqualTo(6);
        assertThat(response.numberingSequenceStart()).isEqualTo(1L);
        assertThat(response.resetPolicy()).isEqualTo("NEVER");
    }

    @Test
    void aTypeWithoutAConfigurationShowsTheResponseDefaults() {
        when(configurations.findByDocumentTypeIdIn(any())).thenReturn(List.of());

        assertResponseDefaults(service.findById(typeId));
    }

    @Test
    void readingATypeWithoutNumberingAndPuttingItBackUnchangedIsANoOp() {
        when(configurations.findByDocumentTypeIdForUpdate(typeId)).thenReturn(Optional.empty());
        when(configurations.findByDocumentTypeIdIn(any())).thenReturn(List.of());

        DocumentTypeResponse updated = service.update(typeId, sentBack(service.findById(typeId)));

        assertResponseDefaults(updated);
        verify(configurations, never()).save(any());
        verify(configurations, never()).saveAndFlush(any());
    }

    @Test
    void readingAnIssuedSeriesAndPuttingItBackUnchangedIsANoOp() {
        NumberingConfiguration config = storedConfiguration(5);
        when(configurations.findByDocumentTypeIdIn(any())).thenReturn(List.of(config));

        service.update(typeId, sentBack(service.findById(typeId)));

        assertUnchanged(config);
        verify(configurations, never()).saveAndFlush(any());
    }

    @Test
    void creatingATypeWithTheResponseDefaultsAndNoPrefixCreatesNoConfiguration() {
        when(mapper.toEntity(any())).thenReturn(type);
        when(configurations.findByDocumentTypeIdForUpdate(typeId)).thenReturn(Optional.empty());

        service.create(new DocumentTypeRequest("INV", "Invoice", null, null, null, 6, 1L, "NEVER", null));

        verify(configurations, never()).saveAndFlush(any());
    }

    @Test
    void aBlankPrefixWithoutAConfigurationIsTreatedAsNoNumbering() {
        when(configurations.findByDocumentTypeIdForUpdate(typeId)).thenReturn(Optional.empty());

        service.update(typeId, new DocumentTypeRequest(null, "Invoice", null, "  ", "", 6, 1L, "NEVER", null));

        verify(configurations, never()).saveAndFlush(any());
    }

    @Test
    void aBlankPrefixWithAnActiveConfigurationIsRejected() {
        NumberingConfiguration config = storedConfiguration(0);

        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, " ", null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertUnchanged(config);
    }

    @Test
    void aBlankSuffixMatchesAStoredEmptySuffixOnAnIssuedSeries() {
        NumberingConfiguration config = storedConfiguration(5);
        config.setSuffix("");

        service.update(typeId, new DocumentTypeRequest(null, "Invoice", null, "INV", " ", 6, 1L, "YEARLY", null));

        verify(configurations, never()).saveAndFlush(any());
    }

    @Test
    void aBlankSuffixRemovesTheSuffixOfAnUnissuedSeries() {
        NumberingConfiguration config = storedConfiguration(0);

        service.update(typeId, new DocumentTypeRequest(null, "Invoice", null, null, "", null, null, null, null));

        assertThat(config.getSuffix()).isNull();
        assertThat(config.getPrefix()).isEqualTo("INV");
    }

    @Test
    void aBlankSuffixCannotRemoveTheSuffixOfAnIssuedSeries() {
        NumberingConfiguration config = storedConfiguration(5);

        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, null, "", null, null, null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertUnchanged(config);
    }

    @Test
    void aSoftDeletedConfigurationIsHiddenFromTheResponse() {
        inactiveConfiguration(5);

        assertResponseDefaults(service.findById(typeId));
    }

    @Test
    void responseDefaultsSentForATypeWithASoftDeletedConfigurationAreANoOp() {
        NumberingConfiguration config = inactiveConfiguration(0);

        service.update(typeId, sentBack(service.findById(typeId)));

        assertInactiveAndUnchanged(config);
        verify(configurations, never()).save(any());
        verify(configurations, never()).saveAndFlush(any());
    }

    @Test
    void numberingChangesForATypeWithASoftDeletedConfigurationAreRefused() {
        NumberingConfiguration config = inactiveConfiguration(0);

        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, "NEW", null, null, null, null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("deactivated");
        assertThatThrownBy(() -> service.update(typeId,
                new DocumentTypeRequest(null, "Invoice", null, null, null, 4, null, null, null)))
                .isInstanceOf(IllegalStateException.class);

        assertInactiveAndUnchanged(config);
        verify(configurations, never()).save(any());
        verify(configurations, never()).saveAndFlush(any());
    }
}
