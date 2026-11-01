package com.almanara.edms.document.signature.service;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.dto.PageResponse;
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
import com.almanara.edms.file.service.StorageTransactionCleanup;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class SignatureService
        extends AbstractCrudService<Signature, UUID, SignatureResponse, UpdateSignatureRequest> {

    private static final String SIGNATURE_FOLDER = "signatures";

    /**
     * Hard cap on page size. Prevents a client from requesting
     * ?size=100000, exhausting memory and inflating the Redis cache
     * entry. Anything larger is silently clamped.
     */
    private static final int MAX_PAGE_SIZE = 100;

    private final SignatureRepository repository;
    private final SignatureMapper mapper;
    private final FileStorageService fileStorageService;
    private final AuditLogService auditLogService;

    /** For the short transaction around the storage call; null (work runs as is) when built without a container. */
    private TransactionTemplate transactionTemplate;

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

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

    /**
     * Not one big transaction: the image is uploaded with no database connection held, then a short transaction
     * saves the row. If that fails, the image just uploaded is deleted (best-effort).
     */
    public SignatureResponse create(String label, boolean setAsDefault, MultipartFile file) {
        if (label == null || label.isBlank()) {
            throw new BadRequestException("Label is required.");
        }
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Signature image is required.");
        }
        // The real type from the content's magic bytes, not the client's claim.
        String mime;
        try {
            mime = fileStorageService.detectContentType(file);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Signature must be a PNG or JPEG image.");
        }
        if (mime == null
                || !(mime.equalsIgnoreCase("image/png") || mime.equalsIgnoreCase("image/jpeg"))) {
            throw new BadRequestException("Signature must be a PNG or JPEG image.");
        }
        // The declared type is only a claim: the bytes must be a PNG/JPEG of that type and of a sane size.
        byte[] content;
        try {
            content = file.getBytes();
        } catch (java.io.IOException e) {
            throw new BadRequestException("Signature image could not be read.");
        }
        SignatureImageValidator.validate(content, mime);

        // FileStorageService.uploadFile(MultipartFile, pathPrefix) handles file-size
        // validation, sanitized UUID-suffixed naming, and the actual R2 upload.
        String owner = currentUsername();
        FileUploadResponse upload = fileStorageService.uploadFile(file, SIGNATURE_FOLDER);

        boolean[] cleanupRegistered = { false };
        try {
            return StorageTransactionCleanup.inTransaction(transactionTemplate,
                    () -> saveCreated(label, setAsDefault, owner, upload, cleanupRegistered));
        } catch (RuntimeException e) {
            // Failed before the rollback cleanup was registered (e.g. the transaction could not start).
            if (!cleanupRegistered[0]) {
                try {
                    fileStorageService.deleteFile(upload.storageKey());
                } catch (Exception cleanupFailure) {
                    log.warn("Could not delete the uploaded signature image after a failed create ({})",
                            cleanupFailure.getClass().getSimpleName());
                }
            }
            throw e;
        }
    }

    /** The short write transaction of {@link #create(String, boolean, MultipartFile)}. */
    private SignatureResponse saveCreated(String label, boolean setAsDefault, String owner, FileUploadResponse upload,
            boolean[] cleanupRegistered) {
        // First, so any failure below (including the commit) deletes the image on rollback.
        StorageTransactionCleanup.deleteOnRollback(fileStorageService, upload.storageKey(), "signature image");
        cleanupRegistered[0] = true;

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

        // Owner-scoped: signatures are personal data. Even an ADMIN
        // with SIGNATURE_PURGE cannot purge another user's signature
        // through this API — the permission gate restricts WHO can
        // call it, but the ownership filter restricts WHAT they can
        // touch. 404 (not 403) so a guessed UUID doesn't confirm
        // existence.
        Signature sig = repository.findByIdAndOwnerUsername(id, owner)
                .orElseThrow(() -> ResourceNotFoundException.of("Signature", id));

        if (sig.isActive()) {
            throw new ConflictException(
                    "Signature must be soft-deleted before it can be purged: " + id);
        }

        repository.delete(sig);
        repository.flush();

        auditLogService.logAction("Signature", id.toString(), "PURGE", sig.getLabel(), null);

        // Last, so the object is deleted only after every database step succeeded: a failure above rolls
        // the transaction back with the object still in place, and a failure here rolls it back too.
        try {
            fileStorageService.deleteFile(sig.getStorageKey());
        } catch (Exception e) {
            log.warn("Failed to delete signature image from storage ({})", e.getClass().getSimpleName());
            throw new ConflictException("Failed to delete signature image from storage.", e);
        }
    }

    // ==================== Owner-scoped reads ====================

    /**
     * Paginated active-signature listing for the caller.
     *
     * The Sort is FORCED here (not taken from the client) so the
     * Redis cache key stays deterministic — a client passing
     * ?sort=label would otherwise fragment the cache and, worse,
     * could sort on a column with no index.
     *
     * Page size is clamped to MAX_PAGE_SIZE.
     */
    @Transactional(readOnly = true)
    public PageResponse<SignatureResponse> listMine(Pageable pageable) {
        String owner = currentUsername();
        Pageable safe = sanitizePageable(pageable, Sort.by(Sort.Direction.DESC, "createdAt"));

        Page<Signature> page = repository.findByOwnerUsernameAndActiveTrue(owner, safe);
        return PageResponse.from(page.map(this::toResponseWithUrl));
    }

    /**
     * Paginated trash bin. Owner-scoped — returns only the CALLER'S
     * soft-deleted signatures, never another user's. Signatures are
     * personal data and must not be enumerable by anyone else, not
     * even administrators. Sort is forced to updatedAt DESC so the
     * most recently deleted signature appears first on page 0.
     */
    @Transactional(readOnly = true)
    public PageResponse<SignatureResponse> listDeleted(Pageable pageable) {
        String owner = currentUsername();
        Pageable safe = sanitizePageable(pageable, Sort.by(Sort.Direction.DESC, "updatedAt"));

        Page<Signature> page = repository.findByOwnerUsernameAndActiveFalse(owner, safe);
        return PageResponse.from(page.map(this::toResponseWithUrl));
    }

    /**
     * Owner-scoped fetch without the active filter — the owner can
     * still see their own soft-deleted signature's image (needed
     * for the trash bin UI). Another user's signature always 404s,
     * regardless of active state. Used by the /{id}/image proxy
     * endpoint.
     */
    @Transactional(readOnly = true)
    public Signature getOwnedOrThrow(UUID id) {
        String owner = currentUsername();
        return repository.findByIdAndOwnerUsername(id, owner)
                .orElseThrow(() -> ResourceNotFoundException.of("Signature", id));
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

    /**
     * Owner-scoped variant of {@link #resolveForStamping(UUID)} for signatures that a user supplies
     * per generation (request override, {@code _signatureId}). Only the owner's own active signature
     * is returned; a foreign, inactive or missing signature yields {@code null}, so a guessed UUID
     * does not confirm existence.
     */
    @Transactional(readOnly = true)
    public Signature resolveForStamping(UUID signatureId, String ownerUsername) {
        if (signatureId == null || ownerUsername == null || ownerUsername.isBlank()) {
            return null;
        }
        return repository.findByIdAndOwnerUsernameAndActiveTrue(signatureId,
                ownerUsername.trim().toLowerCase(Locale.ROOT))
                .filter(signature -> signature.isActive() && signature.getStorageKey() != null)
                .orElse(null);
    }

    // ==================== Helpers ====================

    /**
     * Clamps page size and forces the Sort so the cache key is
     * deterministic and no unindexed column can be sorted on.
     * A client's ?sort= is deliberately ignored.
     */
    private Pageable sanitizePageable(Pageable pageable, Sort forcedSort) {
        int size = Math.min(pageable.getPageSize(), MAX_PAGE_SIZE);
        return PageRequest.of(pageable.getPageNumber(), size, forcedSort);
    }

    private SignatureResponse toResponseWithUrl(Signature entity) {
        SignatureResponse base = mapper.toResponse(entity);
        // Relative path, not an absolute R2 URL. The frontend already knows
        // its API base (via nginx reverse proxy or axios baseURL), so this
        // works identically in dev, staging, and prod without config.
        String url = "/api/v1/signatures/" + entity.getId() + "/image";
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
            throw new ConflictException("No authenticated user in context.");
        }
        return auth.getName().toLowerCase(Locale.ROOT);
    }
}