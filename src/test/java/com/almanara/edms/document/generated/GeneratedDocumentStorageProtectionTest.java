package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** C2: client-supplied file metadata must never reach storage reads. */
class GeneratedDocumentStorageProtectionTest {

    private final GeneratedDocumentMapper mapper = Mappers.getMapper(GeneratedDocumentMapper.class);
    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final TemplateVersionRepository templates = mock(TemplateVersionRepository.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository, mapper, storage,
            mock(AuditLogService.class), mock(NumberingService.class), types, templates);

    private final UUID typeId = UUID.randomUUID();
    private DocumentType type;

    @BeforeEach
    void setUp() {
        type = mock(DocumentType.class);
        when(type.getId()).thenReturn(typeId);
        when(type.getCode()).thenReturn("INV");
        when(type.getName()).thenReturn("Invoice");
    }

    private GeneratedDocumentRequest hostileRequest() {
        return new GeneratedDocumentRequest("DOC-1", typeId, null, "evil.pdf", "templates/originals/secret.xlsx",
                999L, "text/evil", "PDF", Map.of());
    }

    // ---------- mapper ----------

    @Test
    void mapperToEntityIgnoresClientFileFields() {
        GeneratedDocument entity = mapper.toEntity(hostileRequest());

        assertThat(entity.getFileName()).isNull();
        assertThat(entity.getStorageKey()).isNull();
        assertThat(entity.getFileSize()).isNull();
        assertThat(entity.getMimeType()).isNull();
    }

    @Test
    void mapperUpdateKeepsExistingFileFields() {
        GeneratedDocument entity = existing();

        mapper.updateEntityFromRequest(hostileRequest(), entity);

        assertServerFileFields(entity);
    }

    // ---------- service ----------

    @Test
    void createKeepsServerDefaultsForHostileMetadata() {
        TemplateVersion template = mock(TemplateVersion.class);
        when(template.getId()).thenReturn(UUID.randomUUID());
        when(types.findById(typeId)).thenReturn(Optional.of(type));
        when(templates.findLatestPublishedVersionByDocumentTypeAndFormat(typeId, "PDF"))
                .thenReturn(Optional.of(template));
        when(repository.save(any(GeneratedDocument.class))).thenAnswer(inv -> {
            GeneratedDocument d = inv.getArgument(0);
            d.setId(UUID.randomUUID());
            return d;
        });
        when(repository.findById(any(UUID.class))).thenAnswer(inv -> {
            GeneratedDocument d = new GeneratedDocument();
            d.setTemplateVersion(template);
            return Optional.of(d);
        });

        GeneratedDocumentResponse response = service.create(hostileRequest());

        assertThat(response.storageKey()).isEqualTo("documents/pending/DOC-1.pdf");
        assertThat(response.fileName()).isEqualTo("DOC-1.pdf");
        assertThat(response.fileSize()).isNull();
        assertThat(response.mimeType()).isNull();
    }

    @Test
    void updateCannotReplaceStorageMetadata() {
        GeneratedDocument entity = existing();
        when(repository.findById(entity.getId())).thenReturn(Optional.of(entity));
        when(repository.save(any(GeneratedDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        service.update(entity.getId(), hostileRequest());

        assertServerFileFields(entity);
    }

    // ---------- controller download / presign ----------

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "templates/originals/secret.xlsx", "documents/pending/DOC-1.pdf",
            "generated/", "generated/other/x.pdf", "generated/pdf/", "generated/pdf/../../secret",
            "generated/pdf/a\\b.pdf", "generated//pdf/x.pdf", "/generated/pdf/x.pdf", "generated/pdf" })
    void downloadAndPresignRejectInvalidKeysWithoutStorageCalls(String key) {
        GeneratedDocumentController controller = controllerFor(key);
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> controller.download(id)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.getPresignedUrl(id, 300)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void downloadAndPresignStillWorkForGeneratedKey() {
        String key = "generated/pdf/Invoice_INV-1.pdf";
        GeneratedDocumentController controller = controllerFor(key);
        when(storage.downloadFile(key)).thenReturn(new FileDownloadResponse(new byte[] { 1, 2, 3 }, "a.pdf",
                "application/pdf", 3L));
        when(storage.generatePresignedUrl(anyString(), any(Duration.class))).thenReturn("https://signed");

        assertThat(controller.download(UUID.randomUUID()).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(controller.getPresignedUrl(UUID.randomUUID(), 300).getBody()).isEqualTo("https://signed");
    }

    @Test
    void keyHelperAcceptsEngineAndRegenerateShapes() {
        assertThat(GeneratedDocumentStorageKeys.isGenerated("generated/word/Invoice_INV-1.docx")).isTrue();
        assertThat(GeneratedDocumentStorageKeys.isGenerated("generated/excel/inv/file_1234.xlsx")).isTrue();
    }

    private GeneratedDocumentController controllerFor(String key) {
        GeneratedDocumentService docs = mock(GeneratedDocumentService.class);
        when(docs.findById(any(UUID.class))).thenReturn(new GeneratedDocumentResponse(UUID.randomUUID(), "DOC-1",
                typeId, "INV", "Invoice", UUID.randomUUID(), "COMPLETED", "a.pdf", key, 10L, "application/pdf",
                "V1.0", true, null, null, null, null));
        return new GeneratedDocumentController(docs, storage);
    }

    private GeneratedDocument existing() {
        GeneratedDocument entity = new GeneratedDocument();
        entity.setId(UUID.randomUUID());
        entity.setDocumentType(type);
        entity.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        entity.setFileName("server.pdf");
        entity.setStorageKey("generated/pdf/server.pdf");
        entity.setFileSize(10L);
        entity.setMimeType("application/pdf");
        return entity;
    }

    private void assertServerFileFields(GeneratedDocument entity) {
        assertThat(entity.getFileName()).isEqualTo("server.pdf");
        assertThat(entity.getStorageKey()).isEqualTo("generated/pdf/server.pdf");
        assertThat(entity.getFileSize()).isEqualTo(10L);
        assertThat(entity.getMimeType()).isEqualTo("application/pdf");
    }
}
