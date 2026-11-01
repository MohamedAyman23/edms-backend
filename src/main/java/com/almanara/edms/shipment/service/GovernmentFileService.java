package com.almanara.edms.shipment.service;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.filter.GenericSpecificationBuilder;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.GovernmentFileRequest;
import com.almanara.edms.shipment.dto.GovernmentFileResponse;
import com.almanara.edms.shipment.entity.GovernmentFile;
import com.almanara.edms.shipment.entity.GovernmentFileStorageCleanup.Reason;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.mapper.GovernmentFileMapper;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService.UploadIntent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Government Files lifecycle (GF-01..GF-04, owner policy 2026-10-31, retention gate removed by the owner the same
 * day): an upload records its storage key durably before it writes the object, so an object whose file row is never
 * committed is always cleaned up ({@link #uploadFile}); Soft Delete only marks the record inactive and keeps the
 * object; Permanent Purge needs a soft-deleted file and the purge permission, records the object for durable deletion
 * in the same transaction and hands it to the cleanup worker only after the commit. A Shipment purge removes all of
 * the shipment's files the same way ({@link #purgeAllOfShipment}). Rename, delete and purge lock the file row, so
 * concurrent calls on one file run one after the other and each sees the other's result (GF-03).
 * <p>
 * The controller calls the shipment-scoped methods, which reach the generic CRUD methods on {@code this}, past the
 * audit aspect; they therefore audit explicitly, with ids and outcomes but no file name, description or content.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GovernmentFileService
        extends AbstractCrudService<GovernmentFile, UUID, GovernmentFileResponse, GovernmentFileRequest> {

    static final String AUDIT_ENTITY = "GovernmentFile";

    private final GovernmentFileRepository repository;
    private final GovernmentFileMapper mapper;
    private final ShipmentRepository shipmentRepository;
    private final FileStorageService fileStorageService;
    private final GovernmentFileStorageCleanupService storageCleanups;
    private final GovernmentFileStorageCleanupWorker cleanupWorker;
    private final AuditLogService auditLogService;
    private final PlatformTransactionManager transactionManager;

    private static final String GOV_FILES_BASE = "shipments/gov-files";
    private static final int MAX_FILE_NAME_LENGTH = 255;

    @org.springframework.beans.factory.annotation.Value("${app.document.presigned-url.max-seconds:300}")
    private long presignedUrlSeconds = 300;

    /** The files a Shipment purge removed, and the durable cleanup recorded for each one's object. */
    public record ShipmentFilesPurge(List<UUID> governmentFileIds, List<UUID> storageCleanupIds) {
    }

    // ==================== BASE OVERRIDES ====================

    @Override
    protected BaseRepository<GovernmentFile, UUID> repository() {
        return repository;
    }

    @Override
    protected GovernmentFileMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "GovernmentFile";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("fileType", "shipment.id", "fileName");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("fileName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("fileName", "fileType", "fileSize", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== CREATE OVERRIDE ====================

    /**
     * A government file is a stored object plus its row ({@code storage_key} is NOT NULL), so it cannot be created
     * from JSON metadata alone: a client error with directions instead of a 500 (E2E-F8).
     */
    @Override
    @Transactional
    public GovernmentFileResponse create(GovernmentFileRequest request) {
        throw new BadRequestException("Government files are created by uploading the file: POST "
                + "/api/v1/shipments/{shipmentId}/government-files as multipart/form-data with a 'file' part.");
    }

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public GovernmentFileResponse update(UUID id, GovernmentFileRequest request) {
        String fileName = validFileName(request.fileName());
        return super.update(id, new GovernmentFileRequest(fileName, request.fileType(), request.description()));
    }

    /**
     * GF-01 with the upload intent (M1, M2, L1, L2), in steps that never hold a database connection during a store
     * call and never nest transactions:
     * <ol>
     * <li>the name and the file are validated, and the shipment checked, before anything is recorded or stored;</li>
     * <li>the storage key, built from the validated name, is recorded as an upload intent and committed;</li>
     * <li>the object is written, without a transaction;</li>
     * <li>one transaction locks the shipment row (as a Shipment purge does) and re-checks it, removes the intent under
     * its row lock (refused if the cleanup already took it over), and writes the file row.</li>
     * </ol>
     * If the row is not committed the intent stays: due at once when the write had returned, otherwise at the end of
     * the upload lease, when no write of this upload can still be in flight. The cleanup never deletes an object a
     * file row references.
     */
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public GovernmentFileResponse uploadFile(UUID shipmentId, MultipartFile file, String description)
            throws IOException {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A government file upload runs its own transactions; call it without one");
        }
        String fileName = validFileName(baseName(file.getOriginalFilename()));
        fileStorageService.validateUpload(file);
        activeShipment(shipmentId);

        String contentType = fileStorageService.detectContentType(file);
        String extension = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf(".")) : "";
        GovernmentFile.FileType fileType = detectFileType(contentType, extension);
        String folder = GOV_FILES_BASE + "/" + shipmentId + "/" + fileType.name().toLowerCase();
        String storageKey = fileStorageService.newStorageKey(folder, fileName);
        UploadIntent intent = storageCleanups.recordUploadIntent(storageKey, shipmentId);

        boolean written = false;
        try {
            if (Instant.now().isAfter(intent.writeDeadline())) {
                throw new ConflictException("The upload took too long to start and was discarded. Please upload the "
                        + "file again.");
            }
            FileUploadResponse upload = fileStorageService.uploadFileToKey(file, storageKey);
            written = true;
            return new TransactionTemplate(transactionManager).execute(status -> saveUploaded(shipmentId,
                    intent.id(), fileName, fileType, contentType, upload, description));
        } catch (RuntimeException e) {
            abandonUpload(intent, written);
            throw e;
        }
    }

    /** Step 4 of {@link #uploadFile}, in its transaction. */
    private GovernmentFileResponse saveUploaded(UUID shipmentId, UUID intentId, String fileName,
            GovernmentFile.FileType fileType, String contentType, FileUploadResponse upload, String description) {
        Shipment shipment = shipmentRepository.findByIdForUpdate(shipmentId)
                .filter(Shipment::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));
        storageCleanups.completeUploadIntent(intentId);

        GovernmentFile govFile = new GovernmentFile();
        govFile.setShipment(shipment);
        govFile.setFileName(fileName);
        govFile.setStorageKey(upload.storageKey());
        govFile.setFileType(fileType);
        govFile.setMimeType(contentType);
        govFile.setFileSize(upload.size());
        govFile.setDescription(description);
        govFile.setActive(true);

        GovernmentFile saved = repository.saveAndFlush(govFile);
        Map<String, Object> details = details(shipmentId, saved.getId());
        details.put("fileType", saved.getFileType());
        details.put("mimeType", saved.getMimeType());
        details.put("fileSize", saved.getFileSize());
        audit(saved.getId(), "UPLOAD", details);
        log.info("Government file {} uploaded for shipment {}", saved.getId(), shipmentId);
        return toResponse(saved);
    }

    // ==================== SHIPMENT SCOPE (E2E-F13) ====================
    // Every route is under /shipments/{shipmentId}/government-files. A file is reached only through its own shipment:
    // another shipment's file answers the same 404 as an unknown id. Active files also need an active shipment, like
    // upload and the filtered list; the deleted list and purge only need the file to belong to the shipment.

    @Transactional(readOnly = true)
    public PageResponse<GovernmentFileResponse> findAll(UUID shipmentId, List<String> filters, String search,
            Pageable pageable) {
        activeShipment(shipmentId);
        return findAll(withShipment(filters, shipmentId), search, pageable);
    }

    @Transactional(readOnly = true)
    public PageResponse<GovernmentFileResponse> findAllDeleted(UUID shipmentId, List<String> filters, String search,
            Pageable pageable) {
        if (!shipmentRepository.existsById(shipmentId)) {
            throw new ResourceNotFoundException("Shipment not found: " + shipmentId);
        }
        return findAllDeleted(withShipment(filters, shipmentId), search, pageable);
    }

    @Transactional(readOnly = true)
    public GovernmentFileResponse findById(UUID shipmentId, UUID id) {
        return enrichOne(fileOf(shipmentId, id));
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public GovernmentFileResponse update(UUID shipmentId, UUID id, GovernmentFileRequest request) {
        lockFile(id);
        GovernmentFile before = fileOf(shipmentId, id);
        String oldName = before.getFileName();
        GovernmentFile.FileType oldType = before.getFileType();
        String oldDescription = before.getDescription();

        GovernmentFileResponse updated = update(id, request);

        // which fields changed, not their values: the name and description stay out of the audit trail
        Map<String, Object> details = details(shipmentId, id);
        details.put("fileNameChanged", !Objects.equals(oldName, updated.fileName()));
        details.put("fileTypeChanged", !Objects.equals(oldType == null ? null : oldType.name(), updated.fileType()));
        details.put("descriptionChanged", !Objects.equals(oldDescription, updated.description()));
        audit(id, "UPDATE", details);
        return updated;
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID shipmentId, UUID id) {
        lockFile(id);
        fileOf(shipmentId, id);
        delete(id);
        Map<String, Object> details = details(shipmentId, id);
        details.put("storageObject", "RETAINED");
        audit(id, "DELETE", details);
    }

    /** Standalone Permanent Purge of one soft-deleted file; no retention period applies (owner decision). */
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void purge(UUID shipmentId, UUID id) {
        GovernmentFile file = lockFile(id)
                .filter(found -> !found.isActive() && found.getShipment().getId().equals(shipmentId))
                .orElseThrow(() -> new ResourceNotFoundException("Deleted government file not found: " + id));
        purgeLocked(file);
    }

    /**
     * The Government File part of a Shipment Permanent Purge, in the caller's transaction (which holds the shipment
     * row lock, so no upload can add a file now): locks every file of the shipment, active or soft-deleted, records
     * each object for durable cleanup, deletes the rows and audits each file. The objects are deleted only after the
     * commit; if the shipment purge fails later, everything here rolls back with it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public ShipmentFilesPurge purgeAllOfShipment(UUID shipmentId) {
        List<GovernmentFile> files = repository.findAllByShipmentIdForUpdate(shipmentId);
        List<UUID> fileIds = new ArrayList<>();
        List<UUID> cleanupIds = new ArrayList<>();
        for (GovernmentFile file : files) {
            UUID cleanupId = storageCleanups.record(file.getStorageKey(), file.getId(), shipmentId,
                    Reason.SHIPMENT_PURGE);
            fileIds.add(file.getId());
            cleanupIds.add(cleanupId);
            auditPurge(shipmentId, file.getId(), cleanupId, "SHIPMENT");
        }
        repository.deleteAll(files);
        repository.flush();
        cleanupWorker.dispatchAfterCommit(cleanupIds);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("shipmentId", shipmentId);
        summary.put("governmentFileIds", fileIds);
        summary.put("fileCount", fileIds.size());
        summary.put("storageCleanupIds", cleanupIds);
        summary.put("databasePurge", "COMMITTED_WITH_THIS_RECORD");
        summary.put("storageCleanup", cleanupIds.isEmpty() ? "NONE" : "PENDING");
        auditLogService.logAction("Shipment", shipmentId.toString(), "GOVERNMENT_FILES_PURGED", null, summary);
        log.info("Shipment {} purge removes {} government file(s)", shipmentId, files.size());
        return new ShipmentFilesPurge(List.copyOf(fileIds), List.copyOf(cleanupIds));
    }

    // ==================== LIST (PAGINATED, FILTERED) ====================

    /**
     * The shipment's active files, optionally of one type and matching a file-name search. Built as a specification
     * (like the generic list) because the former JPQL bound a null search as bytea and failed (E2E-F9).
     */
    @Transactional(readOnly = true)
    public Page<GovernmentFileResponse> listFiles(UUID shipmentId, GovernmentFile.FileType fileType, String search,
            Pageable pageable) {
        activeShipment(shipmentId);
        for (Sort.Order order : pageable.getSort()) {
            if (!sortableFields().contains(order.getProperty())) {
                throw new InvalidFilterException("Sorting by '" + order.getProperty() + "' is not allowed. Allowed: "
                        + sortableFields());
            }
        }
        Specification<GovernmentFile> spec = new GenericSpecificationBuilder<GovernmentFile>(Set.of(),
                searchableFields()).build(search)
                .and((root, query, cb) -> cb.equal(root.get("shipment").get("id"), shipmentId))
                .and((root, query, cb) -> cb.isTrue(root.get("active")));
        if (fileType != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("fileType"), fileType));
        }
        return repository.findAll(spec, pageable).map(this::toResponse);
    }

    // ==================== DOWNLOAD ====================

    /**
     * A soft-deleted file is not downloadable, although its stored object is retained (GF-04). F1: the file is
     * resolved in a short read-only transaction and the object is read after it, so no database connection is held
     * while the store is called.
     */
    public byte[] downloadFile(UUID shipmentId, UUID fileId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A government file download reads the store outside a transaction; "
                    + "call it without one");
        }
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        String storageKey = readOnly.execute(status -> fileOf(shipmentId, fileId).getStorageKey());
        return fileStorageService.downloadFile(storageKey).content();
    }

    // ==================== DELETE / PURGE (GF-04) ====================

    /** Soft Delete: the record becomes inactive and the stored object is retained. */
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID id) {
        super.delete(id);
        log.info("Government file soft-deleted (stored object retained): {}", id);
    }

    /**
     * Permanent Purge of a soft-deleted file, by id alone (the generic {@code AbstractCrudService} entry point). L7:
     * exactly the path of {@link #purge(UUID, UUID)}: the file row is locked, the object recorded for durable cleanup
     * in this transaction and handed to the cleanup worker only after the commit, and the purge audited. A failed
     * transaction keeps the row and the object; a failed object delete stays recorded and is retried.
     */
    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void purge(UUID id) {
        GovernmentFile file = lockFile(id)
                .filter(found -> !found.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Deleted government file not found: " + id));
        purgeLocked(file);
    }

    // ==================== PRIVATE HELPERS ====================

    /** The purge of one soft-deleted file whose row this transaction has locked. */
    private void purgeLocked(GovernmentFile file) {
        UUID shipmentId = file.getShipment().getId();
        String storageKey = file.getStorageKey();
        super.purge(file.getId());
        UUID cleanupId = storageCleanups.record(storageKey, file.getId(), shipmentId, Reason.GOVERNMENT_FILE_PURGE);
        cleanupWorker.dispatchAfterCommit(List.of(cleanupId));
        auditPurge(shipmentId, file.getId(), cleanupId, "GOVERNMENT_FILE");
        log.info("Government file purged: {} (storage cleanup {})", file.getId(), cleanupId);
    }

    private Optional<GovernmentFile> lockFile(UUID id) {
        return repository.findByIdForUpdate(id);
    }

    /**
     * The upload's row was not committed. A write that returned cannot still be in flight, so its intent is made due
     * now and handed to the worker; otherwise the intent waits for the end of its lease. Never throws: the intent is
     * durable either way, and the caller rethrows the upload's own failure.
     */
    private void abandonUpload(UploadIntent intent, boolean written) {
        if (!written) {
            log.info("Government file upload intent {} stays open until its lease ends: the object write did not "
                    + "complete", intent.id());
            return;
        }
        try {
            if (storageCleanups.makeUploadDue(intent.id())) {
                cleanupWorker.dispatch(List.of(intent.id()));
            }
        } catch (RuntimeException e) {
            log.error("{} cleanupId={} errorType={}: the abandoned upload could not be made due now; it is cleaned up "
                    + "when its lease ends", GovernmentFileStorageCleanupService.MARKER_ERROR, intent.id(),
                    e.getClass().getSimpleName());
        }
    }

    private static Map<String, Object> details(UUID shipmentId, UUID governmentFileId) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentId", shipmentId);
        details.put("governmentFileId", governmentFileId);
        return details;
    }

    /**
     * Written in the purge transaction, so it exists only if the database purge committed; the object's deletion
     * happens after that commit and is audited by the cleanup ({@code storageCleanupId}).
     */
    private void auditPurge(UUID shipmentId, UUID governmentFileId, UUID cleanupId, String purgeScope) {
        Map<String, Object> details = details(shipmentId, governmentFileId);
        details.put("purgeScope", purgeScope);
        details.put("databasePurge", "COMMITTED_WITH_THIS_RECORD");
        details.put("storageCleanup", "PENDING");
        details.put("storageCleanupId", cleanupId);
        audit(governmentFileId, "PURGE", details);
    }

    private void audit(UUID governmentFileId, String action, Map<String, Object> details) {
        auditLogService.logAction(AUDIT_ENTITY, governmentFileId.toString(), action, null, details);
    }

    /** The last path segment: some clients send a full client-side path as the original file name. */
    private static String baseName(String name) {
        if (name == null) {
            return null;
        }
        return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
    }

    /**
     * GF-01: a display name of at most 255 characters, without control characters, path separators or characters
     * common file systems refuse, and not "." or "..".
     */
    static String validFileName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.equals(".") || trimmed.equals("..")) {
            throw new BadRequestException("A file name is required.");
        }
        if (trimmed.length() > MAX_FILE_NAME_LENGTH) {
            throw new BadRequestException("The file name must not be longer than " + MAX_FILE_NAME_LENGTH
                    + " characters.");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isISOControl(c) || "/\\<>:\"|?*".indexOf(c) >= 0) {
                throw new BadRequestException("The file name contains a character that is not allowed: control "
                        + "characters and / \\ < > : \" | ? * are refused.");
            }
        }
        return trimmed;
    }

    private Shipment activeShipment(UUID shipmentId) {
        return shipmentRepository.findById(shipmentId)
                .filter(Shipment::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));
    }

    /**
     * The active file {@code id} of the active shipment {@code shipmentId}. The shipment is read through the file's
     * lazy reference, a plain load (not the shipment entity graph of {@code ShipmentRepository.findById}).
     */
    private GovernmentFile fileOf(UUID shipmentId, UUID id) {
        GovernmentFile file = getOrThrow(id);
        Shipment shipment = file.getShipment();
        if (!shipment.getId().equals(shipmentId) || !shipment.isActive()) {
            throw ResourceNotFoundException.of(entityName(), id);
        }
        return file;
    }

    private static List<String> withShipment(List<String> filters, UUID shipmentId) {
        List<String> scoped = new ArrayList<>(filters != null ? filters : List.of());
        scoped.add("shipment.id:eq:" + shipmentId);
        return scoped;
    }

    private GovernmentFileResponse toResponse(GovernmentFile entity) {
        GovernmentFileResponse response = mapper.toResponse(entity);
        String presignedUrl = fileStorageService.generatePresignedUrl(entity.getStorageKey(),
                Duration.ofSeconds(presignedUrlSeconds));
        return new GovernmentFileResponse(
                response.id(),
                response.shipmentId(),
                response.fileName(),
                response.fileType(),
                response.mimeType(),
                response.fileSize(),
                response.description(),
                presignedUrl,
                response.active(),
                response.createdAt(),
                response.updatedAt(),
                response.createdBy(),
                response.updatedBy());
    }

    private GovernmentFile.FileType detectFileType(String contentType, String extension) {
        if (contentType != null) {
            if (contentType.contains("pdf"))
                return GovernmentFile.FileType.PDF;
            if (contentType.contains("word") || contentType.contains("document"))
                return GovernmentFile.FileType.WORD;
            if (contentType.contains("spreadsheet") || contentType.contains("excel"))
                return GovernmentFile.FileType.EXCEL;
            if (contentType.contains("text"))
                return GovernmentFile.FileType.TEXT;
        }
        if (extension != null) {
            String ext = extension.toLowerCase();
            if (ext.equals(".pdf"))
                return GovernmentFile.FileType.PDF;
            if (ext.equals(".docx") || ext.equals(".doc"))
                return GovernmentFile.FileType.WORD;
            if (ext.equals(".xlsx") || ext.equals(".xls"))
                return GovernmentFile.FileType.EXCEL;
            if (ext.equals(".txt"))
                return GovernmentFile.FileType.TEXT;
        }
        return GovernmentFile.FileType.TEXT;
    }
}