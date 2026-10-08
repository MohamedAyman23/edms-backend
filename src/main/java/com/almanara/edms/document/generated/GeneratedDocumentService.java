package com.almanara.edms.document.generated;

import java.util.List;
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
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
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

    @Override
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
                .orElseThrow(() -> new IllegalStateException(
                        "No published template found for format: " + format + ". Please publish a template first."));

        UUID templateVersionId = templateVersion.getId();
        log.info("Using template version ID: {} for format: {}", templateVersionId, format);

        // Generate document number
        String documentNumber = request.documentNumber();
        if (documentNumber == null || documentNumber.isBlank()) {
            documentNumber = numberingService.generateNextNumber(documentType.getCode());
            log.debug("Auto-generated document number: {}", documentNumber);
        }

        if (repository.existsByDocumentNumber(documentNumber)) {
            throw new DuplicateResourceException("Document number already exists: " + documentNumber);
        }

        GeneratedDocument doc = mapper.toEntity(request);
        doc.setDocumentNumber(documentNumber);
        doc.setDocumentType(documentType);
        doc.setTemplateVersion(templateVersion);   // critical
        doc.setShipment(resolveShipment(request.shipmentId()));
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);

        if (request.fileName() == null || request.fileName().isBlank()) {
            doc.setFileName(documentNumber + (format.equals("PDF") ? ".pdf" : ".xlsx"));
        }
        if (request.storageKey() == null || request.storageKey().isBlank()) {
            doc.setStorageKey("documents/pending/" + documentNumber + (format.equals("PDF") ? ".pdf" : ".xlsx"));
        }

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
            throw new IllegalStateException(
                    "Failed to persist template_version_id. Check entity mapping. Document ID: " + saved.getId());
        }

        log.info("Generated document created: {} (template version: {})",
                saved.getDocumentNumber(), templateVersion.getVersionNumber());

        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public GeneratedDocumentResponse update(UUID id, GeneratedDocumentRequest request) {
        log.debug("Updating generated document: {}", id);

        GeneratedDocument existing = getOrThrow(id);

        if (existing.getStatus() == GeneratedDocument.DocumentStatus.ISSUED ||
                existing.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED ||
                existing.getStatus() == GeneratedDocument.DocumentStatus.CANCELLED) {
            throw new IllegalStateException("Cannot update document with status: " + existing.getStatus());
        }

        if (!request.documentTypeId().equals(existing.getDocumentType().getId())) {
            throw new IllegalArgumentException("Document type cannot be changed after creation.");
        }

        mapper.updateEntityFromRequest(request, existing);
        // An omitted shipmentId leaves the link alone. Re-pointing is only meaningful
        // while synced: an unsynced document renders from its frozen snapshot.
        if (request.shipmentId() != null) {
            if (!existing.isSynced()) {
                throw new IllegalStateException(
                        "Document is unsynced and renders from its snapshot; its shipment can no longer change.");
            }
            existing.setShipment(resolveShipment(request.shipmentId()));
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
            throw new IllegalStateException("Cannot delete document with status: " + doc.getStatus() +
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
            throw new IllegalArgumentException("Invalid status: " + newStatus);
        }

        validateStatusTransition(oldStatus, targetStatus);
        doc.setStatus(targetStatus);
        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "STATUS_CHANGE",
                oldStatus.name(), targetStatus.name());

        log.info("Document status changed: {} ({} → {})",
                saved.getDocumentNumber(), oldStatus, targetStatus);
        return mapper.toResponse(saved);
    }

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

        // Determine format folder from mimeType
        String formatFolder = "application/pdf".equalsIgnoreCase(mimeType) ? "pdf" : "excel";
        String pathPrefix = "generated/" + formatFolder + "/" + doc.getDocumentType().getCode().toLowerCase();

        FileUploadResponse uploadResponse = fileStorageService.uploadFile(
                newFileContent,
                newFileName != null ? newFileName : doc.getFileName(),
                mimeType,
                pathPrefix);

        doc.setFileName(uploadResponse.fileName());
        doc.setStorageKey(uploadResponse.storageKey());
        doc.setFileSize(uploadResponse.size());
        doc.setMimeType(mimeType);
        doc.bumpMinorVersion();

        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "REGENERATE",
                "Version: " + oldVersion + ", File: " + oldFileName,
                "Version: " + saved.getDocumentVersion() + ", File: " + saved.getFileName());

        log.info("Document regenerated: {} ({} → {})",
                saved.getDocumentNumber(), oldVersion, saved.getDocumentVersion());
        return mapper.toResponse(saved);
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
        return shipmentRepository.findById(shipmentId)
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
        requireEditable(doc, "unsync");
        if (!doc.isSynced()) {
            throw new IllegalStateException("Document is already unsynced: " + doc.getDocumentNumber());
        }

        doc.setDataSnapshot(documentDataResolver.resolve(doc));
        doc.setSynced(false);
        GeneratedDocument saved = repository.save(doc);

        auditLogService.logAction("GeneratedDocument", id.toString(), "UNSYNC", "synced=true", "synced=false");
        log.info("Document unsynced: {}", saved.getDocumentNumber());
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
            throw new IllegalStateException("Document is synced and has no snapshot: " + doc.getDocumentNumber());
        }
        return doc.getDataSnapshot();
    }

    /** Replaces the frozen snapshot of an unsynced document. Source records are untouched. */
    @Transactional
    public GeneratedDocumentResponse updateSnapshot(UUID id, List<TableData> snapshot) {
        GeneratedDocument doc = getOrThrow(id);
        requireEditable(doc, "edit the snapshot of");
        if (doc.isSynced()) {
            throw new IllegalStateException(
                    "Document is synced; unsync it before editing its data: " + doc.getDocumentNumber());
        }

        doc.setDataSnapshot(snapshot);
        GeneratedDocument saved = repository.save(doc);
        auditLogService.logAction("GeneratedDocument", id.toString(), "SNAPSHOT_UPDATE", null, null);
        return mapper.toResponse(saved);
    }

    /** Replaces the values typed in for the document's {{runtime:...}} tokens. */
    @Transactional
    public GeneratedDocumentResponse updateRuntimeValues(UUID id, java.util.Map<String, String> values) {
        GeneratedDocument doc = getOrThrow(id);
        requireEditable(doc, "edit the typed values of");
        doc.setRuntimeValues(values);
        return mapper.toResponse(repository.save(doc));
    }

    private void requireEditable(GeneratedDocument doc, String action) {
        if (doc.getStatus() == GeneratedDocument.DocumentStatus.ISSUED ||
                doc.getStatus() == GeneratedDocument.DocumentStatus.ARCHIVED ||
                doc.getStatus() == GeneratedDocument.DocumentStatus.CANCELLED) {
            throw new IllegalStateException("Cannot " + action + " document with status: " + doc.getStatus());
        }
    }
}
