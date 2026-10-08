package com.almanara.edms.document.generated;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.generated.entity.GenerationStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.file.service.FileStorageService;

/** E4: markGenerationFailed moves only a PROCESSING document to FAILED, once, keeping the error. */
class GeneratedDocumentMarkFailedTest {

    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository,
            Mappers.getMapper(GeneratedDocumentMapper.class), mock(FileStorageService.class), audit,
            mock(NumberingService.class), mock(DocumentTypeRepository.class), mock(TemplateVersionRepository.class),
            mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class),
            mock(com.almanara.edms.shipment.repository.ShipmentRepository.class));
    private final UUID id = UUID.randomUUID();
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setId(id);
        doc.setStatus(DocumentStatus.PROCESSING);
        when(repository.findById(id)).thenReturn(Optional.of(doc));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void aProcessingDocumentBecomesFailedAndKeepsTheError() {
        boolean marked = service.markGenerationFailed(id, 0, "IllegalArgumentException: bad template");

        assertThat(marked).isTrue();
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(doc.getGenerationStatus()).isEqualTo(GenerationStatus.FAILED);
        assertThat(doc.getGenerationError()).isEqualTo("IllegalArgumentException: bad template");
        verify(repository).save(doc);
        verify(audit).logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE", "PROCESSING", "FAILED");
    }

    @Test
    void theStoredErrorIsBoundedToTheColumnSize() {
        service.markGenerationFailed(id, 0, "x".repeat(5000));

        assertThat(doc.getGenerationError()).hasSize(1000);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = "PROCESSING", mode = EnumSource.Mode.EXCLUDE)
    void anyOtherStatusIsLeftUntouchedSoThereIsNoDuplicateTransition(DocumentStatus status) {
        doc.setStatus(status);

        boolean marked = service.markGenerationFailed(id, 0, "boom");

        assertThat(marked).isFalse();
        assertThat(doc.getStatus()).isEqualTo(status);
        assertThat(doc.getGenerationError()).isNull();
        verify(repository, never()).save(any());
        verify(audit, never()).logAction(any(), any(), any(), any(), any());
    }

    @Test
    void callingItTwiceMarksFailedOnlyOnce() {
        assertThat(service.markGenerationFailed(id, 0, "boom")).isTrue();
        assertThat(service.markGenerationFailed(id, 0, "boom again")).isFalse();

        verify(repository, org.mockito.Mockito.times(1)).save(any());
        assertThat(doc.getGenerationError()).isEqualTo("boom");
    }

    @Test
    void aMissingDocumentIsReportedNotSwallowed() {
        UUID other = UUID.randomUUID();
        when(repository.findById(other)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markGenerationFailed(other, 0, "boom"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // DE-07: a late failure of an earlier attempt leaves the newer attempt PROCESSING, without its error
    @Test
    void aStaleAttemptLeavesTheDocumentUnchanged() {
        doc.setGenerationAttempts(2);

        assertThat(service.markGenerationFailed(id, 1, "an earlier attempt failed")).isFalse();

        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PROCESSING);
        assertThat(doc.getGenerationError()).isNull();
        verify(repository, never()).save(any());
        verify(audit, never()).logAction(any(), any(), any(), any(), any());

        assertThat(service.markGenerationFailed(id, 2, "the current attempt failed")).isTrue();
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    // DE-07: every queued generation is a new attempt, numbered for its message
    @Test
    void queueingAGenerationStartsTheNextAttempt() {
        assertThat(service.markGenerationQueued(id)).isEqualTo(1);
        assertThat(service.markGenerationQueued(id)).isEqualTo(2);
        assertThat(doc.getGenerationAttempts()).isEqualTo(2);
    }

    // DE-10: queueing a generation records it and clears an earlier error
    @Test
    void markingAGenerationQueuedRecordsItAndClearsAnEarlierError() {
        doc.setGenerationStatus(com.almanara.edms.document.generated.entity.GenerationStatus.FAILED);
        doc.setGenerationError("an earlier attempt failed");

        service.markGenerationQueued(id);

        assertThat(doc.getGenerationStatus())
                .isEqualTo(com.almanara.edms.document.generated.entity.GenerationStatus.QUEUED);
        assertThat(doc.getGenerationError()).isNull();
        org.mockito.Mockito.verify(repository).save(doc);
    }
}
