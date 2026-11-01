package com.almanara.edms.file.orphan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.common.web.CapturedLogs;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;

/** Orphan detection: referenced vs unreferenced vs too young, and no delete unless the flag is on. */
class StorageOrphanReportJobTest {

    private static final Duration MIN_AGE = Duration.ofHours(24);

    private final FileStorageService storage = mock(FileStorageService.class);
    private final SignatureRepository signatures = mock(SignatureRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final TemplateVersionRepository versions = mock(TemplateVersionRepository.class);
    private final GovernmentFileRepository governmentFiles = mock(GovernmentFileRepository.class);

    /** Every object in the fake bucket, with its last-modified time. */
    private final Map<String, Instant> bucket = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        // The fake store lists like the real one: by prefix and strictly older than the cutoff it is given.
        when(storage.listKeys(anyString(), org.mockito.ArgumentMatchers.any(Instant.class))).thenAnswer(inv -> {
            String prefix = inv.getArgument(0);
            Instant cutoff = inv.getArgument(1);
            return bucket.entrySet().stream()
                    .filter(e -> e.getKey().startsWith(prefix) && e.getValue().isBefore(cutoff))
                    .map(Map.Entry::getKey).toList();
        });
        when(signatures.findAllStorageKeys()).thenReturn(List.of("signatures/s_kept.png"));
        when(documents.findAllStorageKeys()).thenReturn(List.of("generated/pdf/inv/d_kept.pdf"));
        when(versions.findAllStorageKeys()).thenReturn(List.of("templates/excel/t_kept.xlsx"));
        when(versions.findAllOriginalStorageKeys()).thenReturn(List.of("templates/originals/o_kept.xlsx"));
        when(governmentFiles.findAllStorageKeys()).thenReturn(List.of("shipments/gov-files/s1/pdf/g_kept.pdf"));
    }

    private StorageOrphanReportJob job(boolean delete) {
        return new StorageOrphanReportJob(storage, signatures, documents, versions, governmentFiles, MIN_AGE, delete);
    }

    private void old(String key) {
        bucket.put(key, Instant.now().minus(Duration.ofDays(3)));
    }

    private void young(String key) {
        bucket.put(key, Instant.now().minus(Duration.ofMinutes(5)));
    }

    private void everyReferencedKeyIsStored() {
        old("signatures/s_kept.png");
        old("generated/pdf/inv/d_kept.pdf");
        old("templates/excel/t_kept.xlsx");
        old("templates/originals/o_kept.xlsx");
        old("shipments/gov-files/s1/pdf/g_kept.pdf");
    }

    @Test
    void referencedObjectsAreNotOrphans() {
        everyReferencedKeyIsStored();

        try (CapturedLogs logs = new CapturedLogs(StorageOrphanReportJob.class)) {
            assertThat(job(false).report()).isEmpty();

            assertThat(logs.text()).contains("STORAGE_ORPHANS_NONE").doesNotContain("STORAGE_ORPHANS_FOUND");
        }
    }

    @Test
    void anOldUnreferencedObjectIsReportedAndAYoungOneIsNot() {
        everyReferencedKeyIsStored();
        old("generated/pdf/inv/lost_1.pdf");
        young("generated/pdf/inv/in_flight_2.pdf");

        try (CapturedLogs logs = new CapturedLogs(StorageOrphanReportJob.class)) {
            assertThat(job(false).report()).containsExactly("generated/pdf/inv/lost_1.pdf");

            assertThat(logs.text()).contains("STORAGE_ORPHANS_FOUND count=1").contains("lost_1.pdf")
                    .doesNotContain("in_flight_2.pdf");
        }
    }

    @Test
    void objectsOutsideTheWrittenPrefixesAreIgnored() {
        everyReferencedKeyIsStored();
        old("somebody-else/file.bin");

        assertThat(job(false).report()).isEmpty();
    }

    @Test
    void theLogCarriesTheTotalButOnlyTwentySampleKeys() {
        everyReferencedKeyIsStored();
        for (int i = 0; i < 25; i++) {
            old("signatures/lost_" + String.format("%02d", i) + ".png");
        }

        try (CapturedLogs logs = new CapturedLogs(StorageOrphanReportJob.class)) {
            assertThat(job(false).report()).hasSize(25);

            assertThat(logs.text()).contains("count=25").contains("lost_19.png").doesNotContain("lost_20.png");
        }
    }

    @Test
    void withTheDeleteFlagOffNothingIsDeleted() {
        everyReferencedKeyIsStored();
        old("signatures/lost_1.png");

        job(false).report();

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void withTheDeleteFlagOnOnlyOldOrphansAreDeletedAndEachIsLogged() {
        everyReferencedKeyIsStored();
        old("signatures/lost_1.png");
        young("signatures/in_flight_2.png");

        try (CapturedLogs logs = new CapturedLogs(StorageOrphanReportJob.class)) {
            job(true).report();

            assertThat(logs.text()).contains("STORAGE_ORPHAN_DELETED key=signatures/lost_1.png");
        }
        verify(storage).deleteFile("signatures/lost_1.png");
        verify(storage, never()).deleteFile("signatures/in_flight_2.png");
        verify(storage, never()).deleteFile("signatures/s_kept.png");
    }

    @Test
    void nothingIsDeletedWhenTheDatabaseReferencesNoKeyAtAll() {
        old("signatures/lost_1.png");
        when(signatures.findAllStorageKeys()).thenReturn(List.of());
        when(documents.findAllStorageKeys()).thenReturn(List.of());
        when(versions.findAllStorageKeys()).thenReturn(List.of());
        when(versions.findAllOriginalStorageKeys()).thenReturn(List.of());
        when(governmentFiles.findAllStorageKeys()).thenReturn(List.of());

        assertThat(job(true).report()).hasSize(1);

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aFailingStoreDoesNotEscapeTheScheduledRun() {
        when(storage.listKeys(anyString(), org.mockito.ArgumentMatchers.any(Instant.class)))
                .thenThrow(new RuntimeException("R2 unavailable"));

        job(false).scheduledRun(); // logged, not thrown
    }
}
