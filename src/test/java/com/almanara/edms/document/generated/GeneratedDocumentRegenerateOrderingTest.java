package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.file.service.RecordingTransactionManager;

/** Regenerate uploads with no transaction open, then saves in a short one; storage follows the outcome. */
class GeneratedDocumentRegenerateOrderingTest {

    private static final String OLD_KEY = "generated/pdf/inv/old_x.pdf";
    private static final byte[] PDF_BYTES = "%PDF-1.7 body".getBytes(StandardCharsets.US_ASCII);

    private final List<String> events = new ArrayList<>();
    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository,
            Mappers.getMapper(GeneratedDocumentMapper.class), storage, mock(AuditLogService.class),
            mock(NumberingService.class), mock(DocumentTypeRepository.class), mock(TemplateVersionRepository.class),
            mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class),
            mock(com.almanara.edms.shipment.repository.ShipmentRepository.class));

    private final UUID id = UUID.randomUUID();
    private String uploadedKey;
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() {
        service.setTransactionManager(new RecordingTransactionManager(events));
        DocumentType type = mock(DocumentType.class);
        when(type.getId()).thenReturn(UUID.randomUUID());
        when(type.getCode()).thenReturn("INV");
        TemplateVersion template = new TemplateVersion();
        template.setId(UUID.randomUUID());
        doc = new GeneratedDocument();
        doc.setId(id);
        doc.setTemplateVersion(template);
        doc.setDocumentNumber("INV-2025-001");
        doc.setDocumentType(type);
        doc.setStatus(DocumentStatus.COMPLETED);
        doc.setFileName("old.pdf");
        doc.setStorageKey(OLD_KEY);
        doc.setFileSize(5L);
        doc.setDocumentVersion("V1.0");
        when(repository.findById(id)).thenReturn(Optional.of(doc));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            events.add("upload");
            uploadedKey = inv.getArgument(3) + "/INV-2025-001_" + UUID.randomUUID() + ".pdf";
            return new FileUploadResponse("INV-2025-001.pdf", uploadedKey, null, "application/pdf", 13L, "ok");
        });
        org.mockito.Mockito.doAnswer(inv -> {
            events.add("delete:" + inv.getArgument(0));
            return null;
        }).when(storage).deleteFile(anyString());
    }

    @Test
    void theUploadRunsBetweenTwoShortTransactionsAndTheReplacedFileGoesAfterTheCommit() {
        service.regenerate(id, PDF_BYTES, "new.pdf", "application/pdf");

        assertThat(events).containsExactly("begin", "commit", "upload", "begin", "commit", "delete:" + OLD_KEY);
    }

    @Test
    void aFailedSaveAfterTheUploadDeletesTheUploadedObjectAndKeepsTheOldOne() {
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.regenerate(id, PDF_BYTES, "new.pdf", "application/pdf"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(events).containsExactly("begin", "commit", "upload", "begin", "rollback",
                "delete:" + uploadedKey);
        verify(storage, never()).deleteFile(OLD_KEY);
    }

    @Test
    void aDocumentThatChangedDuringTheUploadIsRefusedAndTheUploadedObjectDeleted() {
        // the plan read sees COMPLETED; by the time the row is saved it has moved on
        GeneratedDocument changed = new GeneratedDocument();
        changed.setId(id);
        changed.setStatus(DocumentStatus.PROCESSING);
        when(repository.findById(id)).thenAnswer(inv -> Optional.of(uploadedKey == null ? doc : changed));

        assertThatThrownBy(() -> service.regenerate(id, PDF_BYTES, "new.pdf", "application/pdf"))
                .isInstanceOf(IllegalStateException.class);

        verify(repository, never()).save(any());
        assertThat(events).containsExactly("begin", "commit", "upload", "begin", "rollback",
                "delete:" + uploadedKey);
    }
}
