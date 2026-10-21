package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.SampleDataFactory;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.file.service.FileStorageService;

import tools.jackson.databind.ObjectMapper;

/** E2E-F11: a version is published only when its template file exists in storage; nothing changes otherwise. */
class TemplateVersionPublishFileCheckTest {

    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final TemplateVersionRepository versions = mock(TemplateVersionRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final TemplateVersionService service = new TemplateVersionService(versions, templates,
            Mappers.getMapper(TemplateVersionMapper.class), mock(ObjectMapper.class), mock(DataFetcherService.class),
            mock(ExcelTemplateAnalyzer.class), mock(ExcelTemplateRenderer.class), mock(SampleDataFactory.class),
            storage, mock(WordFileTemplateRenderer.class));

    private final UUID versionId = UUID.randomUUID();
    private final String key = "templates/excel/" + UUID.randomUUID() + "/t.xlsx";
    private Template template;
    private TemplateVersion version;

    @BeforeEach
    void setUp() {
        template = new Template();
        version = new TemplateVersion();
        version.setTemplate(template);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setStorageKey(key);
        when(versions.findById(versionId)).thenReturn(Optional.of(version));
        when(versions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void aVersionWhoseFileExistsIsPublished() {
        when(storage.fileExists(key)).thenReturn(true);

        service.publish(versionId);

        assertThat(version.getStatus()).isEqualTo(TemplateVersion.Status.PUBLISHED);
        assertThat(template.getPublishedVersion()).isSameAs(version);
    }

    @Test
    void aVersionWhoseFileIsMissingIsRefusedAndStaysADraft() {
        when(storage.fileExists(key)).thenReturn(false);

        assertThatThrownBy(() -> service.publish(versionId)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("not in storage");

        assertThat(version.getStatus()).isEqualTo(TemplateVersion.Status.DRAFT);
        assertThat(template.getPublishedVersion()).isNull();
        verify(versions, never()).save(any());
        verify(templates, never()).save(any());
    }

    @Test
    void aVersionWithoutAStorageKeyIsRefusedWithoutAStorageCall() {
        version.setStorageKey(null);

        assertThatThrownBy(() -> service.publish(versionId)).isInstanceOf(ConflictException.class);

        verify(storage, never()).fileExists(any());
        assertThat(version.getStatus()).isEqualTo(TemplateVersion.Status.DRAFT);
    }
}
