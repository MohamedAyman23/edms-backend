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

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.document.template.dto.TemplateRequest;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.mapper.TemplateMapper;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;

/** H5.1: once a template has any version, its document type and format are fixed; name changes stay allowed. */
class TemplateServiceIdentityTest {

    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final TemplateVersionRepository versions = mock(TemplateVersionRepository.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final TemplateService service = new TemplateService(templates, Mappers.getMapper(TemplateMapper.class),
            types, versions, Mappers.getMapper(TemplateVersionMapper.class));

    private final UUID templateId = UUID.randomUUID();
    private final UUID typeA = UUID.randomUUID();
    private final UUID typeB = UUID.randomUUID();
    private DocumentType docTypeA;
    private DocumentType docTypeB;
    private Template template;

    @BeforeEach
    void setUp() {
        docTypeA = mock(DocumentType.class);
        when(docTypeA.getId()).thenReturn(typeA);
        docTypeB = mock(DocumentType.class);
        when(docTypeB.getId()).thenReturn(typeB);
        when(types.findById(typeA)).thenReturn(Optional.of(docTypeA));
        when(types.findById(typeB)).thenReturn(Optional.of(docTypeB));

        template = new Template();
        template.setId(templateId);
        template.setDocumentType(docTypeA);
        template.setName("Invoice");
        template.setFormat("EXCEL");
        when(templates.findById(templateId)).thenReturn(Optional.of(template));
        when(templates.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private void givenVersions(boolean exist) {
        when(versions.existsByTemplateId(templateId)).thenReturn(exist);
    }

    private void assertUnchanged() {
        assertThat(template.getDocumentType()).isSameAs(docTypeA);
        assertThat(template.getFormat()).isEqualTo("EXCEL");
        assertThat(template.getName()).isEqualTo("Invoice");
        verify(templates, never()).save(any());
    }

    // ------------------------------------------------------------ rejected once versions exist

    @Test
    void documentTypeChangeIsRejectedWhenVersionsExist() {
        givenVersions(true);

        assertThatThrownBy(() -> service.update(templateId, new TemplateRequest(typeB, "Renamed", "EXCEL")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already has versions");

        assertUnchanged();
    }

    @Test
    void formatChangeIsRejectedWhenVersionsExist() {
        givenVersions(true);

        assertThatThrownBy(() -> service.update(templateId, new TemplateRequest(typeA, "Renamed", "WORD")))
                .isInstanceOf(IllegalStateException.class);

        assertUnchanged();
    }

    @Test
    void changingBothIsRejectedWhenVersionsExist() {
        givenVersions(true);

        assertThatThrownBy(() -> service.update(templateId, new TemplateRequest(typeB, "Renamed", "WORD")))
                .isInstanceOf(IllegalStateException.class);

        assertUnchanged();
    }

    // ------------------------------------------------------------ still allowed

    @Test
    void identityChangesAreAllowedWhileThereAreNoVersions() {
        givenVersions(false);

        service.update(templateId, new TemplateRequest(typeB, "Renamed", "WORD"));

        assertThat(template.getDocumentType()).isSameAs(docTypeB);
        assertThat(template.getFormat()).isEqualTo("WORD");
        assertThat(template.getName()).isEqualTo("Renamed");
        verify(templates).save(template);
    }

    @Test
    void nameOnlyUpdateIsAllowedEvenWithVersions() {
        givenVersions(true);

        service.update(templateId, new TemplateRequest(typeA, "Renamed", "EXCEL"));

        assertThat(template.getName()).isEqualTo("Renamed");
        assertThat(template.getDocumentType()).isSameAs(docTypeA);
        assertThat(template.getFormat()).isEqualTo("EXCEL");
        verify(templates).save(template);
        verify(versions, never()).existsByTemplateId(any());
    }

    // ------------------------------------------------------------ duplicate protection unchanged

    @Test
    void duplicateDocumentTypeAndFormatIsStillRejectedWhenThereAreNoVersions() {
        givenVersions(false);
        when(templates.existsByDocumentTypeIdAndFormat(typeB, "WORD")).thenReturn(true);

        assertThatThrownBy(() -> service.update(templateId, new TemplateRequest(typeB, "Renamed", "WORD")))
                .isInstanceOf(DuplicateResourceException.class);

        assertUnchanged();
    }

    @Test
    void duplicateCheckIsSkippedForANameOnlyUpdate() {
        givenVersions(false);
        when(templates.existsByDocumentTypeIdAndFormat(typeA, "EXCEL")).thenReturn(true); // the template itself

        service.update(templateId, new TemplateRequest(typeA, "Renamed", "EXCEL"));

        assertThat(template.getName()).isEqualTo("Renamed");
    }
}
