package com.almanara.edms.document.generated;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;

@ExtendWith(MockitoExtension.class)
class GeneratedDocumentServiceTest {

    @Mock
    private GeneratedDocumentRepository repository;
    @Mock
    private GeneratedDocumentMapper mapper;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private GeneratedDocumentService service;

    private final UUID id = UUID.randomUUID();

    // D09: the worker's PROCESSING -> FAILED transition must be allowed and saved
    @Test
    void processingDocumentCanBeMarkedFailed() {
        givenDocumentWithStatus(DocumentStatus.PROCESSING);
        when(repository.save(any(GeneratedDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        service.updateStatus(id, DocumentStatus.FAILED, "system");

        ArgumentCaptor<GeneratedDocument> saved = ArgumentCaptor.forClass(GeneratedDocument.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void draftDocumentCannotBeMarkedFailed() {
        givenDocumentWithStatus(DocumentStatus.DRAFT);

        assertThatThrownBy(() -> service.updateStatus(id, DocumentStatus.FAILED, "system"))
                .isInstanceOf(InvalidStateTransitionException.class);
        verify(repository, never()).save(any());
    }

    private void givenDocumentWithStatus(DocumentStatus status) {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(id);
        doc.setStatus(status);
        when(repository.findById(id)).thenReturn(Optional.of(doc));
    }
}
