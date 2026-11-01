package com.almanara.edms.file.orphan;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Finds storage objects no database row points to (left by a crash between an upload and its commit) and reports
 * them: WARN {@code STORAGE_ORPHANS_FOUND count=<n>} with a few sample keys, or INFO {@code STORAGE_ORPHANS_NONE}.
 * Only objects older than {@code app.storage.orphan-report.min-age} are looked at, so an upload still in flight is
 * never reported. Deleting them is off unless {@code app.storage.orphan-report.delete=true}. Runs on a single
 * instance, so it takes no lock.
 */
@Slf4j
@Component
public class StorageOrphanReportJob {

    /** The folders this application writes to (signature, generated, template and government-file key builders). */
    static final List<String> PREFIXES = List.of("signatures/", "generated/", "templates/", "shipments/gov-files/");

    static final int SAMPLE_SIZE = 20;

    private final FileStorageService storage;
    private final SignatureRepository signatures;
    private final GeneratedDocumentRepository documents;
    private final TemplateVersionRepository templateVersions;
    private final GovernmentFileRepository governmentFiles;
    private final Duration minAge;
    private final boolean delete;

    public StorageOrphanReportJob(FileStorageService storage, SignatureRepository signatures,
            GeneratedDocumentRepository documents, TemplateVersionRepository templateVersions,
            GovernmentFileRepository governmentFiles,
            @Value("${app.storage.orphan-report.min-age:PT24H}") Duration minAge,
            @Value("${app.storage.orphan-report.delete:false}") boolean delete) {
        this.storage = storage;
        this.signatures = signatures;
        this.documents = documents;
        this.templateVersions = templateVersions;
        this.governmentFiles = governmentFiles;
        this.minAge = minAge;
        this.delete = delete;
    }

    @Scheduled(cron = "${app.storage.orphan-report.cron:0 30 3 * * *}")
    public void scheduledRun() {
        try {
            report();
        } catch (Exception e) {
            log.warn("Storage orphan report failed ({})", e.getClass().getSimpleName());
        }
    }

    /** One pass; returns the orphan keys found (all of them, not only the sample that is logged). */
    List<String> report() {
        Instant olderThan = Instant.now().minus(minAge);

        // Listed first and the database read second: an object committed in between is then seen as referenced.
        List<String> stored = new ArrayList<>();
        for (String prefix : PREFIXES) {
            stored.addAll(storage.listKeys(prefix, olderThan));
        }
        Set<String> referenced = referencedKeys();

        List<String> orphans = stored.stream().filter(key -> !referenced.contains(key)).toList();
        if (orphans.isEmpty()) {
            log.info("STORAGE_ORPHANS_NONE");
            return orphans;
        }
        log.warn("STORAGE_ORPHANS_FOUND count={} sample={}", orphans.size(),
                orphans.subList(0, Math.min(SAMPLE_SIZE, orphans.size())));

        if (delete) {
            deleteOrphans(orphans, referenced);
        }
        return orphans;
    }

    private void deleteOrphans(List<String> orphans, Set<String> referenced) {
        if (referenced.isEmpty()) {
            // Nothing referenced at all is far more likely a wrong database than a bucket of pure garbage.
            log.warn("Storage orphans are not deleted: the database references no storage key at all");
            return;
        }
        for (String key : orphans) {
            try {
                storage.deleteFile(key);
                log.info("STORAGE_ORPHAN_DELETED key={}", key);
            } catch (Exception e) {
                log.warn("Could not delete a storage orphan ({})", e.getClass().getSimpleName());
            }
        }
    }

    private Set<String> referencedKeys() {
        Set<String> keys = new HashSet<>();
        keys.addAll(signatures.findAllStorageKeys());
        keys.addAll(documents.findAllStorageKeys());
        keys.addAll(templateVersions.findAllStorageKeys());
        keys.addAll(templateVersions.findAllOriginalStorageKeys());
        keys.addAll(governmentFiles.findAllStorageKeys());
        return keys;
    }
}
