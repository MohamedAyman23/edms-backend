package com.almanara.edms.document.engine.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.exception.DocumentNotFoundException;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.generated.GeneratedDocumentMapper;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GenerationStatus;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.finance.document.service.FinancialDocumentService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentGenerationTransactionService {

        private final GeneratedDocumentRepository generatedDocumentRepository;
        private final DocumentSelectionRepository documentSelectionRepository;
        private final DataFetcherService dataFetcherService;
        private final GeneratedDocumentMapper generatedDocumentMapper;
        private final FinancialDocumentService financialDocumentService;

        /**
         * Loads and renders a document.
         *
         * NOTE: {@code format} is accepted for compatibility with the caller
         * (DocumentEngineService) but is no longer used to decide whether to
         * produce HTML — HTML was only ever produced for DESIGNER-sourced PDF
         * templates, and that path has been retired. The actual content is
         * produced downstream by DocumentEngineService from the template
         * version's storage key (Excel or Word).
         *
         * @param documentId The ID of the document to load and render.
         * @param format     The requested output format (kept for signature stability).
         * @return The rendered document.
         * @throws DocumentNotFoundException   If the document with the given ID does
         *                                     not exist.
         * @throws DocumentGenerationException If there is an error during the document
         *                                     generation process.
         */
        @Transactional(readOnly = true)
        public RenderedDocument loadAndRender(UUID documentId, DocumentFormat format) {
                GeneratedDocument document = generatedDocumentRepository.findById(documentId)
                                .orElseThrow(() -> new DocumentNotFoundException(documentId));

                if (document.getStatus() != GeneratedDocument.DocumentStatus.DRAFT &&
                                document.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
                        throw new DocumentGenerationException("Generation only allowed for DRAFT or PROCESSING.");
                }

                List<DocumentSelection> selections = documentSelectionRepository.findByGeneratedDocumentIdAndActiveTrue(documentId);
                log.info(" Found {} selections for document {}", selections.size(), documentId);

                List<TableData> tables = new ArrayList<>();
                for (DocumentSelection selection : selections) {
                        Class<?> entityClass = dataFetcherService.resolveEntityClass(selection.getTableName());
                        if (entityClass == null) {
                                throw new DocumentGenerationException(
                                                "Unknown data table: " + selection.getTableName());
                        }
                        // A selection with relation fields (items.productName) also loads its child rows;
                        // a flat selection is exactly the plain fetch.
                        List<Map<String, Object>> rows = RelationRegistry.hasRelationFields(selection.getFieldNames())
                                        ? dataFetcherService.fetchWithRelations(selection.getTableName(), entityClass,
                                                        selection.getRowIds(), selection.getFieldNames())
                                        : dataFetcherService.fetchData(
                                                        entityClass,
                                                        selection.getRowIds(),
                                                        selection.getFieldNames());
                        tables.add(new TableData(selection.getTableName(), rows));
                        log.info(" TableData for {}: {} rows", selection.getTableName(), rows.size());
                }

                // Optional, per-generation user input persisted on the GeneratedDocument row
                // at creation time. Never Master Data — empty map when the user provided
                // nothing.
                Map<String, String> runtimeValues = document.getRuntimeValues() != null
                                ? document.getRuntimeValues()
                                : Map.of();

                DocumentContext context = new DocumentContext(
                                document.getDocumentNumber(),
                                document.getDocumentType().getCode(),
                                document.getDocumentType().getName(),
                                document.getStatus().name(),
                                document.getDocumentVersion(),
                                Instant.now(),
                                Map.of("generatedBy", "system"),
                                tables,
                                runtimeValues);

                log.info(" DocumentContext built: {} tables", tables.size());

                return new RenderedDocument(documentId, document.getDocumentType().getCode(), context);
        }

        /** A document as it is now: whether it still awaits its generation, and the file it currently points at. */
        public record CurrentDocument(boolean generating, String storageKey) {
        }

        /** Reads the document afresh (deleted ones included), e.g. after its persist lost to a concurrent change. */
        @Transactional(readOnly = true)
        public CurrentDocument currentDocument(UUID documentId) {
                GeneratedDocument document = generatedDocumentRepository.findById(documentId)
                                .orElseThrow(() -> new DocumentNotFoundException(documentId));
                return new CurrentDocument(document.isActive()
                                && document.getStatus() == GeneratedDocument.DocumentStatus.PROCESSING,
                                document.getStorageKey());
        }

        /**
         * Persists the generated file information in the database and,
         * if the document is financial (invoice, payslip, etc.), creates
         * the corresponding financial_documents row.
         *
         * The financial recording is best-effort: it runs in its own
         * transaction (REQUIRES_NEW) so a failure there cannot roll
         * back the generation that already succeeded. If it fails, the
         * document is still marked COMPLETED with its file, and the
         * admin can trigger a re-record manually.
         *
         * Only an active PROCESSING document still on generation {@code attempt} is completed. One cancelled, deleted,
         * requeued or otherwise moved on while it rendered is left untouched, without a financial record; a change
         * committed while this runs is caught by the optimistic lock.
         *
         * @param attempt the generation attempt the file was rendered for
         * @throws GenerationSupersededException when the document is no longer an active PROCESSING document on that
         *                                       attempt
         */
        @Transactional
        public GeneratedDocumentResponse persistGeneratedFile(UUID documentId, int attempt, FileUploadResponse upload,
                        String mimeType) {
                GeneratedDocument document = generatedDocumentRepository.findById(documentId)
                                .orElseThrow(() -> new DocumentNotFoundException(documentId));
                if (!document.isActive() || document.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
                        throw new GenerationSupersededException("Document " + documentId + " is no longer generating ("
                                        + (document.isActive() ? document.getStatus() : "deleted")
                                        + "); the generated file is discarded.");
                }
                if (document.getGenerationAttempts() != attempt) {
                        throw new GenerationSupersededException("Document " + documentId + " is generating attempt "
                                        + document.getGenerationAttempts() + ", not " + attempt
                                        + "; the generated file is discarded.");
                }

                document.setFileName(upload.fileName());
                document.setStorageKey(upload.storageKey());
                document.setFileSize(upload.size());
                document.setMimeType(mimeType);
                document.bumpMinorVersion();
                document.setStatus(GeneratedDocument.DocumentStatus.COMPLETED);
                document.setGenerationStatus(GenerationStatus.COMPLETED);
                document.setGenerationError(null);

                // Flushed now so a concurrent change (a cancel) fails the optimistic lock here, before the financial
                // record below commits in its own transaction.
                GeneratedDocumentResponse response = generatedDocumentMapper
                                .toResponse(generatedDocumentRepository.saveAndFlush(document));

                // Financial recording is best-effort: it runs in its own transaction (REQUIRES_NEW)
                // so a failure there cannot roll back the generation that already succeeded.
                try {
                        financialDocumentService.recordFromGeneratedDocument(documentId);
                } catch (Exception e) {
                        log.error("Failed to record financial document for {}: {}",
                                        documentId, e.getMessage(), e);
                }

                return response;
        }
}