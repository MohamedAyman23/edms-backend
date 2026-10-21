package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * Spec 011 T026: the two snapshot methods the bulk path needs on {@link GeneratedDocumentService}.
 * {@code freezeWithSnapshot} stores a supplied snapshot on a just-created DRAFT document and marks it unsynced and
 * bulk-generated ({@code UNSYNC} audit); {@code replaceBulkSnapshot} replaces the snapshot of a FAILED, unsynced,
 * bulk-generated document ({@code SNAPSHOT_UPDATE} audit). Neither re-resolves data: {@code resolve()} is never
 * called. {@code replaceBulkSnapshot} still validates the supplied tables with the resolver's
 * {@code requireRegisteredTables}, exactly as {@code updateSnapshot} does; that check reads no records.
 *
 * <p>The methods do not exist until T027, so they are looked up by reflection: the class compiles now and the tests
 * fail with a message naming the missing method.
 */
@ExtendWith(MockitoExtension.class)
class GeneratedDocumentBulkSnapshotTest {

    @Mock GeneratedDocumentRepository repository;
    @Mock GeneratedDocumentMapper mapper;
    @Mock AuditLogService auditLogService;
    @Mock DocumentDataResolver documentDataResolver;
    @InjectMocks GeneratedDocumentService service;

    private final UUID id = UUID.randomUUID();
    private GeneratedDocument doc;
    private final List<TableData> snapshot = List.of(
            new TableData("shipments", List.of(Map.of("vesselName", "MSC AURORA"))));

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setDocumentNumber("INV-1");
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        lenient().when(repository.findById(id)).thenReturn(Optional.of(doc));
        lenient().when(repository.save(doc)).thenReturn(doc);
    }

    // ---------- the approved signatures ----------

    @Test
    void bothMethodsArePublicWithTheApprovedSignature() {
        assertThat(Modifier.isPublic(find("freezeWithSnapshot").getModifiers())).isTrue();
        assertThat(Modifier.isPublic(find("replaceBulkSnapshot").getModifiers())).isTrue();
    }

    // ---------- freezeWithSnapshot ----------

    @Test
    void freezeStoresTheSnapshotMarksTheDocumentUnsyncedAndBulkGeneratedAndAuditsUnsync() {
        call("freezeWithSnapshot", snapshot);

        assertThat(doc.getDataSnapshot()).isEqualTo(snapshot);
        assertThat(doc.isSynced()).isFalse();
        assertThat(doc.isBulkGenerated()).isTrue();
        assertThat(doc.getStatus()).isEqualTo(GeneratedDocument.DocumentStatus.DRAFT);
        verify(repository).save(doc);
        verify(auditLogService).logAction("GeneratedDocument", id.toString(), "UNSYNC", "synced=true",
                "synced=false");
        verify(documentDataResolver, never()).resolve(any());
    }

    @ParameterizedTest
    @EnumSource(value = GeneratedDocument.DocumentStatus.class, names = "DRAFT", mode = EnumSource.Mode.EXCLUDE)
    void freezeRejectsADocumentThatIsNotADraft(GeneratedDocument.DocumentStatus status) {
        doc.setStatus(status);

        assertRejected("freezeWithSnapshot", snapshot, ConflictException.class);

        assertUntouched(null, true, false);
    }

    @Test
    void freezeRejectsADocumentThatIsAlreadyUnsynced() {
        doc.setSynced(false);

        assertRejected("freezeWithSnapshot", snapshot, ConflictException.class);

        assertUntouched(null, false, false);
    }

    // ---------- replaceBulkSnapshot ----------

    @Test
    void replaceSwapsTheSnapshotAndAuditsBeforeAndAfterWithoutCopyingContents() {
        failedBulkDocument();
        List<TableData> replacement = List.of(
                new TableData("shipments", List.of(Map.of("vesselName", "EDITED VESSEL"), Map.of("vesselName", "B"))),
                new TableData("containers", List.of(Map.of("sealNumber", "SEAL-123"))));

        call("replaceBulkSnapshot", replacement);

        assertThat(doc.getDataSnapshot()).isEqualTo(replacement);
        assertThat(doc.isSynced()).isFalse();
        assertThat(doc.isBulkGenerated()).isTrue();
        assertThat(doc.getStatus()).isEqualTo(GeneratedDocument.DocumentStatus.FAILED);
        verify(repository).save(doc);
        verify(documentDataResolver, never()).resolve(any());

        ArgumentCaptor<Object> before = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> after = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).logAction(eq("GeneratedDocument"), eq(id.toString()), eq("SNAPSHOT_UPDATE"),
                before.capture(), after.capture());
        assertThat(before.getValue().toString()).contains("shipments=1").contains("sha256");
        assertThat(after.getValue().toString()).contains("containers=1", "shipments=2").contains("sha256");
        assertThat(before.getValue()).isNotEqualTo(after.getValue());
        assertThat(before.getValue().toString() + after.getValue()).doesNotContain("MSC AURORA", "EDITED VESSEL",
                "SEAL-123");
    }

    @Test
    void replaceValidatesTheSuppliedTablesLikeUpdateSnapshot() {
        failedBulkDocument();
        List<TableData> bad = List.of(new TableData("not_a_table", List.of()));
        doThrow(new IllegalArgumentException("Unknown table")).when(documentDataResolver).requireRegisteredTables(bad);

        assertRejected("replaceBulkSnapshot", bad, IllegalArgumentException.class);

        verify(repository, never()).save(any());
        verify(auditLogService, never()).logAction(any(String.class), any(String.class), any(String.class), any(),
                any());
        assertThat(doc.getDataSnapshot()).isEqualTo(snapshot);
        verify(documentDataResolver, never()).resolve(any());
    }

    @ParameterizedTest
    @EnumSource(value = GeneratedDocument.DocumentStatus.class, names = "FAILED", mode = EnumSource.Mode.EXCLUDE)
    void replaceRejectsAStatusOtherThanFailed(GeneratedDocument.DocumentStatus status) {
        failedBulkDocument();
        doc.setStatus(status);

        assertRejected("replaceBulkSnapshot", List.of(), ConflictException.class);

        assertUntouched(snapshot, false, true);
    }

    @Test
    void replaceRejectsASyncedDocument() {
        failedBulkDocument();
        doc.setSynced(true);

        assertRejected("replaceBulkSnapshot", List.of(), ConflictException.class);

        assertUntouched(snapshot, true, true);
    }

    @Test
    void replaceRejectsADocumentThatIsNotBulkGenerated() {
        failedBulkDocument();
        doc.setBulkGenerated(false);

        assertRejected("replaceBulkSnapshot", List.of(), ConflictException.class);

        assertUntouched(snapshot, false, false);
    }

    // ---------- unsync() is unchanged ----------

    @Test
    void unsyncStillResolvesLiveDataAndDoesNotMarkTheDocumentBulkGenerated() {
        when(documentDataResolver.resolve(doc)).thenReturn(snapshot);

        service.unsync(id);

        assertThat(doc.getDataSnapshot()).isEqualTo(snapshot);
        assertThat(doc.isSynced()).isFalse();
        assertThat(doc.isBulkGenerated()).isFalse();
        verify(documentDataResolver).resolve(doc);
        verify(auditLogService).logAction(eq("GeneratedDocument"), eq(id.toString()), eq("UNSYNC"),
                eq("synced=true"), eq("synced=false"));
    }

    // ---------- helpers ----------

    private void failedBulkDocument() {
        doc.setStatus(GeneratedDocument.DocumentStatus.FAILED);
        doc.setSynced(false);
        doc.setBulkGenerated(true);
        doc.setDataSnapshot(snapshot);
    }

    /** A rejected call changes nothing: no save, no audit, the same snapshot and flags. */
    private void assertUntouched(List<TableData> expectedSnapshot, boolean expectedSynced, boolean expectedBulk) {
        verify(repository, never()).save(any());
        verify(auditLogService, never()).logAction(any(String.class), any(String.class), any(String.class), any(),
                any());
        verify(documentDataResolver, never()).resolve(any());
        assertThat(doc.getDataSnapshot()).isEqualTo(expectedSnapshot);
        assertThat(doc.isSynced()).isEqualTo(expectedSynced);
        assertThat(doc.isBulkGenerated()).isEqualTo(expectedBulk);
    }

    /** Looks the method up first, so a missing method fails by name instead of as a wrong exception type. */
    private void assertRejected(String name, List<TableData> tables, Class<? extends Throwable> type) {
        find(name);
        assertThatThrownBy(() -> call(name, tables)).isInstanceOf(type);
    }

    private static Method find(String name) {
        try {
            return GeneratedDocumentService.class.getMethod(name, UUID.class, List.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError("GeneratedDocumentService." + name + "(UUID, List) does not exist yet (T027)",
                    e);
        }
    }

    /** Invokes the method and rethrows what it throws, so the assertions see the real exception. */
    private void call(String name, List<TableData> tables) {
        try {
            find(name).invoke(service, id, tables);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new AssertionError(e.getCause());
        }
    }
}
