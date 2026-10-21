package com.almanara.edms.shipment.service;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.BadRequestException;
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
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.mapper.GovernmentFileMapper;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class GovernmentFileService
        extends AbstractCrudService<GovernmentFile, UUID, GovernmentFileResponse, GovernmentFileRequest> {

    private final GovernmentFileRepository repository;
    private final GovernmentFileMapper mapper;
    private final ShipmentRepository shipmentRepository;
    private final FileStorageService fileStorageService;

    private static final String GOV_FILES_BASE = "shipments/gov-files";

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
        return super.update(id, request);
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public GovernmentFileResponse uploadFile(UUID shipmentId, MultipartFile file, String description)
            throws IOException {
        Shipment shipment = activeShipment(shipmentId);

        String fileName = file.getOriginalFilename();
        String contentType = file.getContentType();
        String extension = "";
        if (fileName != null && fileName.contains(".")) {
            extension = fileName.substring(fileName.lastIndexOf("."));
        }

        GovernmentFile.FileType fileType = detectFileType(contentType, extension);
        String folder = GOV_FILES_BASE + "/" + shipmentId + "/" + fileType.name().toLowerCase();
        FileUploadResponse upload = fileStorageService.uploadFile(file, folder);

        GovernmentFile govFile = new GovernmentFile();
        govFile.setShipment(shipment);
        govFile.setFileName(fileName);
        govFile.setStorageKey(upload.storageKey());
        govFile.setFileType(fileType);
        govFile.setMimeType(contentType);
        govFile.setFileSize(upload.size());
        govFile.setDescription(description);
        govFile.setActive(true);

        GovernmentFile saved = repository.save(govFile);
        log.info("Government file uploaded for shipment {}: {}", shipmentId, fileName);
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
        fileOf(shipmentId, id);
        return super.update(id, request);
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID shipmentId, UUID id) {
        fileOf(shipmentId, id);
        delete(id);
    }

    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void purge(UUID shipmentId, UUID id) {
        repository.findDeletedById(id)
                .filter(file -> file.getShipment().getId().equals(shipmentId))
                .orElseThrow(() -> new ResourceNotFoundException("Deleted government file not found: " + id));
        purge(id);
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

    /** A soft-deleted file is not downloadable: {@link #delete} already removed its stored object. */
    @Transactional(readOnly = true)
    public byte[] downloadFile(UUID shipmentId, UUID fileId) {
        GovernmentFile file = fileOf(shipmentId, fileId);
        return fileStorageService.downloadFile(file.getStorageKey()).content();
    }

    // ==================== DELETE (override to delete from R2) ====================

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void delete(UUID id) {
        GovernmentFile file = getOrThrow(id);
        fileStorageService.deleteFile(file.getStorageKey());
        super.delete(id);
        log.info("Government file deleted: {}", id);
    }

    @Override
    @Transactional
    @CacheEvict(value = { "shipmentList", "shipment" }, allEntries = true)
    public void purge(UUID id) {
        GovernmentFile file = repository.findDeletedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Deleted government file not found: " + id));
        fileStorageService.deleteFile(file.getStorageKey());
        super.purge(id);
        log.info("Government file purged: {}", id);
    }

    // ==================== PRIVATE HELPERS ====================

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
        String presignedUrl = fileStorageService.generatePresignedUrl(entity.getStorageKey(), Duration.ofHours(1));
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