package com.almanara.edms.document.generated;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GenerationStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.file.service.StorageTransactionCleanup;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class GeneratedDocumentService
        extends AbstractCrudService<GeneratedDocument, UUID, GeneratedDocumentResponse, GeneratedDocumentRequest> {

    private final GeneratedDocumentRepository repository;
    private final GeneratedDocumentMapper mapper;
    private final FileStorageService fileStorageService;
    private final AuditLogService auditLogService;
    private final NumberingService numberingService;
    private final DocumentTypeRepository documentTypeRepository;
    private final TemplateVersionRepository templateVersionRepository;
    private final DocumentDataResolver documentDataResolver;
    private final ShipmentRepository shipmentRepository;

    /** For the short transactions around a storage call; null (work runs as is) when built without a container. */
    private TransactionTemplate transactionTemplate;

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    protected BaseRepository<GeneratedDocument, UUID> repository() {
        return repository;
    }

    @Override
    protected GeneratedDocumentMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "GeneratedDocument";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("documentNumber", "status", "documentType.id", "documentType.code", "documentVersion",
                "createdAt", "updatedAt");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("documentNumber", "fileName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("documentNumber", "status", "documentVersion", "createdAt", "updatedAt");
    }

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    public GeneratedDocument getEntityOrThrow(UUID id) {
        return getOrThrow(id);
    }

    private void validateStatusTransition(GeneratedDocument.DocumentStatus current,
            GeneratedDocument.DocumentStatus target) {
        if (current == target)
            return;
        switch (current) {
            case DRAFT -> {
                if (target != GeneratedDocument.DocumentStatus.PROCESSING &&
                        target != GeneratedDocument.DocumentStatus.PENDING_APPROVAL &&
                        target != GeneratedDocument.DocumentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition from DRAFT: " + target);
                }
            }
            case PROCESSING -> {
                if (target != GeneratedDocument.DocumentStatus.COMPLETED &&
                        target != GeneratedDocument.DocumentStatus.FAILED &&
                        target != GeneratedDocument.DocumentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition from PROCESSING: " + target);
                }
            }
            case COMPLETED -> {
                if (target != GeneratedDocument.DocumentStatus.APPROVED &&
                        target != GeneratedDocument.DocumentStatus.ISSUED &&
                        target != GeneratedDocument.DocumentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition from COMPLETED: " + target);
                }
            }
            case PENDING_APPROVAL -> {
                if (target != GeneratedDocument.DocumentStatus.APPROVED &&
                        target != GeneratedDocument.DocumentStatus.DRAFT &&
                        target != GeneratedDocument.DocumentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target);
                }
            }
            case APPROVED -> {
                if (target != GeneratedDocument.DocumentStatus.ISSUED &&
                        target != GeneratedDocument.DocumentStatus.DRAFT &&
                        target != GeneratedDocument.DocumentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target);
                }
            }
            case ISSUED -> {
                if (target != GeneratedDocument.DocumentStatus.ARCHIVED) {
                    throw new InvalidStateTransitionException("Invalid transition: " + current + " → " + target +
                            ". Issued documents can only be archived.");
                }
            }
            case FAILED -> {
                if (target != GeneratedDocument.DocumentStatus.DRAFT &&
                        target != GeneratedDocument.DocumentStatus.CANCELLED) {
                    throw new InvalidStateTransitionException("Invalid transition from FAILED: " + target);
                }
            }
            case CANCELLED -> throw new InvalidStateTransitionException("Cannot transition from CANCELLED state.");
            case ARCHIVED -> throw new InvalidStateTransitionException("Cannot transition from ARCHIVED state.");
            default -> throw new InvalidStateTransitionException("Unknown status: " + current);
        }
    }

    /**
     * Transition rules for the client status endpoint. The generation states (PROCESSING, COMPLETED, FAILED)
     * belong to the generation pipeline, and a document cannot enter the approval workflow without a
     * generated file. The worker uses {@link #updateStatus} and the shared transition table instead.
     */
    private void validateClientTransition(GeneratedDocument doc, GeneratedDocument.DocumentStatus target) {
        switch (target) {
            case PROCESSING, COMPLETED, FAILED -> throw new InvalidStateTransitionException(
                    "Status " + target + " is set by the system and cannot be requested.");
            case PENDING_APPROVAL, APPROVED, ISSUED -> {
                if (doc.getFileSize() == null) {
                    throw new ConflictException("Document has not been generated yet: " + doc.getId());
                }
            }
            default -> {
                // DRAFT, CANCELLED, ARCHIVED: no extra client rule
            }
        }
        validateStatusTransition(doc.getStatus(), target);
    }

    @Override
    // The shipment's document list is derived from this link, so a link change must not leave it cached
    @org.springframework.cache.annotation.CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true,
            condition = "#request.shipmentId() != null")
    @Transactional
    public GeneratedDocumentResponse create(GeneratedDocumentRequest request) {
        log.debug("Creating new generated document");

        DocumentType documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found: " + request.documentTypeId()));

        // Format from the request; otherwise the type's default template's format; otherwise PDF.
        String format = (request.format() != null && !request.format().isBlank())
                ? request.format().toUpperCase()
                : documentType.getDefaultTemplate() != null
                        ? documentType.getDefaultTemplate().getFormat().toUpperCase()
                        : "PDF";

        // The type's default template wins when it has a published version in this format;
        // otherwise the latest published version for this document type and format.
        TemplateVersion templateVersion = defaultTemplateVersion(documentType, format)
                .or(() -> templateVersionRepository
                        .findLatestPublishedVersionByDocumentTypeAndFormat(documentType.getId(), format))
                .orElseThrow(() -> new NoPublishedTemplateException(
                        "No published template found for format: " + format + ". Please publish a template first."));

        UUID templateVersionId = templateVersion.getId();
        log.info("Using template version ID: {} for format: {}", templateVersionId, format);

        // Generate document number
        String documentNumber = request.documentNumber();
        if (documentNumber == null || documentNumber.isBlank()) {
            documentNumber = numberingService.generateNextNumber(documentType.getCode());
            log.debug("Auto-generated document number: {}", documentNumber);
        } else {
            // Spec 015 FR-N11: checked under the locks of every configuration it could collide with. The document
            // inserted below registers (reserves) it, and allocation skips it from then on (FR-N17).
            documentNumber = numberingService.checkManualNumber(documentType.getId(), documentNumber);
        }

        if (repository.existsByDocumentNumber(documentNumber)) {
            throw new DuplicateResourceException("Document number already exists: " + documentNumber);
        }

        GeneratedDocument doc = mapper.toEntity(request);
        doc.setDocumentNumber(documentNumber);
        doc.setDocumentType(documentType);
        doc.setTemplateVersion(templateVersion);   // critical
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        if (request.shipmentId() != null) {
            ShipmentDocumentLink.attach(doc, resolveShipment(request.shipmentId())); // a new draft is synced
        }

        // File metadata is server-owned: never taken from the request.
        String extension = format.equals("PDF") ? ".pdf" : ".xlsx";
        doc.setFileName(GeneratedDocumentFileNames.of(documentNumber, extension.substring(1)));
        doc.setStorageKey("documents/pending/" + documentNumber + extension);

        // Save and force immediate flush to persist the foreign key
        GeneratedDocument saved = repository.save(doc);
        repository.flush();

        // Reload to verify the foreign key was persisted
        GeneratedDocument reloaded = repository.findById(saved.getId())
                .orElseThrow(() -> new RuntimeException("Failed to reload saved document"));
        UUID persistedTemplateVersionId = reloaded.getTemplateVersion() != null
                ? reloaded.getTemplateVersion().getId()
                : null;
        log.info("After flush – document ID: {}, template_version_id: {}", saved.getId(), persistedTemplateVersionId);

        if (persistedTemplateVersionId == null) {
            throw new ConflictException(
                    "Failed to persist template_version_id. Check entity mapping. Document ID: " + saved.getId());
        }

        log.info("Generated document created: {} (template version: {})",
                saved.getDocumentNumber(), templateVersion.getVersionNumber());

        return mapper.toResponse(saved);
    }

    @Override
    // The shipment's document list is derived from this link, so a link change must not leave it cached
    @org.springframework.cache.annotation.CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true,
            condition = "#request.shipmentId() != null")
    @Transactional
    public GeneratedDocumentResponse update(UUID id, GeneratedDocumentRequest request) {
        log.debug("Updating generated document: {}", id);

        GeneratedDocument existing = getOrThrow(id);

        // Only DRAFT documents are editable; anything else is already generated, in flight, or in the workflow.
        if (existing.getStatus() != GeneratedDocument.DocumentStatus.DRAFT) {
            throw new ConflictException("Cannot update document with status: " + existing.getStatus());
        }

        if (!request.documentTypeId().equals(existing.getDocumentType().getId())) {
            throw new BadRequestException("Document type cannot be changed after creation.");
        }

        mapper.updateEntityFromRequest(request, existing);
        // An omitted shipmentId leaves the link alone; the current shipment again is a no-op. Anything else is a
        // link change: only while synced (an unsynced document renders from its frozen snapshot), and a document
        // linked to a different shipment is a 409, never moved (FR-013).
        UUID currentShipmentId = existing.getShipment() == null ? null : existing.getShipment().getId();
        if (request.shipmentId() != null && !request.shipmentId().equals(currentShipmentId)) {
            if (!existing.isSynced()) {
                throw new ConflictException(
                        "Document is unsynced and renders from its snapshot; its shipment can no longer change.");
            }
            ShipmentDocumentLink.attach(existing, resolveShipment(request.shipmentId()));
        }
        GeneratedDocument saved = repository.save(existing);
        log.info("Generated document updated: {}", saved.getDocumentNumber());

        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting generated document: {}", id);
        GeneratedDocument doc = getOrThrow(id);

        if (doc.getStatus() == GeneratedDocument.DocumentStatus.ISSUED ||
                doc.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED) {
            throw new ConflictException("Cannot delete document with status: " + doc.getStatus() +
                    ". Issued or Archived documents cannot be deleted.");
        }

        super.delete(id);
        log.info("Generated document soft-deleted successfully: {}", doc.getDocumentNumber());
    }

    @Transactional
    public GeneratedDocumentResponse changeStatus(UUID id, String newStatus) {
        log.debug("Changing document status: {} → {}", id, newStatus);
        GeneratedDocument doc = getOrThrow(id);
        GeneratedDocument.DocumentStatus oldStatus = doc.getStatus();
        GeneratedDocument.DocumentStatus targetStatus;

        try {
            targetStatus = GeneratedDocument.DocumentStatus.valueOf(newStatus.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid status: " + newStatus);
        }

        validateClientTransition(doc, targetStatus);
        doc.setStatus(targetStatus);
        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE",
                oldStatus.name(), targetStatus.name());

        log.info("Document status changed: {} ({} → {})",
                saved.getDocumentNumber(), oldStatus, targetStatus);
        return mapper.toResponse(saved);
    }

    // ==================== Regeneration (upload-and-replace) validation ====================

    private static final Set<GeneratedDocument.DocumentStatus> REGENERATABLE_STATUSES = java.util.EnumSet.of(
            GeneratedDocument.DocumentStatus.DRAFT,
            GeneratedDocument.DocumentStatus.COMPLETED,
            GeneratedDocument.DocumentStatus.FAILED);

    private static final byte[] PDF_MAGIC = { '%', 'P', 'D', 'F' };
    private static final byte[] ZIP_MAGIC = { 'P', 'K', 3, 4 };
    private static final byte[] OLE_MAGIC = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1,
            0x1A, (byte) 0xE1 };

    /** The only formats a document file can be replaced with; folder and canonical mime are derived from it. */
    private enum RegenerationFormat {
        PDF("pdf", "pdf", "application/pdf", PDF_MAGIC),
        XLSX("xlsx", "excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ZIP_MAGIC),
        XLSM("xlsm", "excel", "application/vnd.ms-excel.sheet.macroEnabled.12", ZIP_MAGIC),
        XLS("xls", "excel", "application/vnd.ms-excel", OLE_MAGIC),
        DOCX("docx", "word", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", ZIP_MAGIC);

        final String extension;
        final String folder;
        final String mimeType;
        final byte[] magic;

        RegenerationFormat(String extension, String folder, String mimeType, byte[] magic) {
            this.extension = extension;
            this.folder = folder;
            this.mimeType = mimeType;
            this.magic = magic;
        }
    }

    private static RegenerationFormat validateRegenerationFile(byte[] content, String clientFileName,
            String claimedMimeType) {
        if (content == null || content.length == 0) {
            throw new BadRequestException("File content cannot be empty");
        }
        String extension = "";
        if (clientFileName != null) {
            int dot = clientFileName.lastIndexOf('.');
            if (dot >= 0) {
                extension = clientFileName.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
            }
        }
        RegenerationFormat format = null;
        for (RegenerationFormat candidate : RegenerationFormat.values()) {
            if (candidate.extension.equals(extension)) {
                format = candidate;
            }
        }
        if (format == null) {
            throw new BadRequestException("Unsupported file type. Allowed: PDF, XLSX, XLSM, XLS, DOCX.");
        }
        if (claimedMimeType == null || !format.mimeType.equalsIgnoreCase(claimedMimeType.trim())) {
            throw new BadRequestException("The file extension does not match its content type.");
        }
        if (!startsWith(content, format.magic)) {
            throw new BadRequestException("The file content does not match its type.");
        }
        return format;
    }

    private static boolean startsWith(byte[] content, byte[] magic) {
        if (content.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (content[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    /** Keeps only [A-Za-z0-9_-], replacing everything else with '_' and bounding the length (shared, spec 015). */
    private static String sanitizeComponent(String value, String fallback, int maxLength) {
        return GeneratedDocumentFileNames.sanitizeComponent(value, fallback, maxLength);
    }

    /**
     * Replaces the file of a document. Not one big transaction: the checks run in a short read transaction, the
     * upload runs with no database connection held, and a second short transaction saves the row. If that one
     * fails, the object just uploaded is deleted (best-effort).
     */
    public GeneratedDocumentResponse regenerate(UUID id, byte[] newFileContent, String newFileName, String mimeType) {
        log.debug("Regenerating document: {}", id);

        RegenerationPlan plan = StorageTransactionCleanup.inTransaction(transactionTemplate, () -> {
            GeneratedDocument doc = getOrThrow(id);

            // Only DRAFT / COMPLETED / FAILED documents can have their file replaced; checked before any upload.
            if (!REGENERATABLE_STATUSES.contains(doc.getStatus())) {
                throw new ConflictException("Cannot regenerate document with status: " + doc.getStatus());
            }

            // Validate the upload locally (extension, claimed content type and real content) before any storage call.
            RegenerationFormat format = validateRegenerationFile(newFileContent, newFileName, mimeType);

            // The stored name and folder are built server-side: nothing from the client filename reaches them.
            String serverFileName = GeneratedDocumentFileNames.of(doc.getDocumentNumber(), format.extension);
            String pathPrefix = "generated/" + format.folder + "/"
                    + sanitizeComponent(doc.getDocumentType().getCode().toLowerCase(), "doc", 50);
            return new RegenerationPlan(format, serverFileName, pathPrefix);
        });

        FileUploadResponse uploadResponse = fileStorageService.uploadFile(
                newFileContent,
                plan.serverFileName(),
                plan.format().mimeType,
                plan.pathPrefix());

        boolean[] cleanupRegistered = { false };
        try {
            return StorageTransactionCleanup.inTransaction(transactionTemplate,
                    () -> saveRegeneration(id, plan, uploadResponse, cleanupRegistered));
        } catch (RuntimeException e) {
            // Failed before the outcome-based cleanup was registered (e.g. the document changed meanwhile, or the
            // transaction could not start): nothing else will remove the object.
            if (!cleanupRegistered[0]) {
                deleteQuietly(id, uploadResponse.storageKey(), "uploaded but not kept");
            }
            throw e;
        }
    }

    private record RegenerationPlan(RegenerationFormat format, String serverFileName, String pathPrefix) {
    }

    /** The short write transaction of {@link #regenerate}: re-reads the document, so a concurrent change is seen. */
    private GeneratedDocumentResponse saveRegeneration(UUID id, RegenerationPlan plan,
            FileUploadResponse uploadResponse, boolean[] cleanupRegistered) {
        GeneratedDocument doc = getOrThrow(id);
        if (!REGENERATABLE_STATUSES.contains(doc.getStatus())) {
            throw new ConflictException("Cannot regenerate document with status: " + doc.getStatus());
        }

        String oldVersion = doc.getDocumentVersion();
        String oldFileName = doc.getFileName();
        String previousKey = doc.getStorageKey();

        doc.setFileName(plan.serverFileName());
        doc.setStorageKey(uploadResponse.storageKey());
        doc.setFileSize(uploadResponse.size());
        doc.setMimeType(plan.format().mimeType);
        doc.bumpMinorVersion();

        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "REGENERATE",
                "Version: " + oldVersion + ", File: " + oldFileName,
                "Version: " + saved.getDocumentVersion() + ", File: " + saved.getFileName());

        log.info("Document regenerated: {} ({} → {})",
                saved.getDocumentNumber(), oldVersion, saved.getDocumentVersion());
        GeneratedDocumentResponse response = mapper.toResponse(saved);

        // Last: from here on a rollback deletes the new object and a commit deletes the replaced one.
        cleanUpReplacedFileAfterCompletion(id, previousKey, uploadResponse.storageKey());
        cleanupRegistered[0] = true;
        return response;
    }

    /**
     * Keeps storage in step with the regenerate's outcome, best-effort: once it commits, the file it replaced is
     * deleted (only a server-generated key other than the new one, never a placeholder or foreign value); if it rolls
     * back (e.g. a concurrent change won the write), the file it uploaded is deleted and the document keeps its own.
     * Nothing is deleted before the outcome is known. Without a transaction the save is final, so the replaced file
     * goes at once.
     */
    private void cleanUpReplacedFileAfterCompletion(UUID id, String previousKey, String newKey) {
        Runnable deleteReplaced = () -> {
            if (previousKey != null && !previousKey.equals(newKey)
                    && GeneratedDocumentStorageKeys.isGenerated(previousKey)) {
                deleteQuietly(id, previousKey, "replaced");
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteReplaced.run();
                }

                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        deleteQuietly(id, newKey, "uploaded but not kept");
                    }
                }
            });
        } else {
            deleteReplaced.run();
        }
    }

    private void deleteQuietly(UUID id, String key, String what) {
        try {
            fileStorageService.deleteFile(key);
            log.info("Deleted the {} file of document {}", what, id);
        } catch (Exception e) {
            log.warn("Could not delete the {} file of document {}: {}", what, id, e.getClass().getSimpleName());
        }
    }

    /**
     * Moves a DRAFT or FAILED document to PROCESSING so its generation can be queued again. The caller must queue
     * the generation message in the same transaction: if that fails, this change rolls back and the document is
     * never left falsely PROCESSING. The flush below makes a concurrent requeue of the same document fail here
     * (optimistic lock) instead of queueing a second generation.
     *
     * @return the saved document; its template version, selections, runtime values and identity are untouched
     */
    @Transactional
    public GeneratedDocument requeueForGeneration(UUID id, String userId) {
        GeneratedDocument doc = getOrThrow(id);
        GeneratedDocument.DocumentStatus old = doc.getStatus();
        if (old != GeneratedDocument.DocumentStatus.DRAFT && old != GeneratedDocument.DocumentStatus.FAILED) {
            throw new ConflictException("Cannot requeue document with status: " + old);
        }
        if (doc.getTemplateVersion() == null) {
            throw new ConflictException("No template version associated with document " + id);
        }

        // FAILED goes back to DRAFT and then into generation, both steps allowed by the normal transition table.
        if (old == GeneratedDocument.DocumentStatus.FAILED) {
            validateStatusTransition(old, GeneratedDocument.DocumentStatus.DRAFT);
        }
        validateStatusTransition(GeneratedDocument.DocumentStatus.DRAFT, GeneratedDocument.DocumentStatus.PROCESSING);

        doc.setStatus(GeneratedDocument.DocumentStatus.PROCESSING);
        doc.setGenerationStatus(GenerationStatus.QUEUED);
        doc.setGenerationError(null);
        doc.setGenerationAttempts(doc.getGenerationAttempts() + 1); // a new attempt: older deliveries become stale
        // The old file no longer counts as generated: the worker's existing-file shortcut (PROCESSING + file size +
        // existing generated key) must not complete a requeued document without rendering. storageKey/fileName stay;
        // a successful generation replaces them.
        doc.setFileSize(null);
        doc.setUpdatedBy(userId);
        GeneratedDocument saved;
        try {
            saved = repository.saveAndFlush(doc);
        } catch (org.springframework.dao.OptimisticLockingFailureException e) {
            throw new ConflictException("Document is already being requeued: " + id, e);
        }

        auditLogService.logAction("GeneratedDocument", id.toString(), "REQUEUE", old.name(),
                GeneratedDocument.DocumentStatus.PROCESSING.name());
        return saved;
    }

    /**
     * Records that the generation of a document has been queued (its outbox message is being written) as a new
     * generation attempt.
     *
     * @return the attempt the queued message must carry
     */
    @Transactional
    public int markGenerationQueued(UUID id) {
        GeneratedDocument doc = getOrThrow(id);
        doc.setGenerationStatus(GenerationStatus.QUEUED);
        doc.setGenerationError(null);
        doc.setGenerationAttempts(doc.getGenerationAttempts() + 1);
        repository.save(doc);
        return doc.getGenerationAttempts();
    }

    /**
     * Marks a document whose generation failed as FAILED, keeping the error for diagnosis. Only a PROCESSING document
     * still on {@code attempt} is touched, so a retried or duplicated call cannot produce a second transition and a
     * late failure of an earlier attempt cannot fail a newer one.
     *
     * @param attempt the generation attempt that failed (its message's)
     * @return true when the document was moved to FAILED, false when it was no longer PROCESSING on that attempt
     */
    @Transactional
    public boolean markGenerationFailed(UUID id, int attempt, String error) {
        GeneratedDocument doc = getOrThrow(id);
        if (doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING || doc.getGenerationAttempts() != attempt) {
            return false;
        }
        doc.setStatus(GeneratedDocument.DocumentStatus.FAILED);
        doc.setGenerationStatus(GenerationStatus.FAILED);
        doc.setGenerationError(error != null && error.length() > 1000 ? error.substring(0, 1000) : error);
        doc.setUpdatedBy("system");
        repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE",
                GeneratedDocument.DocumentStatus.PROCESSING.name(), GeneratedDocument.DocumentStatus.FAILED.name());
        return true;
    }

    @Transactional
    public GeneratedDocumentResponse updateStatus(UUID id, GeneratedDocument.DocumentStatus newStatus, String userId) {
        GeneratedDocument doc = getOrThrow(id);
        GeneratedDocument.DocumentStatus old = doc.getStatus();
        validateStatusTransition(old, newStatus);

        doc.setStatus(newStatus);
        doc.setUpdatedBy(userId);
        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE",
                old.name(), newStatus.name());

        return mapper.toResponse(saved);
    }

    private java.util.Optional<TemplateVersion> defaultTemplateVersion(DocumentType documentType, String format) {
        Template template = documentType.getDefaultTemplate();
        if (template == null || !template.isActive() || !format.equalsIgnoreCase(template.getFormat())) {
            return java.util.Optional.empty();
        }
        TemplateVersion published = template.getPublishedVersion();
        return published != null && "PUBLISHED".equals(published.getStatus().name())
                ? java.util.Optional.of(published) : java.util.Optional.empty();
    }

    private Shipment resolveShipment(UUID shipmentId) {
        if (shipmentId == null) {
            return null;
        }
        // Locked: link changes on one shipment run one at a time (spec 009 FR-013 locking protocol)
        return shipmentRepository.findByIdForUpdate(shipmentId)
                .filter(Shipment::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));
    }

    /**
     * One-way: stops the document following its source records. The data it
     * currently resolves to is copied into the snapshot and used from then on.
     */
    @Transactional
    public GeneratedDocumentResponse unsync(UUID id) {
        GeneratedDocument doc = getOrThrow(id);
        requireUnsyncable(doc);
        if (!doc.isSynced()) {
            throw new ConflictException("Document is already unsynced: " + doc.getDocumentNumber());
        }

        doc.setDataSnapshot(documentDataResolver.resolve(doc));
        doc.setSynced(false);
        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "UNSYNC", "synced=true", "synced=false");
        log.info("Document unsynced: {}", saved.getDocumentNumber());
        return mapper.toResponse(saved);
    }

    /**
     * Bulk path (spec 011): stores a snapshot composed by the caller on a just-created DRAFT document, which stops
     * following its source records, and marks it bulk-generated. Unlike {@link #unsync} nothing is resolved here.
     */
    @Transactional
    public GeneratedDocumentResponse freezeWithSnapshot(UUID id, List<TableData> snapshot) {
        GeneratedDocument doc = getOrThrow(id);
        if (doc.getStatus() != GeneratedDocument.DocumentStatus.DRAFT || !doc.isSynced()) {
            throw new ConflictException("Only a new, synced draft can be frozen with a snapshot: "
                    + doc.getDocumentNumber());
        }

        doc.setDataSnapshot(snapshot);
        doc.setSynced(false);
        doc.setBulkGenerated(true);
        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "UNSYNC", "synced=true", "synced=false");
        return mapper.toResponse(saved);
    }

    /**
     * Bulk path (spec 011): an explicit retry replaces the snapshot of a FAILED bulk-generated document with one the
     * caller recomposed from current data. Any other document is refused, so a hand-made or edited snapshot is
     * never overwritten.
     */
    @Transactional
    public GeneratedDocumentResponse replaceBulkSnapshot(UUID id, List<TableData> snapshot) {
        GeneratedDocument doc = getOrThrow(id);
        if (doc.getStatus() != GeneratedDocument.DocumentStatus.FAILED || doc.isSynced()
                || !doc.isBulkGenerated()) {
            throw new ConflictException("Only a failed, unsynced bulk-generated document can have its snapshot "
                    + "replaced: " + doc.getDocumentNumber());
        }

        documentDataResolver.requireRegisteredTables(snapshot);

        Object before = DocumentDataAuditSummary.ofSnapshot(doc.getDataSnapshot());
        doc.setDataSnapshot(snapshot);
        GeneratedDocument saved = repository.save(doc);
        auditLogService.logAction("GeneratedDocument", id.toString(), "SNAPSHOT_UPDATE", before,
                DocumentDataAuditSummary.ofSnapshot(snapshot));
        return mapper.toResponse(saved);
    }

    /** What the document renders from right now: live data while synced, the frozen snapshot after. */
    @Transactional(readOnly = true)
    public List<TableData> getData(UUID id) {
        GeneratedDocument doc = getOrThrow(id);
        if (doc.isSynced()) {
            return documentDataResolver.resolve(doc);
        }
        return doc.getDataSnapshot() != null ? doc.getDataSnapshot() : List.of();
    }

    public List<TableData> getSnapshot(UUID id) {
        GeneratedDocument doc = getOrThrow(id);
        if (doc.isSynced()) {
            throw new ConflictException("Document is synced and has no snapshot: " + doc.getDocumentNumber());
        }
        return doc.getDataSnapshot();
    }

    /** Replaces the frozen snapshot of an unsynced document. Source records are untouched. */
    @Transactional
    public GeneratedDocumentResponse updateSnapshot(UUID id, List<TableData> snapshot) {
        GeneratedDocument doc = getOrThrow(id);
        requireEditable(doc, "edit the snapshot of");
        if (doc.isSynced()) {
            throw new ConflictException(
                    "Document is synced; unsync it before editing its data: " + doc.getDocumentNumber());
        }

        documentDataResolver.requireRegisteredTables(snapshot);

        // Audit what changed without copying document contents into the log: table row counts and a digest.
        Object before = DocumentDataAuditSummary.ofSnapshot(doc.getDataSnapshot());
        doc.setDataSnapshot(snapshot);
        GeneratedDocument saved = repository.save(doc);
        auditLogService.logAction("GeneratedDocument", id.toString(), "SNAPSHOT_UPDATE", before,
                DocumentDataAuditSummary.ofSnapshot(snapshot));
        return mapper.toResponse(saved);
    }

    /** Replaces the values typed in for the document's {{runtime:...}} tokens. */
    @Transactional
    public GeneratedDocumentResponse updateRuntimeValues(UUID id, java.util.Map<String, String> values) {
        GeneratedDocument doc = getOrThrow(id);
        requireEditable(doc, "edit the typed values of");
        if (values == null) {
            throw new BadRequestException("Runtime values are required.");
        }

        // Audit the keys and a digest, not the typed values themselves.
        Object before = DocumentDataAuditSummary.ofRuntimeValues(doc.getRuntimeValues());
        doc.setRuntimeValues(values);
        GeneratedDocument saved = repository.save(doc);
        auditLogService.logAction("GeneratedDocument", id.toString(), "RUNTIME_VALUES_UPDATE", before,
                DocumentDataAuditSummary.ofRuntimeValues(values));
        return mapper.toResponse(saved);
    }

    /**
     * BR-003 / spec 009 FR-010: snapshot and typed-value edits only while the document is a draft or failed. Every
     * other state (PROCESSING, COMPLETED, PENDING_APPROVAL, APPROVED, ISSUED, SENT, PAID, ...) is refused.
     */
    private static final Set<GeneratedDocument.DocumentStatus> DATA_EDITABLE_STATUSES = java.util.EnumSet.of(
            GeneratedDocument.DocumentStatus.DRAFT,
            GeneratedDocument.DocumentStatus.FAILED);

    private void requireEditable(GeneratedDocument doc, String action) {
        if (!DATA_EDITABLE_STATUSES.contains(doc.getStatus())) {
            throw new ConflictException("Cannot " + action + " document with status: " + doc.getStatus());
        }
    }

    /**
     * Unsyncing freezes the data the document currently renders; it edits nothing. The contract (spec 009
     * FR-009 and the unsync endpoint row) gives it no status rule of its own, so the rule it always had stays:
     * refused only once the document is issued, archived or cancelled.
     */
    private void requireUnsyncable(GeneratedDocument doc) {
        if (doc.getStatus() == GeneratedDocument.DocumentStatus.ISSUED
                || doc.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED
                || doc.getStatus() == GeneratedDocument.DocumentStatus.CANCELLED) {
            throw new ConflictException("Cannot unsync document with status: " + doc.getStatus());
        }
    }
}
