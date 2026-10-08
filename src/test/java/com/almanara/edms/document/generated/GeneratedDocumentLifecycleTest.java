package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.service.FileStorageService;

/** M1: update is DRAFT-only, the client status endpoint cannot set engine states, the worker path is unchanged. */
class GeneratedDocumentLifecycleTest {

    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final GeneratedDocumentMapper mapper = Mappers.getMapper(GeneratedDocumentMapper.class);
    private final GeneratedDocumentService service = new GeneratedDocumentService(repository, mapper,
            mock(FileStorageService.class), audit, mock(NumberingService.class), mock(DocumentTypeRepository.class),
            mock(TemplateVersionRepository.class),
            mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class),
            mock(com.almanara.edms.shipment.repository.ShipmentRepository.class));

    private final UUID id = UUID.randomUUID();
    private final UUID typeId = UUID.randomUUID();
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() {
        DocumentType type = mock(DocumentType.class);
        when(type.getId()).thenReturn(typeId);
        doc = new GeneratedDocument();
        doc.setId(id);
        doc.setDocumentNumber("INV-1");
        doc.setDocumentType(type);
        doc.setStatus(DocumentStatus.DRAFT);
        doc.setRuntimeValues(new java.util.HashMap<>(Map.of("k", "old")));
        when(repository.findById(id)).thenReturn(Optional.of(doc));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private void given(DocumentStatus status, Long fileSize) {
        doc.setStatus(status);
        doc.setFileSize(fileSize);
    }

    private GeneratedDocumentRequest request() {
        return new GeneratedDocumentRequest("HACKED-9", typeId, null, null, null, null, null, null,
                Map.of("k", "new"), null);
    }

    private void assertNotSaved(DocumentStatus status) {
        verify(repository, never()).save(any());
        verify(audit, never()).logAction(any(), any(), any(), any(), any());
        assertThat(doc.getStatus()).isEqualTo(status);
    }

    // ------------------------------------------------------------ mapper

    @Test
    void documentNumberCannotBeChangedThroughTheMapper() {
        mapper.updateEntityFromRequest(request(), doc);

        assertThat(doc.getDocumentNumber()).isEqualTo("INV-1");
        assertThat(doc.getRuntimeValues()).containsEntry("k", "new"); // other editable fields still map
    }

    // ------------------------------------------------------------ PUT: DRAFT only

    @Test
    void aDraftDocumentCanBeUpdatedButKeepsItsNumber() {
        service.update(id, request());

        assertThat(doc.getDocumentNumber()).isEqualTo("INV-1");
        assertThat(doc.getRuntimeValues()).containsEntry("k", "new");
        verify(repository).save(doc);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = "DRAFT", mode = EnumSource.Mode.EXCLUDE)
    void everyOtherStatusIsRejectedBeforeAnyMutationOrSave(DocumentStatus status) {
        given(status, 10L);

        assertThatThrownBy(() -> service.update(id, request())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(status.name());

        verify(repository, never()).save(any());
        assertThat(doc.getRuntimeValues()).containsEntry("k", "old");
        assertThat(doc.getDocumentNumber()).isEqualTo("INV-1");
    }

    // ------------------------------------------------------------ client status: engine-owned targets

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "PROCESSING", "COMPLETED", "FAILED" })
    void clientsCanNeverSetTheGenerationStates(DocumentStatus target) {
        for (DocumentStatus from : DocumentStatus.values()) {
            given(from, 10L);

            assertThatThrownBy(() -> service.changeStatus(id, target.name()))
                    .as(from + " -> " + target).isInstanceOf(InvalidStateTransitionException.class);
            assertNotSaved(from);
        }
    }

    // ------------------------------------------------------------ client status: workflow needs a generated file

    @Test
    void approvalStatesWithoutAGeneratedFileAreRejected() {
        for (Object[] c : new Object[][] { { DocumentStatus.DRAFT, "PENDING_APPROVAL" },
                { DocumentStatus.COMPLETED, "APPROVED" }, { DocumentStatus.APPROVED, "ISSUED" },
                { DocumentStatus.COMPLETED, "ISSUED" } }) {
            given((DocumentStatus) c[0], null);

            assertThatThrownBy(() -> service.changeStatus(id, (String) c[1])).as(c[0] + " -> " + c[1])
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("not been generated");
            assertNotSaved((DocumentStatus) c[0]);
        }
    }

    @Test
    void withAGeneratedFileTheExistingWorkflowStillWorks() {
        Object[][] steps = { { DocumentStatus.DRAFT, DocumentStatus.PENDING_APPROVAL },
                { DocumentStatus.PENDING_APPROVAL, DocumentStatus.APPROVED },
                { DocumentStatus.APPROVED, DocumentStatus.ISSUED },
                { DocumentStatus.COMPLETED, DocumentStatus.APPROVED },
                { DocumentStatus.COMPLETED, DocumentStatus.ISSUED },
                { DocumentStatus.ISSUED, DocumentStatus.ARCHIVED },
                { DocumentStatus.APPROVED, DocumentStatus.DRAFT },
                { DocumentStatus.PENDING_APPROVAL, DocumentStatus.DRAFT },
                { DocumentStatus.DRAFT, DocumentStatus.CANCELLED } };
        for (Object[] step : steps) {
            given((DocumentStatus) step[0], 10L);

            service.changeStatus(id, ((DocumentStatus) step[1]).name());

            assertThat(doc.getStatus()).as(step[0] + " -> " + step[1]).isEqualTo(step[1]);
        }
    }

    @Test
    void finalStatesStayImmutableForClients() {
        for (DocumentStatus from : new DocumentStatus[] { DocumentStatus.CANCELLED, DocumentStatus.ARCHIVED }) {
            given(from, 10L);
            assertThatThrownBy(() -> service.changeStatus(id, "DRAFT"))
                    .isInstanceOf(InvalidStateTransitionException.class);
            assertNotSaved(from);
        }
        given(DocumentStatus.ISSUED, 10L);
        assertThatThrownBy(() -> service.changeStatus(id, "DRAFT")).isInstanceOf(InvalidStateTransitionException.class);
        assertNotSaved(DocumentStatus.ISSUED);
    }

    // ------------------------------------------------------------ worker path unchanged

    @Test
    void theWorkerStillDrivesTheGenerationStates() {
        given(DocumentStatus.DRAFT, null);
        service.updateStatus(id, DocumentStatus.PROCESSING, "system");
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PROCESSING);

        service.updateStatus(id, DocumentStatus.COMPLETED, "system");
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.COMPLETED);

        given(DocumentStatus.PROCESSING, null);
        service.updateStatus(id, DocumentStatus.FAILED, "system");
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void theWorkerIsNotAllowedToSkipStatesEither() {
        given(DocumentStatus.DRAFT, null);

        assertThatThrownBy(() -> service.updateStatus(id, DocumentStatus.COMPLETED, "system"))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertNotSaved(DocumentStatus.DRAFT);
    }

    // ------------------------------------------------------------ FAILED lifecycle

    @Test
    void failedCanGoBackToDraftAndThenEnterGenerationAgain() {
        given(DocumentStatus.FAILED, null);

        service.changeStatus(id, "DRAFT");
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.DRAFT);

        service.updateStatus(id, DocumentStatus.PROCESSING, "system"); // the normal generation entry
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PROCESSING);
    }

    @Test
    void failedCanBeCancelled() {
        given(DocumentStatus.FAILED, null);

        service.changeStatus(id, "CANCELLED");

        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.CANCELLED);
    }

    @Test
    void everyOtherTransitionOutOfFailedIsRejected() {
        for (DocumentStatus target : new DocumentStatus[] { DocumentStatus.PENDING_APPROVAL, DocumentStatus.APPROVED,
                DocumentStatus.ISSUED, DocumentStatus.ARCHIVED }) {
            given(DocumentStatus.FAILED, 10L); // a file exists, so only the transition table can reject it

            assertThatThrownBy(() -> service.changeStatus(id, target.name())).as("FAILED -> " + target)
                    .isInstanceOf(InvalidStateTransitionException.class);
            assertNotSaved(DocumentStatus.FAILED);
        }
        for (DocumentStatus target : new DocumentStatus[] { DocumentStatus.PROCESSING, DocumentStatus.COMPLETED }) {
            given(DocumentStatus.FAILED, 10L);

            assertThatThrownBy(() -> service.updateStatus(id, target, "system")).as("worker FAILED -> " + target)
                    .isInstanceOf(InvalidStateTransitionException.class);
            assertNotSaved(DocumentStatus.FAILED);
        }
    }
}
