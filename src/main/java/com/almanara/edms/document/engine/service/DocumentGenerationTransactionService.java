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
import com.almanara.edms.document.generated.GeneratedDocumentMapper;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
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

                List<DocumentSelection> selections = documentSelectionRepository.findByGeneratedDocumentId(documentId);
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
         */
        @Transactional
        public GeneratedDocumentResponse persistGeneratedFile(UUID documentId, FileUploadResponse upload,
                        String mimeType) {
                GeneratedDocument document = generatedDocumentRepository.findById(documentId)
                                .orElseThrow(() -> new DocumentNotFoundException(documentId));

                document.setFileName(upload.fileName());
                document.setStorageKey(upload.storageKey());
                document.setFileSize(upload.size());
                document.setMimeType(mimeType);
                document.bumpMinorVersion();
                document.setStatus(GeneratedDocument.DocumentStatus.COMPLETED);

                GeneratedDocumentResponse response = generatedDocumentMapper
                                .toResponse(generatedDocumentRepository.save(document));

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