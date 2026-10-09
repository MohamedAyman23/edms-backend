package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mapstruct.factory.Mappers;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** H6: regenerate (upload-and-replace) status rules, local file validation and server-built names/folders. */
class GeneratedDocumentRegenerateTest {

    private static final String PDF = "application/pdf";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String XLSM = "application/vnd.ms-excel.sheet.macroEnabled.12";
    private static final String XLS = "application/vnd.ms-excel";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static final byte[] PDF_BYTES = "%PDF-1.7 body".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ZIP_BYTES = { 'P', 'K', 3, 4, 1, 2, 3 };
    private static final byte[] OLE_BYTES = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1,
            0x1A, (byte) 0xE1, 0 };

    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository,
            Mappers.getMapper(GeneratedDocumentMapper.class), storage, audit, mock(NumberingService.class),
            mock(DocumentTypeRepository.class), mock(TemplateVersionRepository.class),
            mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class),
            mock(com.almanara.edms.shipment.repository.ShipmentRepository.class));

    private final UUID id = UUID.randomUUID();
    private DocumentType type;
    private TemplateVersion template;
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() {
        type = mock(DocumentType.class);
        when(type.getId()).thenReturn(UUID.randomUUID());
        when(type.getCode()).thenReturn("INV");
        when(type.getName()).thenReturn("Invoice");
        template = new TemplateVersion();
        template.setId(UUID.randomUUID());

        doc = new GeneratedDocument();
        doc.setId(id);
        doc.setDocumentNumber("INV-2025-001");
        doc.setDocumentType(type);
        doc.setTemplateVersion(template);
        doc.setStatus(DocumentStatus.COMPLETED);
        doc.setFileName("old.pdf");
        doc.setStorageKey("generated/pdf/inv/old_x.pdf");
        doc.setFileSize(5L);
        doc.setDocumentVersion("V1.0");
        when(repository.findById(id)).thenReturn(Optional.of(doc));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // mimic R2FileStorageService.buildStorageKey: <prefix>/<name>_<uuid><ext>
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String name = inv.getArgument(1);
            int dot = name.lastIndexOf('.');
            String key = inv.getArgument(3) + "/" + name.substring(0, dot) + "_" + UUID.randomUUID()
                    + name.substring(dot);
            return new FileUploadResponse(name, key, null, inv.getArgument(2), (long) ((byte[]) inv.getArgument(0)).length,
                    "ok");
        });
    }

    private void assertNothingUploadedOrSaved() {
        verifyNoInteractions(storage);
        verify(repository, never()).save(any());
        verifyNoInteractions(audit);
    }

    // ------------------------------------------------------------ status matrix

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "DRAFT", "COMPLETED", "FAILED" })
    void draftCompletedAndFailedCanBeRegenerated(DocumentStatus status) {
        doc.setStatus(status);

        GeneratedDocumentResponse response = service.regenerate(id, PDF_BYTES, "new.pdf", PDF);

        assertThat(response.documentVersion()).isEqualTo("V1.1");
        verify(repository).save(doc);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "DRAFT", "COMPLETED", "FAILED" }, mode = EnumSource.Mode.EXCLUDE)
    void everyOtherStatusIsRejectedBeforeAnyUploadOrSave(DocumentStatus status) {
        doc.setStatus(status);

        assertThatThrownBy(() -> service.regenerate(id, PDF_BYTES, "new.pdf", PDF))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(status.name());

        assertNothingUploadedOrSaved();
        assertThat(doc.getStorageKey()).isEqualTo("generated/pdf/inv/old_x.pdf");
    }

    // ------------------------------------------------------------ rejected files

    @Test
    void extensionAndContentTypeMustMatch() {
        for (Object[] c : new Object[][] { { "a.pdf", XLSX, PDF_BYTES }, { "a.xlsx", PDF, ZIP_BYTES },
                { "a.docx", XLSX, ZIP_BYTES }, { "a.xls", XLSM, OLE_BYTES }, { "a.pdf", "application/octet-stream", PDF_BYTES },
                { "a.pdf", null, PDF_BYTES } }) {
            assertThatThrownBy(() -> service.regenerate(id, (byte[]) c[2], (String) c[0], (String) c[1]))
                    .as(c[0] + " / " + c[1]).isInstanceOf(IllegalArgumentException.class);
        }
        assertNothingUploadedOrSaved();
    }

    @Test
    void unsupportedOrMissingExtensionsAreRejected() {
        for (String name : new String[] { "a.exe", "a.html", "a.txt", "a.png", "a.doc", "a.pdf.exe", "noext", "a.", "",
                null, "x./a", "evil.p\ndf" }) {
            assertThatThrownBy(() -> service.regenerate(id, PDF_BYTES, name, PDF)).as(String.valueOf(name))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertNothingUploadedOrSaved();
    }

    @Test
    void contentMustMatchTheClaimedType() {
        byte[] htmlLike = "<html>".getBytes(StandardCharsets.US_ASCII);
        for (Object[] c : new Object[][] { { "a.pdf", PDF, htmlLike }, { "a.pdf", PDF, ZIP_BYTES },
                { "a.xlsx", XLSX, PDF_BYTES }, { "a.xlsm", XLSM, htmlLike }, { "a.docx", DOCX, OLE_BYTES },
                { "a.xls", XLS, ZIP_BYTES }, { "a.pdf", PDF, new byte[] { '%', 'P' } },
                { "a.pdf", PDF, new byte[0] }, { "a.pdf", PDF, null } }) {
            assertThatThrownBy(() -> service.regenerate(id, (byte[]) c[2], (String) c[0], (String) c[1]))
                    .as(c[0] + " " + Arrays.toString((byte[]) c[2])).isInstanceOf(IllegalArgumentException.class);
        }
        assertNothingUploadedOrSaved();
    }

    // ------------------------------------------------------------ accepted files, folders, canonical mime

    @Test
    void validFilesAreAcceptedAndStoredUnderTheFolderOfTheirFormat() {
        Object[][] cases = { { "a.pdf", PDF, PDF_BYTES, "pdf", "pdf" }, { "a.xlsx", XLSX, ZIP_BYTES, "excel", "xlsx" },
                { "A.XLSM", XLSM, ZIP_BYTES, "excel", "xlsm" }, { "a.xls", XLS, OLE_BYTES, "excel", "xls" },
                { "a.docx", DOCX, ZIP_BYTES, "word", "docx" } };
        for (Object[] c : cases) {
            doc.setStatus(DocumentStatus.COMPLETED);

            service.regenerate(id, (byte[]) c[2], (String) c[0], ((String) c[1]).toUpperCase());

            assertThat(doc.getStorageKey()).matches("generated/" + c[3] + "/inv/INV-2025-001_[0-9a-f-]{36}\\." + c[4]);
            assertThat(doc.getFileName()).isEqualTo("INV-2025-001." + c[4]);
            assertThat(GeneratedDocumentStorageKeys.isGenerated(doc.getStorageKey())).isTrue();
        }
        // the canonical mime of the format is stored, not the client's string
        assertThat(doc.getMimeType()).isEqualTo(DOCX);
    }

    // ------------------------------------------------------------ hostile names never reach fileName / storageKey

    @Test
    void hostileClientFilenamesNeverReachThePersistedNameOrKey() {
        String longName = "a".repeat(1000) + ".pdf";
        for (String name : new String[] { "../../signatures/x.pdf", "a\u0000b.pdf", "C:\\fakepath\\evil.pdf",
                "..\\..\\x.pdf", "evil\n\r.pdf", longName, "/etc/passwd.pdf", "na me.pdf" }) {
            doc.setStatus(DocumentStatus.COMPLETED);

            service.regenerate(id, PDF_BYTES, name, PDF);

            assertThat(doc.getFileName()).as(name).isEqualTo("INV-2025-001.pdf");
            assertThat(doc.getStorageKey()).as(name).matches("generated/pdf/inv/INV-2025-001_[0-9a-f-]{36}\\.pdf");
        }
    }

    @Test
    void hostileDocumentNumbersAreSanitizedAndBoundedToo() {
        doc.setDocumentNumber("../../x y\n" + "n".repeat(500));

        service.regenerate(id, PDF_BYTES, "a.pdf", PDF);

        assertThat(doc.getFileName()).matches("[A-Za-z0-9_-]{1,100}\\.pdf");
        assertThat(doc.getStorageKey()).matches("generated/pdf/inv/[A-Za-z0-9_-]+_[0-9a-f-]{36}\\.pdf");
        assertThat(doc.getFileName().length()).isLessThanOrEqualTo(255);
    }

    // ------------------------------------------------------------ preserved lifecycle

    @Test
    void typeTemplateStatusVersionAndAuditAreHandledAsBefore() {
        doc.setStatus(DocumentStatus.FAILED);

        service.regenerate(id, ZIP_BYTES, "a.docx", DOCX);

        assertThat(doc.getDocumentType()).isSameAs(type);
        assertThat(doc.getTemplateVersion()).isSameAs(template);
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED); // regenerate does not change the status
        assertThat(doc.getDocumentVersion()).isEqualTo("V1.1");
        assertThat(doc.getFileSize()).isEqualTo((long) ZIP_BYTES.length);
        verify(audit).logAction(org.mockito.ArgumentMatchers.eq("GeneratedDocument"), org.mockito.ArgumentMatchers.eq(id.toString()),
                org.mockito.ArgumentMatchers.eq("REGENERATE"), org.mockito.ArgumentMatchers.contains("Version: V1.0"),
                org.mockito.ArgumentMatchers.contains("Version: V1.1"));
    }

    @Test
    void aFailedValidationLeavesTheDocumentUntouched() {
        assertThatThrownBy(() -> service.regenerate(id, PDF_BYTES, "a.exe", PDF))
                .isInstanceOf(IllegalArgumentException.class);

        assertNothingUploadedOrSaved();
        assertThat(doc.getDocumentVersion()).isEqualTo("V1.0");
        assertThat(doc.getFileName()).isEqualTo("old.pdf");
    }

    // ------------------------------------------------------------ DE-11: the replaced file is not left behind

    private static final String OLD_KEY = "generated/pdf/inv/old_x.pdf";

    /** Regenerates inside a transaction-synchronization scope and returns what it registered for the outcome. */
    private java.util.List<TransactionSynchronization> regenerateInTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.regenerate(id, PDF_BYTES, "new.pdf", PDF);
            return TransactionSynchronizationManager.getSynchronizations();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static void commit(java.util.List<TransactionSynchronization> synchronizations) {
        synchronizations.forEach(TransactionSynchronization::afterCommit);
        synchronizations.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
    }

    private static void rollBack(java.util.List<TransactionSynchronization> synchronizations) {
        synchronizations.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
    }

    @Test
    void aCommittedRegenerateDeletesOnlyTheFileItReplacedAndOnlyAfterTheCommit() {
        java.util.List<TransactionSynchronization> outcome = regenerateInTransaction();
        String newKey = doc.getStorageKey();

        verify(storage, never()).deleteFile(anyString()); // nothing before the outcome is known

        commit(outcome);

        verify(storage).deleteFile(OLD_KEY);
        verify(storage, never()).deleteFile(newKey);
    }

    @Test
    void theRenderersFileReplacedByAnUploadIsDeletedToo() {
        doc.setStorageKey("generated/pdf/Invoice_INV-2025-001.pdf");

        commit(regenerateInTransaction());

        verify(storage).deleteFile("generated/pdf/Invoice_INV-2025-001.pdf");
    }

    @Test
    void aRolledBackRegenerateDeletesOnlyItsOwnUploadAndKeepsTheDocumentsFile() {
        java.util.List<TransactionSynchronization> outcome = regenerateInTransaction();
        String newKey = doc.getStorageKey(); // what it uploaded; the database still points at OLD_KEY

        rollBack(outcome);

        verify(storage).deleteFile(newKey);
        verify(storage, never()).deleteFile(OLD_KEY);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(strings = { "documents/pending/x.pdf", "generated/../secret.pdf",
            "templates/excel/t.xlsx", "generated/other/x.pdf", "signatures/s.png" })
    void aPreviousKeyThatIsNotAGeneratedFileIsNeverDeleted(String previousKey) {
        doc.setStorageKey(previousKey);

        commit(regenerateInTransaction());

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aCleanupThatFailsNeverFailsTheRegenerate() {
        doThrow(new RuntimeException("R2 unavailable")).when(storage).deleteFile(anyString());

        java.util.List<TransactionSynchronization> outcome = regenerateInTransaction();
        commit(outcome); // logged, not thrown
        rollBack(regenerateInTransaction());

        GeneratedDocumentResponse response = service.regenerate(id, PDF_BYTES, "new.pdf", PDF); // no transaction
        assertThat(response.documentVersion()).isEqualTo("V1.3");
    }

    @Test
    void withoutATransactionTheReplacedFileIsDeletedOnceSaved() {
        service.regenerate(id, PDF_BYTES, "new.pdf", PDF);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(repository, storage);
        order.verify(repository).save(doc);
        order.verify(storage).deleteFile(OLD_KEY);
    }

    @Test
    void aRejectedRegenerateDeletesNothing() {
        doc.setStatus(DocumentStatus.PROCESSING);

        assertThatThrownBy(() -> regenerateInTransaction()).isInstanceOf(IllegalStateException.class);

        verify(storage, never()).deleteFile(anyString());
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    }
}
