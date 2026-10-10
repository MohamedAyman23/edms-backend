package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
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
            mock(AuditLogService.class), mock(NumberingService.class), types, templates,
            mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class),
            mock(com.almanara.edms.shipment.repository.ShipmentRepository.class));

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
                999L, "text/evil", "PDF", Map.of(), null);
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
                typeId, "INV", "Invoice", UUID.randomUUID(), null, null, "COMPLETED", "a.pdf", key, 10L,
                "application/pdf", "V1.0", true, null, true, null, null, null, null));
        lastDocs = docs;
        return new GeneratedDocumentController(docs, storage, new DocumentDataAccess(new DataFetcherService(), selections, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));
    }

    // ------------------------------------------------------------ DE-01: the file's selected data

    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private GeneratedDocumentService lastDocs;

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void downloadPresignAndRegenerateOfDataTheCallerCannotReadAre403WithoutStorageCalls() throws Exception {
        GeneratedDocumentController controller = controllerFor("generated/pdf/Payslip_PS-1.pdf");
        UUID id = UUID.randomUUID();
        givenEmployeeSelection(id);
        loginWith("DOCUMENT_DOWNLOAD", "DOCUMENT_GENERATE"); // no EMPLOYEE_READ

        assertThatThrownBy(() -> controller.download(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.getPresignedUrl(id, 300)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.regenerate(id, pdfUpload())).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(storage);
        verify(lastDocs, never()).regenerate(any(), any(), any(), any());
    }

    @Test
    void downloadPresignAndRegenerateOfDataTheCallerCanReadWork() throws Exception {
        String key = "generated/pdf/Payslip_PS-1.pdf";
        GeneratedDocumentController controller = controllerFor(key);
        UUID id = UUID.randomUUID();
        givenEmployeeSelection(id);
        loginWith("DOCUMENT_DOWNLOAD", "DOCUMENT_GENERATE", "EMPLOYEE_READ");
        when(storage.downloadFile(key)).thenReturn(new FileDownloadResponse(new byte[] { 1 }, "a.pdf",
                "application/pdf", 1L));
        when(storage.generatePresignedUrl(anyString(), any(Duration.class))).thenReturn("https://signed");

        assertThat(controller.download(id).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(controller.getPresignedUrl(id, 300).getBody()).isEqualTo("https://signed");
        controller.regenerate(id, pdfUpload());

        verify(lastDocs).regenerate(eq(id), any(), any(), any());
    }

    private void givenEmployeeSelection(UUID documentId) {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("employees");
        selection.setFieldNames(java.util.List.of("firstName"));
        when(selections.findByGeneratedDocumentId(documentId)).thenReturn(java.util.List.of(selection));
    }

    private static MockMultipartFile pdfUpload() {
        return new MockMultipartFile("file", "a.pdf", "application/pdf", "%PDF-1.4".getBytes());
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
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

    // ------------------------------------------------------------ DE-14: bounded presigned-URL lifetime

    private static final String KEY = "generated/pdf/Invoice_INV-1.pdf";

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = { 0, -1, 3601, Long.MAX_VALUE })
    void anExpiryOutsideOneSecondToTheMaximumIsRejectedBeforeAnyLookupOrStorageCall(long expirySeconds) {
        GeneratedDocumentController controller = controllerFor(KEY);

        assertThatThrownBy(() -> controller.getPresignedUrl(UUID.randomUUID(), expirySeconds))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("expirySeconds must be between 1 and 3600");

        verify(lastDocs, never()).findById(any());
        verifyNoInteractions(storage, selections);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = { 1, 300, 3600 })
    void anExpiryWithinTheRangeIsPresignedForExactlyThatLong(long expirySeconds) {
        GeneratedDocumentController controller = controllerFor(KEY);
        when(storage.generatePresignedUrl(anyString(), any(Duration.class))).thenReturn("https://signed");

        assertThat(controller.getPresignedUrl(UUID.randomUUID(), expirySeconds).getBody()).isEqualTo("https://signed");

        verify(storage).generatePresignedUrl(KEY, Duration.ofSeconds(expirySeconds));
    }

    @Test
    void theMaximumIsConfigurable() {
        GeneratedDocumentController controller = controllerFor(KEY);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "maxPresignedUrlSeconds", 600L);
        when(storage.generatePresignedUrl(anyString(), any(Duration.class))).thenReturn("https://signed");

        assertThat(controller.getPresignedUrl(UUID.randomUUID(), 600).getBody()).isEqualTo("https://signed");
        assertThatThrownBy(() -> controller.getPresignedUrl(UUID.randomUUID(), 601))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("expirySeconds must be between 1 and 600");

        verify(storage).generatePresignedUrl(KEY, Duration.ofSeconds(600)); // only the valid request was presigned
    }
}
