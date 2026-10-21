package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mapstruct.factory.Mappers;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.generated.entity.GenerationStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.service.FileStorageService;

/** Requeue: DRAFT/FAILED -> PROCESSING for the same document, atomic and race-safe, nothing else touched. */
class GeneratedDocumentRequeueTest {

    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository,
            Mappers.getMapper(GeneratedDocumentMapper.class), storage, audit,
            mock(NumberingService.class), mock(DocumentTypeRepository.class), mock(TemplateVersionRepository.class),
            mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class),
            mock(com.almanara.edms.shipment.repository.ShipmentRepository.class));

    private final UUID id = UUID.randomUUID();
    private DocumentType type;
    private TemplateVersion template;
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() {
        type = mock(DocumentType.class);
        template = new TemplateVersion();
        template.setId(UUID.randomUUID());
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);

        doc = new GeneratedDocument();
        doc.setId(id);
        doc.setDocumentNumber("INV-1");
        doc.setDocumentType(type);
        doc.setTemplateVersion(template);
        doc.setStatus(DocumentStatus.FAILED);
        doc.setGenerationStatus(GenerationStatus.FAILED);
        doc.setGenerationError("IllegalArgumentException: old failure");
        doc.setRuntimeValues(new HashMap<>(Map.of("k", "v")));
        doc.setDocumentVersion("V1.2");
        doc.setFileName("keep.pdf");
        doc.setStorageKey("generated/pdf/inv/keep_x.pdf");
        doc.setFileSize(10L);
        when(repository.findById(id)).thenReturn(Optional.of(doc));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ------------------------------------------------------------ success

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "FAILED", "DRAFT" })
    void aFailedOrDraftDocumentMovesToProcessingAndIsAudited(DocumentStatus from) {
        doc.setStatus(from);

        GeneratedDocument saved = service.requeueForGeneration(id, "alice");

        assertThat(saved).isSameAs(doc);
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PROCESSING);
        assertThat(doc.getGenerationStatus()).isEqualTo(GenerationStatus.QUEUED);
        assertThat(doc.getGenerationError()).isNull(); // the old failure no longer applies
        assertThat(doc.getUpdatedBy()).isEqualTo("alice");
        verify(repository).saveAndFlush(doc);
        verify(audit).logAction("GeneratedDocument", id.toString(), "REQUEUE", from.name(), "PROCESSING");
    }

    // DE-07: every requeue starts the next generation attempt; a rejected one starts none
    @Test
    void eachRequeueStartsTheNextAttemptAndARejectedOneStartsNone() {
        doc.setGenerationAttempts(1);

        assertThat(service.requeueForGeneration(id, "alice").getGenerationAttempts()).isEqualTo(2);

        assertThatThrownBy(() -> service.requeueForGeneration(id, "bob")).isInstanceOf(IllegalStateException.class);
        assertThat(doc.getGenerationAttempts()).isEqualTo(2); // already PROCESSING: no new attempt

        doc.setStatus(DocumentStatus.FAILED);
        assertThat(service.requeueForGeneration(id, "alice").getGenerationAttempts()).isEqualTo(3);
    }

    @Test
    void theDocumentIdentityTemplateAndDataAreUntouched() {
        service.requeueForGeneration(id, "alice");

        assertThat(doc.getId()).isEqualTo(id);
        assertThat(doc.getDocumentNumber()).isEqualTo("INV-1");
        assertThat(doc.getDocumentType()).isSameAs(type);
        assertThat(doc.getTemplateVersion()).isSameAs(template);
        assertThat(doc.getRuntimeValues()).containsExactlyEntriesOf(Map.of("k", "v"));
        assertThat(doc.getDocumentVersion()).isEqualTo("V1.2");
        assertThat(doc.getFileName()).isEqualTo("keep.pdf");
        assertThat(doc.getStorageKey()).isEqualTo("generated/pdf/inv/keep_x.pdf");
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "FAILED", "DRAFT" })
    void aDocumentWithAnExistingFileHasNoGeneratedFileSizeAfterRequeue(DocumentStatus from) {
        doc.setStatus(from);
        assertThat(doc.getFileSize()).isEqualTo(10L); // a stored file exists before the requeue

        service.requeueForGeneration(id, "alice");

        // cleared, so the worker's existing-file shortcut cannot complete it without rendering ...
        assertThat(doc.getFileSize()).isNull();
        // ... while the stored object's name and key are kept until a successful generation replaces them
        assertThat(doc.getFileName()).isEqualTo("keep.pdf");
        assertThat(doc.getStorageKey()).isEqualTo("generated/pdf/inv/keep_x.pdf");
    }

    @Test
    void requeueNeverTouchesStorageSoThePreviousFileSurvivesUntilANewOneIsPersisted() {
        service.requeueForGeneration(id, "alice");

        org.mockito.Mockito.verifyNoInteractions(storage);
    }

    @Test
    void aRequeuedDocumentIsNotShortCircuitedByTheWorkersExistingFileCheck() {
        service.requeueForGeneration(id, "alice");

        // the consumer shortcut needs: PROCESSING && fileSize != null && generated key && object exists
        boolean shortcutPrecondition = doc.getStatus() == DocumentStatus.PROCESSING && doc.getFileSize() != null
                && GeneratedDocumentStorageKeys.isGenerated(doc.getStorageKey());
        assertThat(shortcutPrecondition).isFalse();
    }

    // ------------------------------------------------------------ invalid status

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "FAILED", "DRAFT" }, mode = EnumSource.Mode.EXCLUDE)
    void everyOtherStatusIsRejectedWithoutAnyChange(DocumentStatus status) {
        doc.setStatus(status);

        assertThatThrownBy(() -> service.requeueForGeneration(id, "alice")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(status.name());

        verify(repository, never()).saveAndFlush(any());
        verify(repository, never()).save(any());
        verify(audit, never()).logAction(any(), any(), any(), any(), any());
        assertThat(doc.getStatus()).isEqualTo(status);
        assertThat(doc.getGenerationError()).isEqualTo("IllegalArgumentException: old failure");
    }

    // ------------------------------------------------------------ duplicate / concurrent requeue

    @Test
    void aSecondRequeueAfterTheFirstIsRejectedBecauseTheDocumentIsProcessing() {
        service.requeueForGeneration(id, "alice");

        assertThatThrownBy(() -> service.requeueForGeneration(id, "bob")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PROCESSING");

        verify(repository, org.mockito.Mockito.times(1)).saveAndFlush(any());
        verify(audit, org.mockito.Mockito.times(1)).logAction(any(), any(), any(), any(), any());
    }

    @Test
    void aConcurrentRequeueLosesTheOptimisticLockAndIsRejectedWithoutAudit() {
        doThrow(new ObjectOptimisticLockingFailureException(GeneratedDocument.class, id)).when(repository)
                .saveAndFlush(any());

        // the bulk retry classifies a lost race by this cause, so the real service must keep it
        assertThatThrownBy(() -> service.requeueForGeneration(id, "bob")).isInstanceOf(IllegalStateException.class)
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already being requeued")
                .hasCauseInstanceOf(OptimisticLockingFailureException.class);

        verify(audit, never()).logAction(any(), any(), any(), any(), any());
    }

    @Test
    void aDocumentWithoutATemplateVersionIsRejectedUntouched() {
        doc.setTemplateVersion(null);

        assertThatThrownBy(() -> service.requeueForGeneration(id, "alice")).isInstanceOf(IllegalStateException.class);

        verify(repository, never()).saveAndFlush(any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }
}
