package com.almanara.edms.shipment.service;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.GovernmentFileRequest;
import com.almanara.edms.shipment.dto.GovernmentFileResponse;
import com.almanara.edms.shipment.entity.GovernmentFile;
import com.almanara.edms.shipment.mapper.GovernmentFileMapper;
import com.almanara.edms.shipment.repository.GovernmentFileRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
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

    @Override
    @Transactional
    public GovernmentFileResponse create(GovernmentFileRequest request) {
        throw new UnsupportedOperationException(
                "Use uploadFile(shipmentId, file, description) for creating government files.");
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
        var shipment = shipmentRepository.findById(shipmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));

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

    // ==================== LIST (PAGINATED, FILTERED) ====================

    @Transactional(readOnly = true)
    public Page<GovernmentFileResponse> listFiles(UUID shipmentId, GovernmentFile.FileType fileType, String search,
            Pageable pageable) {
        if (!shipmentRepository.existsById(shipmentId)) {
            throw new ResourceNotFoundException("Shipment not found: " + shipmentId);
        }
        Page<GovernmentFile> page = repository.findByShipmentIdWithFilters(shipmentId, fileType, search, pageable);
        return page.map(this::toResponse);
    }

    // ==================== DOWNLOAD ====================

    @Transactional(readOnly = true)
    public byte[] downloadFile(UUID fileId) {
        GovernmentFile file = repository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("Government file not found: " + fileId));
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