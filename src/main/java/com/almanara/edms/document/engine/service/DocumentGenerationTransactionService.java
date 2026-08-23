package com.almanara.edms.document.engine.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.engine.exception.DocumentNotFoundException;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.template.DocumentTemplateRepository;
import com.almanara.edms.document.template.entity.DocumentTemplate;
import com.almanara.edms.file.dto.FileUploadResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class DocumentGenerationTransactionService {

        private final GeneratedDocumentRepository generatedDocumentRepository;
        private final DocumentSelectionRepository documentSelectionRepository;
        private final DocumentTemplateRepository documentTemplateRepository;
        private final DataFetcherService dataFetcherService;
        @Qualifier("stringTemplateEngine")
        private final TemplateEngine templateEngine;

        @Transactional(readOnly = true)
        public RenderedDocument loadAndRender(UUID documentId, DocumentFormat format) {
                GeneratedDocument doc = generatedDocumentRepository.findById(documentId)
                                .orElseThrow(() -> new DocumentNotFoundException(documentId));

                // Allow both DRAFT and PROCESSING
                if (doc.getStatus() != GeneratedDocument.DocumentStatus.DRAFT &&
                                doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
                        throw new DocumentGenerationException(
                                        "Document generation only allowed for DRAFT or PROCESSING documents. Current status: "
                                                        + doc.getStatus());
                }

                List<DocumentSelection> selections = documentSelectionRepository.findByGeneratedDocumentId(documentId);
                if (selections.isEmpty()) {
                        throw new DocumentGenerationException(
                                        "No selections found for this document – cannot generate.");
                }

                // Fail fast instead of silently producing an incomplete document.
                List<String> unresolvedTables = selections.stream()
                                .map(selection -> selection.getTableName())
                                .filter(tableName -> !dataFetcherService.isTableRegistered(tableName))
                                .distinct()
                                .toList();
                if (!unresolvedTables.isEmpty()) {
                        throw new DocumentGenerationException(
                                        "Unregistered tables in selection, cannot generate: " + unresolvedTables);
                }

                List<TableData> tableDataList = new ArrayList<>();
                for (DocumentSelection selection : selections) {
                        Class<?> entityClass = dataFetcherService.resolveEntityClass(selection.getTableName());
                        if (entityClass == null) {
                                throw new DocumentGenerationException(
                                                "No entity class found for registered table: "
                                                                + selection.getTableName());
                        }
                        List<Map<String, Object>> rows = dataFetcherService.fetchData(
                                        entityClass,
                                        selection.getRowIds(),
                                        selection.getFieldNames());
                        tableDataList.add(new TableData(selection.getTableName(), rows));
                }

                String documentTypeCode = doc.getDocumentType().getCode();

                DocumentContext context = new DocumentContext(
                                doc.getDocumentNumber(),
                                documentTypeCode,
                                doc.getDocumentType().getName(),
                                doc.getStatus().name(),
                                doc.getDocumentVersion(),
                                Instant.now(),
                                Map.of("generatedBy", "system"),
                                tableDataList);

                String html = null;
                if (format == DocumentFormat.PDF) {
                        DocumentTemplate template = documentTemplateRepository.findByDocumentTypeCode(documentTypeCode)
                                        .orElseThrow(() -> new DocumentGenerationException(
                                                        "No template found for document type: " + documentTypeCode));

                        Context thymeleafContext = new Context();
                        thymeleafContext.setVariable("document", context);
                        html = templateEngine.process(template.getContent(), thymeleafContext);
                }

                return new RenderedDocument(documentId, documentTypeCode, context, html);
        }

        @Transactional
        public GeneratedDocumentResponse persistGeneratedFile(
                        UUID documentId,
                        FileUploadResponse upload,
                        String mimeType) {

                GeneratedDocument doc = generatedDocumentRepository.findById(documentId)
                                .orElseThrow(() -> new DocumentNotFoundException(documentId));

                doc.setFileName(upload.fileName());
                doc.setStorageKey(upload.storageKey());
                doc.setFileSize(upload.size());
                doc.setMimeType(mimeType);
                doc.bumpMinorVersion();
                doc.setStatus(GeneratedDocument.DocumentStatus.COMPLETED);

                GeneratedDocument saved = generatedDocumentRepository.save(doc);

                return new GeneratedDocumentResponse(
                                saved.getId(),
                                saved.getDocumentNumber(),
                                saved.getDocumentType().getId(),
                                saved.getDocumentType().getCode(),
                                saved.getDocumentType().getName(),
                                saved.getStatus().name(),
                                saved.getFileName(),
                                saved.getStorageKey(),
                                saved.getFileSize(),
                                saved.getMimeType(),
                                saved.getDocumentVersion(),
                                saved.isActive(),
                                saved.getCreatedAt(),
                                saved.getUpdatedAt(),
                                saved.getCreatedBy(),
                                saved.getUpdatedBy());
        }
}