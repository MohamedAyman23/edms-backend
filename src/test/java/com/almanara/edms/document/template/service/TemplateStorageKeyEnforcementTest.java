package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.SampleDataFactory;
import com.almanara.edms.document.template.dto.CreateTemplateWithVersionRequest;
import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.mapper.TemplateMapper;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.service.FileStorageService;

import tools.jackson.databind.ObjectMapper;

/** H5: a client-supplied template storageKey is validated before persistence; stored keys are validated before reads. */
class TemplateStorageKeyEnforcementTest {

    private final UUID typeId = UUID.randomUUID();
    private final String validKey = "templates/excel/" + typeId + "/t_" + UUID.randomUUID() + ".xlsx";
    private final String[] badKeys = { "generated/pdf/Invoice_N1.pdf", "signatures/a.png",
            "templates/excel/" + typeId + "/../../secret.xlsx",
            "templates/excel/" + UUID.randomUUID() + "/other-type.xlsx", // another document type's folder
            "templates/originals/" + typeId + "/a_original.xlsx", "templates/excel/" + typeId + "/a\\b.xlsx" };

    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final TemplateVersionRepository versions = mock(TemplateVersionRepository.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final TemplateVersionMapper versionMapper = Mappers.getMapper(TemplateVersionMapper.class);
    private final TemplateService templateService = new TemplateService(templates, mock(TemplateMapper.class), types,
            versions, versionMapper);
    private final TemplateVersionService versionService = new TemplateVersionService(versions, templates,
            versionMapper, mock(ObjectMapper.class), mock(DataFetcherService.class), mock(ExcelTemplateAnalyzer.class),
            mock(ExcelTemplateRenderer.class), mock(SampleDataFactory.class), storage,
            mock(WordFileTemplateRenderer.class));

    private final UUID templateId = UUID.randomUUID();
    private DocumentType type;

    @BeforeEach
    void setUp() {
        type = mock(DocumentType.class);
        when(type.getId()).thenReturn(typeId);
        when(type.getCode()).thenReturn("INV");
        when(types.findById(typeId)).thenReturn(Optional.of(type));
        Template template = new Template();
        template.setDocumentType(type);
        when(templates.findById(templateId)).thenReturn(Optional.of(template));
        when(templates.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(versions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private CreateTemplateWithVersionRequest withVersion(String key) {
        return new CreateTemplateWithVersionRequest(typeId, "Tpl", "EXCEL", TemplateVersion.SourceType.UPLOADED_EXCEL,
                null, key);
    }

    private TemplateVersionRequest draft(TemplateVersion.SourceType sourceType, String key) {
        return new TemplateVersionRequest(sourceType, null, key);
    }

    // ------------------------------------------------------------ TemplateService.createWithVersion

    @Test
    void createWithVersionAcceptsAServerGeneratedKey() {
        templateService.createWithVersion(withVersion(validKey));

        verify(templates).save(any());
        verify(versions).save(any());
    }

    @Test
    void createWithVersionRejectsBadKeysBeforeAnythingIsPersisted() {
        for (String key : badKeys) {
            assertThatThrownBy(() -> templateService.createWithVersion(withVersion(key))).as(key)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        verify(templates, never()).save(any());
        verify(versions, never()).save(any());
    }

    // ------------------------------------------------------------ TemplateVersionService.createDraft

    @Test
    void createDraftAcceptsAServerGeneratedKeyAndStoresItUnchanged() {
        var response = versionService.createDraft(templateId,
                draft(TemplateVersion.SourceType.UPLOADED_EXCEL, validKey));

        assertThat(response.storageKey()).isEqualTo(validKey);
        verify(versions).save(any());
    }

    @Test
    void createDraftRejectsBadKeysWithoutPersisting() {
        for (String key : badKeys) {
            assertThatThrownBy(() -> versionService.createDraft(templateId,
                    draft(TemplateVersion.SourceType.UPLOADED_EXCEL, key))).as(key)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        verify(versions, never()).save(any());
    }

    // ------------------------------------------------------------ read side

    @Test
    void previewRejectsAnInvalidStoredKeyWithoutTouchingStorage() {
        for (TemplateVersion.SourceType sourceType : new TemplateVersion.SourceType[] {
                TemplateVersion.SourceType.UPLOADED_EXCEL, TemplateVersion.SourceType.UPLOADED_WORD }) {
            TemplateVersion version = new TemplateVersion();
            version.setSourceType(sourceType);
            version.setStorageKey("generated/pdf/Invoice_N1.pdf");
            UUID versionId = UUID.randomUUID();
            when(versions.findById(versionId)).thenReturn(Optional.of(version));

            assertThatThrownBy(() -> versionService.previewVersion(versionId))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        verifyNoInteractions(storage);
    }
}
