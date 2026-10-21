package com.almanara.edms.document.selection;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.dto.DocumentSelectionRequest;
import com.almanara.edms.document.selection.dto.DocumentSelectionResponse;
import com.almanara.edms.document.selection.dto.DocumentSelectionsByDocumentResponse;
import com.almanara.edms.document.selection.entity.DocumentSelection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentSelectionService
        extends AbstractCrudService<DocumentSelection, UUID, DocumentSelectionResponse, DocumentSelectionRequest> {

    private final DocumentSelectionRepository repository;
    private final DocumentSelectionMapper mapper;
    private final GeneratedDocumentRepository generatedDocumentRepository;
    private final DataFetcherService dataFetcherService;
    private final DocumentDataAccess dataAccess;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<DocumentSelection, UUID> repository() {
        return repository;
    }

    @Override
    protected DocumentSelectionMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "DocumentSelection";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("tableName", "generatedDocument.id");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("tableName");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("tableName", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // DocumentSelection is a child of GeneratedDocument – it shouldn't be deleted
    // independently
    // without also handling the parent. We keep this as false because deletion is
    // handled
    // via the parent document or bulk deletion by document ID.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== UNIFIED METHOD FOR GENERATION ====================

    @Transactional
    public List<DocumentSelection> saveSelectionsFromRequests(UUID documentId, List<SelectionRequest> requests) {
        // Authorize every table and bound every selection before anything is deleted or saved.
        requests.forEach(req -> {
            validateTableName(req.tableName());
            requireRelationAuthorities(req.tableName(), req.fieldNames());
            dataFetcherService.requireWithinRowLimit(req.rowIds() == null ? 0 : req.rowIds().size(),
                    req.tableName());
        });
        GeneratedDocument doc = documentForSelectionChange(documentId);
        repository.deleteByGeneratedDocumentId(documentId);

        List<DocumentSelection> selections = requests.stream().map(req -> {
            DocumentSelection sel = new DocumentSelection();
            sel.setGeneratedDocument(doc);
            sel.setTableName(req.tableName());
            sel.setRowIds(req.rowIds());
            sel.setFieldNames(req.fieldNames());
            dataFetcherService.validateFieldNames(req.tableName(), req.fieldNames());
            return sel;
        }).collect(Collectors.toList());

        return repository.saveAll(selections);
    }

    /**
     * The checks {@link #saveSelectionsFromRequests} runs before it writes, without writing: registered and readable
     * tables, related-table authorities, row limit, valid field names and rows that exist and are active (spec 011
     * PRE). Lets the bulk path reject an item before any document number is taken.
     *
     * @throws org.springframework.security.access.AccessDeniedException when an authority is missing
     * @throws com.almanara.edms.document.engine.exception.MissingSelectedRowsException when a row is missing or inactive
     * @throws RuntimeException (a client error) for an unregistered table, invalid field or over-limit selection
     */
    @Transactional(readOnly = true)
    public void requireSelectionsUsableForGeneration(List<SelectionRequest> requests) {
        for (SelectionRequest req : requests) {
            validateTableName(req.tableName());
            requireRelationAuthorities(req.tableName(), req.fieldNames());
            dataFetcherService.requireWithinRowLimit(req.rowIds() == null ? 0 : req.rowIds().size(),
                    req.tableName());
            dataFetcherService.validateFieldNames(req.tableName(), req.fieldNames());
            Class<?> entityClass = dataFetcherService.resolveEntityClass(req.tableName());
            if (entityClass != null && dataFetcherService.countMissingRows(entityClass, req.rowIds()) > 0) {
                throw new com.almanara.edms.document.engine.exception.MissingSelectedRowsException(
                        "Selected rows are missing or inactive for table " + req.tableName());
            }
        }
    }

    // ==================== CRUD OPERATIONS ====================

    @Transactional
    public List<DocumentSelectionResponse> saveSelections(UUID documentId, List<DocumentSelectionRequest> requests) {
        for (DocumentSelectionRequest req : requests) {
            validateSelectionRequest(req);
            if (!req.generatedDocumentId().equals(documentId)) {
                throw new BadRequestException("All selections must belong to the same document");
            }
        }
        GeneratedDocument document = documentForSelectionChange(documentId);

        repository.deleteByGeneratedDocumentId(documentId);

        List<DocumentSelection> selections = requests.stream()
                .map(request -> {
                    DocumentSelection selection = mapper.toEntity(request);
                    // generatedDocument is intentionally left unmapped by the mapper —
                    // use the already-loaded managed entity for this batch rather than
                    // hitting the repository again per selection.
                    selection.setGeneratedDocument(document);
                    return selection;
                })
                .collect(Collectors.toList());

        List<DocumentSelection> saved = repository.saveAll(selections);
        // Audit is handled by AuditAspect
        return saved.stream().map(mapper::toResponse).collect(Collectors.toList());
    }

    // ==================== VALIDATION ====================

    /** The document states whose selections may still change: no generation is running or done for them. */
    private static final Set<GeneratedDocument.DocumentStatus> SELECTION_MUTABLE_STATUSES = java.util.EnumSet.of(
            GeneratedDocument.DocumentStatus.DRAFT, GeneratedDocument.DocumentStatus.FAILED);

    /**
     * The document whose selections are about to change. Selections are what a generated file was built from, so
     * they change only while the document is DRAFT or FAILED; a file it still has no longer matches them and stops
     * counting as generated ({@code fileSize} cleared, as a requeue does), in the caller's transaction, so it rolls
     * back with a failed change. A concurrent status change of a document with a file conflicts on its version.
     *
     * @throws IllegalStateException when the document is in any other state
     */
    private GeneratedDocument documentForSelectionChange(UUID documentId) {
        GeneratedDocument document = generatedDocumentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("GeneratedDocument not found: " + documentId));
        if (!SELECTION_MUTABLE_STATUSES.contains(document.getStatus())) {
            throw new ConflictException("Selections of a " + document.getStatus()
                    + " document cannot be changed: " + documentId);
        }
        if (document.getFileSize() != null) {
            document.setFileSize(null);
        }
        return document;
    }

    private void validateTableName(String tableName) {
        if (!dataFetcherService.isTableRegistered(tableName)) {
            throw new InvalidFilterException("Table not registered for document selection: " + tableName);
        }
        dataAccess.requireTableReadable(tableName);
    }

    /**
     * A selection that reads related rows ({@code items.productName}) needs the read authority of each related table
     * too, not only the parent's: the child data is exactly as sensitive as selecting it directly.
     */
    private void requireRelationAuthorities(String tableName, List<String> fieldNames) {
        dataAccess.requireRelationsReadable(tableName, fieldNames);
    }

    private void validateSelectionRequest(DocumentSelectionRequest request) {
        if (request.rowIds().isEmpty()) {
            throw new BadRequestException("Row IDs cannot be empty");
        }
        if (request.fieldNames().isEmpty()) {
            throw new BadRequestException("Field names cannot be empty");
        }
        validateTableName(request.tableName());
        try {
            requireRelationAuthorities(request.tableName(), request.fieldNames());
        } catch (IllegalArgumentException e) {
            throw new InvalidFilterException(e.getMessage());
        }
        dataFetcherService.requireWithinRowLimit(request.rowIds().size(), request.tableName());

        try {
            dataFetcherService.validateFieldNames(request.tableName(), request.fieldNames());
        } catch (IllegalArgumentException e) {
            throw new InvalidFilterException(e.getMessage());
        }
    }

    @Override
    @Transactional
    public DocumentSelectionResponse create(DocumentSelectionRequest request) {
        log.debug("Creating document selection");
        validateSelectionRequest(request);

        documentForSelectionChange(request.generatedDocumentId());

        DocumentSelection entity = mapper.toEntity(request);

        // generatedDocument is intentionally left unmapped by the mapper (see
        // DocumentSelectionMapper). Resolve it here via a managed reference
        // rather than a transient stub, so Hibernate treats it as an existing
        // association instead of something it needs to insert/version-check.
        entity.setGeneratedDocument(generatedDocumentRepository.getReferenceById(request.generatedDocumentId()));

        DocumentSelection saved = repository.save(entity);

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public DocumentSelectionResponse update(UUID id, DocumentSelectionRequest request) {
        log.debug("Updating document selection: {}", id);
        validateSelectionRequest(request);

        DocumentSelection existing = getOrThrow(id);

        // both the document it leaves and the one it joins (usually the same) change selections
        UUID currentDocumentId = existing.getGeneratedDocument().getId();
        documentForSelectionChange(currentDocumentId);
        if (!currentDocumentId.equals(request.generatedDocumentId())) {
            documentForSelectionChange(request.generatedDocumentId());
        }

        mapper.updateEntityFromRequest(request, existing);

        // Same reasoning as create() above — resolve the association via a
        // managed reference instead of relying on the mapper for it.
        existing.setGeneratedDocument(generatedDocumentRepository.getReferenceById(request.generatedDocumentId()));

        DocumentSelection saved = repository.save(existing);

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting document selection: {}", id);
        documentForSelectionChange(getOrThrow(id).getGeneratedDocument().getId());
        super.delete(id);
        log.info("Document selection soft-deleted successfully: {}", id);
    }

    /**
     * Purging removes a selection for good, so it is a selection change like any other: its document must be DRAFT
     * or FAILED, and a file it has stops counting as generated.
     */
    @Override
    @Transactional
    public void purge(UUID id) {
        repository.findById(id)
                .ifPresent(selection -> documentForSelectionChange(selection.getGeneratedDocument().getId()));
        super.purge(id);
    }

    // ==================== QUERY METHODS ====================

    /** A selection's row ids are selected data: reading it needs the authorities of everything it reads. */
    @Override
    @Transactional(readOnly = true)
    public DocumentSelectionResponse findById(UUID id) {
        DocumentSelection selection = getOrThrow(id);
        dataAccess.requireSelectionReadable(selection);
        return enrichOne(selection);
    }

    /** Listings show only selections of tables the caller can read. */
    @Override
    protected Specification<DocumentSelection> listRestriction() {
        Set<String> readable = dataAccess.readableTables();
        return (root, query, cb) -> readable.isEmpty() ? cb.disjunction() : root.get("tableName").in(readable);
    }

    @Transactional(readOnly = true)
    public DocumentSelectionsByDocumentResponse getSelectionsByDocumentId(UUID documentId) {
        if (!generatedDocumentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("GeneratedDocument not found: " + documentId);
        }
        List<DocumentSelection> selections = repository.findByGeneratedDocumentIdAndActiveTrue(documentId);
        selections.forEach(dataAccess::requireSelectionReadable); // the selected row ids are the selected data
        List<DocumentSelectionResponse> responses = selections.stream()
                .map(mapper::toResponse)
                .collect(Collectors.toList());
        return new DocumentSelectionsByDocumentResponse(documentId, responses);
    }

    @Transactional
    public void deleteSelectionsByDocumentId(UUID documentId) {
        documentForSelectionChange(documentId);
        repository.deleteByGeneratedDocumentId(documentId);
        // Audit is handled by AuditAspect
    }
}