package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;

@ExtendWith(MockitoExtension.class)
class GeneratedDocumentSyncTest {

    @Mock GeneratedDocumentRepository repository;
    @Mock GeneratedDocumentMapper mapper;
    @Mock AuditLogService auditLogService;
    @Mock DocumentSelectionRepository documentSelectionRepository;
    @Mock DataFetcherService dataFetcherService;
    @InjectMocks GeneratedDocumentService service;

    private final UUID id = UUID.randomUUID();
    private GeneratedDocument doc;
    private final List<DocumentSelection> selections = List.of(new DocumentSelection());
    private final List<TableData> live = List.of(new TableData("shipments", List.of(Map.of("vesselName", "MSC AURORA"))));

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setDocumentNumber("INV-1");
        doc.setStatus(GeneratedDocument.DocumentStatus.COMPLETED);
        lenient().when(repository.findById(id)).thenReturn(Optional.of(doc));
    }

    @Test
    void newDocumentsAreSynced() {
        assertThat(doc.isSynced()).isTrue();
        assertThat(doc.getDataSnapshot()).isNull();
    }

    @Test
    void unsyncFreezesCurrentLiveData() {
        when(documentSelectionRepository.findByGeneratedDocumentId(id)).thenReturn(selections);
        when(dataFetcherService.fetchTables(selections)).thenReturn(live);
        when(repository.save(doc)).thenReturn(doc);

        service.unsync(id);

        assertThat(doc.isSynced()).isFalse();
        assertThat(doc.getDataSnapshot()).isEqualTo(live);
    }

    @Test
    void unsyncTwiceIsRejectedAndKeepsSnapshot() {
        doc.setSynced(false);
        doc.setDataSnapshot(live);

        assertThatThrownBy(() -> service.unsync(id)).isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
        assertThat(doc.getDataSnapshot()).isEqualTo(live);
    }

    @Test
    void unsyncRejectedForIssuedDocuments() {
        doc.setStatus(GeneratedDocument.DocumentStatus.ISSUED);
        assertThatThrownBy(() -> service.unsync(id)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void snapshotCanOnlyBeEditedAfterUnsync() {
        assertThatThrownBy(() -> service.updateSnapshot(id, live)).isInstanceOf(IllegalStateException.class);

        doc.setSynced(false);
        List<TableData> edited = List.of(new TableData("shipments", List.of(Map.of("vesselName", "EDITED"))));
        when(repository.save(doc)).thenReturn(doc);
        service.updateSnapshot(id, edited);

        assertThat(doc.getDataSnapshot()).isEqualTo(edited);
    }
}
