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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

@ExtendWith(MockitoExtension.class)
class GeneratedDocumentSyncTest {

    @Mock GeneratedDocumentRepository repository;
    @Mock GeneratedDocumentMapper mapper;
    @Mock AuditLogService auditLogService;
    @Mock DocumentDataResolver documentDataResolver;
    @InjectMocks GeneratedDocumentService service;

    private final UUID id = UUID.randomUUID();
    private GeneratedDocument doc;
    private final List<TableData> live = List.of(new TableData("shipments", List.of(Map.of("vesselName", "MSC AURORA"))));

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setDocumentNumber("INV-1");
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        lenient().when(repository.findById(id)).thenReturn(Optional.of(doc));
    }

    @Test
    void newDocumentsAreSynced() {
        assertThat(doc.isSynced()).isTrue();
        assertThat(doc.getDataSnapshot()).isNull();
    }

    @Test
    void unsyncFreezesCurrentLiveData() {
        when(documentDataResolver.resolve(doc)).thenReturn(live);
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

    // ------------------------------------------------------------ BR-003: protected states

    @ParameterizedTest
    @EnumSource(value = GeneratedDocument.DocumentStatus.class, names = { "DRAFT", "FAILED" })
    void draftAndFailedDocumentsAcceptSnapshotRuntimeValueAndUnsyncEdits(GeneratedDocument.DocumentStatus status) {
        doc.setStatus(status);
        when(repository.save(doc)).thenReturn(doc);
        when(documentDataResolver.resolve(doc)).thenReturn(live);

        service.unsync(id);
        service.updateSnapshot(id, live);
        service.updateRuntimeValues(id, Map.of("k", "v"));

        assertThat(doc.getRuntimeValues()).isEqualTo(Map.of("k", "v"));
        verify(repository, org.mockito.Mockito.times(3)).save(doc);
    }

    @ParameterizedTest
    @EnumSource(value = GeneratedDocument.DocumentStatus.class, names = { "DRAFT", "FAILED" },
            mode = EnumSource.Mode.EXCLUDE)
    void everyOtherStateRejectsSnapshotAndRuntimeValueEdits(GeneratedDocument.DocumentStatus status) {
        doc.setStatus(status);
        doc.setDataSnapshot(live);
        doc.setRuntimeValues(Map.of("k", "old"));

        doc.setSynced(false);
        assertThatThrownBy(() -> service.updateSnapshot(id, List.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.updateRuntimeValues(id, Map.of("k", "new")))
                .isInstanceOf(IllegalStateException.class);

        verify(repository, never()).save(any());
        assertThat(doc.getDataSnapshot()).isEqualTo(live);
        assertThat(doc.getRuntimeValues()).isEqualTo(Map.of("k", "old"));
    }

    /** Unsync edits nothing and the contract gives it no status rule: it keeps refusing only terminal states. */
    @ParameterizedTest
    @EnumSource(value = GeneratedDocument.DocumentStatus.class,
            names = { "ISSUED", "ARCHIVED", "CANCELLED" }, mode = EnumSource.Mode.EXCLUDE)
    void unsyncStillWorksOutsideTheTerminalStates(GeneratedDocument.DocumentStatus status) {
        doc.setStatus(status);
        when(repository.save(doc)).thenReturn(doc);
        when(documentDataResolver.resolve(doc)).thenReturn(live);

        service.unsync(id);

        assertThat(doc.isSynced()).isFalse();
        assertThat(doc.getDataSnapshot()).isEqualTo(live);
    }

    @ParameterizedTest
    @EnumSource(value = GeneratedDocument.DocumentStatus.class, names = { "ISSUED", "ARCHIVED", "CANCELLED" })
    void unsyncIsRefusedInTheTerminalStates(GeneratedDocument.DocumentStatus status) {
        doc.setStatus(status);

        assertThatThrownBy(() -> service.unsync(id)).isInstanceOf(IllegalStateException.class);

        verify(repository, never()).save(any());
        assertThat(doc.isSynced()).isTrue();
    }

    // ------------------------------------------------------------ BR-005: validation and audit

    @Test
    void anInvalidSnapshotIsRejectedBeforeAnythingIsSavedOrAudited() {
        doc.setSynced(false);
        doc.setDataSnapshot(live);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Unknown data table: nope"))
                .when(documentDataResolver).requireRegisteredTables(any());

        assertThatThrownBy(() -> service.updateSnapshot(id, List.of(new TableData("nope", List.of()))))
                .isInstanceOf(IllegalArgumentException.class);

        verify(repository, never()).save(any());
        verify(auditLogService, never()).logAction(any(String.class), any(String.class), any(String.class), any(), any());
        assertThat(doc.getDataSnapshot()).isEqualTo(live);
    }

    @Test
    void aSnapshotUpdateAuditsBeforeAndAfterWithoutCopyingTheContents() {
        doc.setSynced(false);
        doc.setDataSnapshot(live);
        List<TableData> edited = List.of(
                new TableData("shipments", List.of(Map.of("vesselName", "EDITED VESSEL"), Map.of("vesselName", "B"))),
                new TableData("containers", List.of(Map.of("sealNumber", "SEAL-123"))));
        when(repository.save(doc)).thenReturn(doc);

        service.updateSnapshot(id, edited);

        org.mockito.ArgumentCaptor<Object> before = org.mockito.ArgumentCaptor.forClass(Object.class);
        org.mockito.ArgumentCaptor<Object> after = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).logAction(org.mockito.ArgumentMatchers.eq("GeneratedDocument"),
                org.mockito.ArgumentMatchers.eq(id.toString()), org.mockito.ArgumentMatchers.eq("SNAPSHOT_UPDATE"),
                before.capture(), after.capture());
        assertThat(before.getValue().toString()).contains("shipments=1").contains("sha256");
        assertThat(after.getValue().toString()).contains("containers=1", "shipments=2").contains("sha256");
        assertThat(before.getValue()).isNotEqualTo(after.getValue());
        // no document contents in the log
        assertThat(before.getValue().toString() + after.getValue()).doesNotContain("MSC AURORA", "EDITED VESSEL",
                "SEAL-123");
    }

    @Test
    void aFirstSnapshotHasNoBeforeValue() {
        doc.setSynced(false);
        doc.setDataSnapshot(null);
        when(repository.save(doc)).thenReturn(doc);

        service.updateSnapshot(id, live);

        verify(auditLogService).logAction(org.mockito.ArgumentMatchers.eq("GeneratedDocument"),
                org.mockito.ArgumentMatchers.eq(id.toString()), org.mockito.ArgumentMatchers.eq("SNAPSHOT_UPDATE"),
                org.mockito.ArgumentMatchers.isNull(), any());
    }

    @Test
    void runtimeValueUpdatesAreAuditedWithKeysAndDigestOnly() {
        doc.setRuntimeValues(Map.of("bank", "OLD-IBAN-999"));
        when(repository.save(doc)).thenReturn(doc);

        service.updateRuntimeValues(id, Map.of("bank", "NEW-IBAN-123", "note", "x"));

        org.mockito.ArgumentCaptor<Object> before = org.mockito.ArgumentCaptor.forClass(Object.class);
        org.mockito.ArgumentCaptor<Object> after = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).logAction(org.mockito.ArgumentMatchers.eq("GeneratedDocument"),
                org.mockito.ArgumentMatchers.eq(id.toString()), org.mockito.ArgumentMatchers.eq("RUNTIME_VALUES_UPDATE"),
                before.capture(), after.capture());
        assertThat(before.getValue().toString()).contains("keys=[bank]").contains("sha256");
        assertThat(after.getValue().toString()).contains("keys=[bank, note]").contains("sha256");
        assertThat(before.getValue().toString() + after.getValue()).doesNotContain("IBAN");
    }

    @Test
    void missingRuntimeValuesAreRejectedWithoutSavingOrAuditing() {
        assertThatThrownBy(() -> service.updateRuntimeValues(id, null)).isInstanceOf(IllegalArgumentException.class);

        verify(repository, never()).save(any());
        verify(auditLogService, never()).logAction(any(String.class), any(String.class), any(String.class), any(), any());
    }
}
