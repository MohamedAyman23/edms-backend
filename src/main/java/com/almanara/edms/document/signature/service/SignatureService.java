package com.almanara.edms.document.signature.service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.signature.dto.SignatureResponse;
import com.almanara.edms.document.signature.dto.UpdateSignatureRequest;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.mapper.SignatureMapper;
import com.almanara.edms.document.signature.repository.SignatureRepository;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class SignatureService
        extends AbstractCrudService<Signature, UUID, SignatureResponse, UpdateSignatureRequest> {

    private static final String SIGNATURE_FOLDER = "signatures";

    private final SignatureRepository repository;
    private final SignatureMapper mapper;
    private final FileStorageService fileStorageService;
    private final AuditLogService auditLogService;

    // ==================== AbstractCrudService hooks ====================

    @Override
    protected BaseRepository<Signature, UUID> repository() {
        return repository;
    }

    @Override
    protected SignatureMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Signature";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("label", "ownerUsername", "defaultSignature");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("label");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("label", "createdAt", "updatedAt");
    }

    // ==================== Base create() is intentionally disabled ====================
    // The base AbstractCrudService.create(REQ) cannot create a Signature because
    // the image is a file, and the DB enforces storage_key NOT NULL. Callers
    // must use create(String, boolean, MultipartFile) below — which is what the
    // SignatureController does.

    @Override
    @Transactional
    public SignatureResponse create(UpdateSignatureRequest request) {
        throw new UnsupportedOperationException(
                "Signature creation requires an image file — " +
                "use POST /api/v1/signatures with multipart/form-data.");
    }

    // ==================== Create (multipart) ====================

    @Transactional
    public SignatureResponse create(String label, boolean setAsDefault, MultipartFile file) {
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("Label is required.");
        }
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Signature image is required.");
        }
        String mime = file.getContentType();
        if (mime == null
                || !(mime.equalsIgnoreCase("image/png") || mime.equalsIgnoreCase("image/jpeg"))) {
            throw new IllegalArgumentException("Signature must be a PNG or JPEG image.");
        }

        // FileStorageService.uploadFile(MultipartFile, pathPrefix) handles file-size
        // validation, sanitized UUID-suffixed naming, and the actual R2 upload.
        FileUploadResponse upload = fileStorageService.uploadFile(file, SIGNATURE_FOLDER);

        String owner = currentUsername();

        Signature entity = new Signature();
        entity.setLabel(label);
        entity.setStorageKey(upload.storageKey());
        entity.setMimeType(upload.contentType());
        entity.setFileSize(upload.size());
        entity.setOwnerUsername(owner);
        entity.setDefaultSignature(setAsDefault);

        if (setAsDefault) {
            // Partial unique index means we must clear the previous default
            // BEFORE setting the new one in the same transaction.
            repository.clearOtherDefaults(owner, null);
        }

        Signature saved = repository.save(entity);
        auditLogService.logAction("Signature", saved.getId().toString(), "CREATE", null, label);
        log.info("Signature created: id={}, owner={}", saved.getId(), owner);

        return toResponseWithUrl(saved);
    }

    // ==================== Update (rename only) ====================

    @Override
    @Transactional
    public SignatureResponse update(UUID id, UpdateSignatureRequest request) {
        String owner = currentUsername();

        Signature existing = repository.findByIdAndOwnerUsernameAndActiveTrue(id, owner)
                .orElseThrow(() -> ResourceNotFoundException.of("Signature", id));

        existing.setLabel(request.label());
        Signature saved = repository.save(existing);

        auditLogService.logAction("Signature", id.toString(), "UPDATE", null, request.label());
        return toResponseWithUrl(saved);
    }

    // ==================== Set default ====================

    @Transactional
    public SignatureResponse setAsDefault(UUID id) {
        String owner = currentUsername();

        Signature sig = repository.findByIdAndOwnerUsernameAndActiveTrue(id, owner)
                .orElseThrow(() -> ResourceNotFoundException.of("Signature", id));

        repository.clearOtherDefaults(owner, id);
        sig.setDefaultSignature(true);
        Signature saved = repository.save(sig);

        auditLogService.logAction("Signature", id.toString(), "SET_DEFAULT", null, sig.getLabel());
        return toResponseWithUrl(saved);
    }

    // ==================== Soft delete / purge ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        String owner = currentUsername();

        Signature sig = repository.findByIdAndOwnerUsernameAndActiveTrue(id, owner)
                .orElseThrow(() -> ResourceNotFoundException.of("Signature", id));

        sig.setActive(false);
        // Drop the default flag so we don't leave a dangling "default"
        // pointing at an inactive row.
        sig.setDefaultSignature(false);
        repository.save(sig);

        auditLogService.logAction("Signature", id.toString(), "DELETE", sig.getLabel(), null);
    }

    @Override
    @Transactional
    public void purge(UUID id) {
        String owner = currentUsername();

        Signature sig = repository.findById(id)
                .filter(s -> s.getOwnerUsername().equals(owner))
                .orElseThrow(() -> ResourceNotFoundException.of("Signature", id));

        if (sig.isActive()) {
            throw new IllegalStateException(
                    "Signature must be soft-deleted before it can be purged: " + id);
        }

        try {
            fileStorageService.deleteFile(sig.getStorageKey());
        } catch (Exception e) {
            // Storage deletes are best-effort — an orphan blob is preferable
            // to blocking the DB cleanup if R2 is temporarily unreachable.
            log.warn("Failed to delete signature image from storage: {}", e.getMessage());
            throw new IllegalStateException(
                    "Failed to delete signature image from storage: " + e.getMessage(), e);
            
        }

        repository.delete(sig);
        repository.flush();

        auditLogService.logAction("Signature", id.toString(), "PURGE", sig.getLabel(), null);
    }

    // ==================== Owner-scoped reads ====================

    @Transactional(readOnly = true)
    public List<SignatureResponse> listMine() {
        return repository.findByOwnerUsernameAndActiveTrueOrderByCreatedAtDesc(currentUsername())
                .stream()
                .map(this::toResponseWithUrl)
                .toList();
    }

    /**
     * Resolves the signature to stamp on a generated document. Used by the
     * generation worker (no owner filter — the worker doesn't run under a
     * user's security context). Returns {@code null} if the id is null or
     * the signature has been soft-deleted.
     */
    @Transactional(readOnly = true)
    public Signature resolveForStamping(UUID signatureId) {
        if (signatureId == null) {
            return null;
        }
        return repository.findById(signatureId)
                .filter(signature -> signature.isActive() && signature.getStorageKey() != null)
                .orElse(null);
    }

    // ==================== Helpers ====================

    private SignatureResponse toResponseWithUrl(Signature entity) {
        SignatureResponse base = mapper.toResponse(entity);
        String url = fileStorageService.getFileUrl(entity.getStorageKey());
        return new SignatureResponse(
                base.id(),
                base.label(),
                base.storageKey(),
                url,
                base.mimeType(),
                base.fileSize(),
                base.defaultSignature(),
                base.ownerUsername(),
                base.active(),
                base.createdAt(),
                base.updatedAt(),
                base.createdBy(),
                base.updatedBy());
    }

    private String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null || "anonymousUser".equals(auth.getName())) {
            throw new IllegalStateException("No authenticated user in context.");
        }
        return auth.getName().toLowerCase(Locale.ROOT);
    }
}