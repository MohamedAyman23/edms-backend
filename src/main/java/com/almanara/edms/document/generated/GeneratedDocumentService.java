package com.almanara.edms.document.generated;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.InvalidStateTransitionException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Service for managing GeneratedDocument entities.
 * Audit logging is handled centrally by AuditAspect for CRUD operations.
 * Business events (changeStatus, regenerate, updateStatus) keep manual audit
 * calls.
 *
 * <p>
 * Key design decisions:
 * <ul>
 * <li><b>Document Number:</b> auto‑generated via NumberingService, unique
 * across ALL records.</li>
 * <li><b>Number generation:</b> happens AFTER validation (document type exists,
 * etc.)</li>
 * <li><b>Document Type:</b> immutable after creation, same as documentNumber –
 * the number is
 * generated from the document type's own numbering sequence, so the two are
 * permanently
 * linked. update() rejects any request that tries to change
 * documentTypeId.</li>
 * <li><b>Reference guard:</b> no active references from other entities (child
 * DocumentSelection is soft‑deleted with parent).</li>
 * <li><b>Status transitions:</b> validated via state machine.</li>
 * </ul>
 */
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

    // ==================== BASE CLASS OVERRIDES ====================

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
        return Set.of(
                "documentNumber",
                "status",
                "documentType.id",
                "documentType.code",
                "documentVersion",
                "createdAt",
                "updatedAt");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("documentNumber", "fileName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("documentNumber", "status", "documentVersion", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // DocumentSelection is a child – it is automatically soft‑deleted when the
    // parent is deleted.
    // No other entity references GeneratedDocument.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== PUBLIC WRAPPER ====================

    public GeneratedDocument getEntityOrThrow(UUID id) {
        return getOrThrow(id);
    }

    // ==================== PRIVATE HELPERS ====================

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
            case CANCELLED -> throw new InvalidStateTransitionException("Cannot transition from CANCELLED state.");
            case ARCHIVED -> throw new InvalidStateTransitionException("Cannot transition from ARCHIVED state.");
            default -> throw new InvalidStateTransitionException("Unknown status: " + current);
        }
    }

    /**
     * Generates a document number for the given document type.
     * This method is called ONLY after the document type has been validated to
     * exist.
     */
    private String generateDocumentNumber(DocumentType documentType) {
        return numberingService.generateNextNumber(documentType.getCode());
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public GeneratedDocumentResponse create(GeneratedDocumentRequest request) {
        log.debug("Creating new generated document");

        // 1. Validate that the document type exists (throws if not found)
        DocumentType documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(
                        () -> new ResourceNotFoundException("Document type not found: " + request.documentTypeId()));

        // 2. Determine document number – generate if not provided
        String documentNumber = request.documentNumber();
        if (documentNumber == null || documentNumber.isBlank()) {
            documentNumber = generateDocumentNumber(documentType);
            log.debug("Auto-generated document number: {}", documentNumber);
        }

        // 3. Defensive uniqueness check (sequence already guarantees uniqueness)
        if (repository.existsByDocumentNumber(documentNumber)) {
            throw new DuplicateResourceException("Document number already exists: " + documentNumber);
        }

        // 4. Build entity. documentType is intentionally left unmapped by
        // GeneratedDocumentMapper — set it here from the already-loaded,
        // already-validated entity rather than a transient stub.
        GeneratedDocument doc = mapper.toEntity(request);
        doc.setDocumentNumber(documentNumber);
        doc.setDocumentType(documentType);
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);

        if (request.fileName() == null || request.fileName().isBlank()) {
            doc.setFileName(documentNumber + ".pdf");
        }
        if (request.storageKey() == null || request.storageKey().isBlank()) {
            doc.setStorageKey("documents/pending/" + documentNumber + ".pdf");
        }

        // 5. Save
        GeneratedDocument saved = repository.save(doc);
        log.info("Generated document created: {}", saved.getDocumentNumber());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public GeneratedDocumentResponse update(UUID id, GeneratedDocumentRequest request) {
        log.debug("Updating generated document: {}", id);

        GeneratedDocument existing = getOrThrow(id);

        // Only allow updates if document is in a mutable state
        if (existing.getStatus() == GeneratedDocument.DocumentStatus.ISSUED ||
                existing.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED ||
                existing.getStatus() == GeneratedDocument.DocumentStatus.CANCELLED) {
            throw new IllegalStateException("Cannot update document with status: " + existing.getStatus());
        }

        // documentType cannot be changed after creation: documentNumber is
        // generated from the document type's own numbering sequence, so
        // reassigning the type without regenerating the number would leave
        // the number pointing at the wrong type's sequence. Reject loudly
        // rather than silently ignoring the field.
        if (!request.documentTypeId().equals(existing.getDocumentType().getId())) {
            throw new IllegalArgumentException(
                    "Document type cannot be changed after creation. Current: "
                            + existing.getDocumentType().getId() + ", requested: " + request.documentTypeId());
        }

        // documentNumber cannot be changed (it's the immutable identifier)
        // Only metadata fields (fileName, mimeType, etc.) can be updated via this
        // endpoint.
        // documentType is intentionally left unmapped by the mapper (see
        // validation above and GeneratedDocumentMapper) — existing already
        // holds the correct, unchanged, managed reference.
        mapper.updateEntityFromRequest(request, existing);
        GeneratedDocument saved = repository.save(existing);
        log.info("Generated document updated: {}", saved.getDocumentNumber());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting generated document: {}", id);
        GeneratedDocument doc = getOrThrow(id);

        // Check if document is in a state that allows soft-deletion
        if (doc.getStatus() == GeneratedDocument.DocumentStatus.ISSUED ||
                doc.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED) {
            throw new IllegalStateException("Cannot delete document with status: " + doc.getStatus() +
                    ". Issued or Archived documents cannot be deleted.");
        }

        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Generated document soft-deleted successfully: {}", doc.getDocumentNumber());
    }

    // ==================== STATUS CHANGE ====================

    @Transactional
    public GeneratedDocumentResponse changeStatus(UUID id, String newStatus) {
        log.debug("Changing document status: {} → {}", id, newStatus);
        GeneratedDocument doc = getOrThrow(id);
        GeneratedDocument.DocumentStatus oldStatus = doc.getStatus();
        GeneratedDocument.DocumentStatus targetStatus;

        try {
            targetStatus = GeneratedDocument.DocumentStatus.valueOf(newStatus.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid status: " + newStatus);
        }

        validateStatusTransition(oldStatus, targetStatus);
        doc.setStatus(targetStatus);
        GeneratedDocument saved = repository.save(doc);

        // Business event – keep manual audit
        auditLogService.logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE",
                oldStatus.name(), targetStatus.name());

        log.info("Document status changed: {} ({} → {})",
                saved.getDocumentNumber(), oldStatus, targetStatus);
        return mapper.toResponse(saved);
    }

    // ==================== REGENERATE ====================

    @Transactional
    public GeneratedDocumentResponse regenerate(UUID id, byte[] newFileContent, String newFileName, String mimeType) {
        log.debug("Regenerating document: {}", id);
        GeneratedDocument doc = getOrThrow(id);

        if (doc.getStatus() == GeneratedDocument.DocumentStatus.ISSUED ||
                doc.getStatus() == GeneratedDocument.DocumentStatus.CANCELLED ||
                doc.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED) {
            throw new IllegalStateException("Cannot regenerate document with status: " + doc.getStatus());
        }

        String oldVersion = doc.getDocumentVersion();
        String oldFileName = doc.getFileName();

        String pathPrefix = doc.getDocumentType().getCode().toLowerCase();
        FileUploadResponse uploadResponse = fileStorageService.uploadFile(
                newFileContent,
                newFileName != null ? newFileName : doc.getFileName(),
                mimeType,
                "documents/" + pathPrefix);

        doc.setFileName(uploadResponse.fileName());
        doc.setStorageKey(uploadResponse.storageKey());
        doc.setFileSize(uploadResponse.size());
        doc.setMimeType(mimeType);
        doc.bumpMinorVersion();

        GeneratedDocument saved = repository.save(doc);

        // Business event – keep manual audit
        auditLogService.logAction("GeneratedDocument", id.toString(), "REGENERATE",
                "Version: " + oldVersion + ", File: " + oldFileName,
                "Version: " + saved.getDocumentVersion() + ", File: " + saved.getFileName());

        log.info("Document regenerated: {} ({} → {})",
                saved.getDocumentNumber(), oldVersion, saved.getDocumentVersion());
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE STATUS (internal) ====================

    @Transactional
    public GeneratedDocumentResponse updateStatus(UUID id, GeneratedDocument.DocumentStatus newStatus, String userId) {
        GeneratedDocument doc = getOrThrow(id);
        GeneratedDocument.DocumentStatus old = doc.getStatus();
        validateStatusTransition(old, newStatus);

        doc.setStatus(newStatus);
        doc.setUpdatedBy(userId);
        GeneratedDocument saved = repository.save(doc);

        // Business event – keep manual audit
        auditLogService.logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE",
                old.name(), newStatus.name());

        return mapper.toResponse(saved);
    }
}