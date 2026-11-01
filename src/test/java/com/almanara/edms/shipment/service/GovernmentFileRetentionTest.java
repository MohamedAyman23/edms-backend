package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.entity.GovernmentFile;
import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup.Reason;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.mapper.GovernmentFileMapper;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/**
 * The owner removed the mandatory Government File retention period (2026-10-31): a soft-deleted file can be purged
 * at once, by an authorized caller, however recently it was uploaded, and no retention setting exists any more. Also
 * the GF-01 name rules, without a database (GovernmentFileLifecycleIT has the flows).
 */
class GovernmentFileRetentionTest {

    private final GovernmentFileRepository repository = mock(GovernmentFileRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GovernmentFileStorageCleanupService cleanups = mock(GovernmentFileStorageCleanupService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final GovernmentFileStorageCleanupWorker worker = mock(GovernmentFileStorageCleanupWorker.class);
    private final GovernmentFileService service = new GovernmentFileService(repository,
            mock(GovernmentFileMapper.class), mock(ShipmentRepository.class), storage, cleanups, worker, audit,
            mock(PlatformTransactionManager.class));

    @BeforeEach
    void startSynchronization() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clearSynchronization() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void aJustUploadedSoftDeletedFileIsPurgedWithoutARetentionGate() {
        Shipment shipment = new Shipment();
        shipment.setId(UUID.randomUUID());
        GovernmentFile file = new GovernmentFile();
        file.setId(UUID.randomUUID());
        file.setActive(false);
        file.setStorageKey("shipments/gov-files/x/pdf/k");
        file.setShipment(shipment);
        file.setCreatedAt(Instant.now());
        when(repository.findByIdForUpdate(file.getId())).thenReturn(Optional.of(file));
        when(repository.findById(file.getId())).thenReturn(Optional.of(file));
        UUID cleanupId = UUID.randomUUID();
        when(cleanups.record(file.getStorageKey(), file.getId(), shipment.getId(), Reason.GOVERNMENT_FILE_PURGE))
                .thenReturn(cleanupId);

        service.purge(shipment.getId(), file.getId());

        verify(repository).delete(file);
        verify(worker).dispatchAfterCommit(List.of(cleanupId));
        // nothing is deleted from the store inside the transaction
        verify(storage, never()).deleteFile(any());
        verify(audit).logAction(eq("GovernmentFile"), eq(file.getId().toString()), eq("PURGE"), isNull(), anyMap());
    }

    /**
     * L7: the id-only purge inherited from AbstractCrudService takes exactly the shipment-scoped path: the row lock,
     * the durable cleanup record, the after-commit hand-over and the purge audit. It never reads the row unlocked.
     */
    @Test
    void theIdOnlyPurgeLocksRecordsDispatchesAndAudits() {
        GovernmentFile file = softDeleted();
        UUID cleanupId = UUID.randomUUID();
        when(cleanups.record(file.getStorageKey(), file.getId(), file.getShipment().getId(),
                Reason.GOVERNMENT_FILE_PURGE)).thenReturn(cleanupId);

        service.purge(file.getId());

        verify(repository).findByIdForUpdate(file.getId());
        verify(repository, never()).findDeletedById(any());
        verify(repository).delete(file);
        verify(worker).dispatchAfterCommit(List.of(cleanupId));
        verify(storage, never()).deleteFile(any());
        verify(audit).logAction(eq("GovernmentFile"), eq(file.getId().toString()), eq("PURGE"), isNull(), anyMap());
    }

    /** An active file, or none, is refused by the id-only purge too; nothing is recorded. */
    @Test
    void theIdOnlyPurgeRefusesAnActiveFile() {
        GovernmentFile file = softDeleted();
        file.setActive(true);

        assertThatThrownBy(() -> service.purge(file.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.purge(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
        verify(cleanups, never()).record(any(), any(), any(), any());
        verify(repository, never()).delete(any(GovernmentFile.class));
    }

    private GovernmentFile softDeleted() {
        Shipment shipment = new Shipment();
        shipment.setId(UUID.randomUUID());
        GovernmentFile file = new GovernmentFile();
        file.setId(UUID.randomUUID());
        file.setActive(false);
        file.setStorageKey("shipments/gov-files/x/pdf/k");
        file.setShipment(shipment);
        when(repository.findByIdForUpdate(file.getId())).thenReturn(Optional.of(file));
        when(repository.findById(file.getId())).thenReturn(Optional.of(file));
        return file;
    }

    /** No retention parameter or field is left on the service. */
    @Test
    void theServiceHasNoRetentionSetting() {
        for (Constructor<?> constructor : GovernmentFileService.class.getConstructors()) {
            assertThat(Arrays.stream(constructor.getParameterTypes()).map(Class::getSimpleName))
                    .doesNotContain("String", "Period");
        }
        assertThat(Arrays.stream(GovernmentFileService.class.getDeclaredFields()).map(f -> f.getName().toLowerCase()))
                .noneMatch(name -> name.contains("retention"));
    }

    @Test
    void fileNameRules() {
        assertThat(GovernmentFileService.validFileName("  Invoice 2026 (final).pdf ")).isEqualTo(
                "Invoice 2026 (final).pdf");
        assertThat(GovernmentFileService.validFileName("شهادة المنشأ.pdf")).isEqualTo("شهادة المنشأ.pdf");
        assertThat(GovernmentFileService.validFileName("x".repeat(255))).hasSize(255);
        for (String bad : new String[] { null, "", "   ", ".", "..", "x".repeat(256), "a/b", "a\\b", "a<b", "a>b",
                "a:b", "a\"b", "a|b", "a?b", "a*b", "a\u0000b", "a\nb", "a\u007fb" }) {
            assertThatThrownBy(() -> GovernmentFileService.validFileName(bad)).as(String.valueOf(bad))
                    .isInstanceOf(BadRequestException.class);
        }
    }
}
