package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.file.service.FileStorageService;

/** Spec 011 T030.1: the unpublished-format failure of the shared {@code create} is typed and otherwise unchanged. */
class GeneratedDocumentCreateReadinessTest {

    private final DocumentTypeRepository documentTypes = mock(DocumentTypeRepository.class);
    private final TemplateVersionRepository templateVersions = mock(TemplateVersionRepository.class);
    private final NumberingService numbering = mock(NumberingService.class);

    private final GeneratedDocumentService service = new GeneratedDocumentService(
            mock(GeneratedDocumentRepository.class), mock(GeneratedDocumentMapper.class),
            mock(FileStorageService.class), mock(AuditLogService.class), numbering, documentTypes, templateVersions,
            mock(DocumentDataResolver.class), mock(ShipmentRepository.class));

    @Test
    void unpublishedFormatThrowsNoPublishedTemplateExceptionWithTheSameMessageAndAllocatesNoNumber() {
        UUID typeId = UUID.randomUUID();
        DocumentType type = new DocumentType();
        type.setId(typeId);
        type.setCode("INV");
        when(documentTypes.findById(typeId)).thenReturn(Optional.of(type));
        when(templateVersions.findLatestPublishedVersionByDocumentTypeAndFormat(eq(typeId), anyString()))
                .thenReturn(Optional.empty());

        GeneratedDocumentRequest request = new GeneratedDocumentRequest(null, typeId, null, null, null, null, null,
                "pdf", null, null);

        assertThatThrownBy(() -> service.create(request))
                .isExactlyInstanceOf(NoPublishedTemplateException.class)
                .isInstanceOf(ConflictException.class)
                .hasMessage("No published template found for format: PDF. Please publish a template first.");
        verify(numbering, never()).generateNextNumber(any());
    }
}
