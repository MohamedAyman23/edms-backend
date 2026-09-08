package com.almanara.edms.document.engine.service;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.renderer.ExcelJsonRenderer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.PdfFileTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentEngineService {

        private final DocumentGenerationTransactionService transactionService;
        private final PdfGeneratorService pdfGeneratorService;
        private final ExcelGeneratorService excelGeneratorService;
        private final ExcelTemplateRenderer excelTemplateRenderer;
        private final ExcelJsonRenderer excelJsonRenderer;
        private final PdfFileTemplateRenderer pdfFileTemplateRenderer;
        private final FileStorageService fileStorageService;
        private final GeneratedDocumentService generatedDocumentService;
        private final DocumentSelectionRepository documentSelectionRepository;
        private final WordFileTemplateRenderer wordFileTemplateRenderer;

        /**
         * Generates a document for the given ID and format.
         * @param documentId The ID of the document to generate.
         * @param formatValue The desired format (e.g., PDF, EXCEL, WORD
         * @return A response containing details of the generated document.
         * @throws IllegalArgumentException If the document ID or format is invalid, or if the document is not in a valid state for generation.
         * @throws DocumentGenerationException If there is an error during the document generation process.
         * @throws DocumentNotFoundException If the document with the given ID does not exist.
         * @throws IllegalStateException If the generated content is invalid or missing for the specified format.
         * @throws Exception For any other unexpected errors during generation.
         */
        public GeneratedDocumentResponse generateDocument(UUID documentId, String formatValue) {
                DocumentFormat format = DocumentFormat.fromString(formatValue);
                log.info("Starting document generation for: {} (format: {})", documentId, format);

                RenderedDocument rendered = transactionService.loadAndRender(documentId, format);

                byte[] fileContent;
                String mimeType;
                String fileExtension;
                String formatFolder;

                switch (format) {
                        case EXCEL -> {
                                GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);
                                var templateVersion = doc.getTemplateVersion();

                                if (templateVersion != null &&
                                                templateVersion.getSourceType() == TemplateVersion.SourceType.UPLOADED_EXCEL
                                                &&
                                                templateVersion.getStorageKey() != null) {

                                        fileContent = excelTemplateRenderer.render(templateVersion.getStorageKey(),
                                                        rendered.context());

                                        // ----- Use template extension -----
                                        String storageKey = templateVersion.getStorageKey();
                                        String ext = getExtensionFromStorageKey(storageKey);
                                        fileExtension = ext.isBlank() ? ".xlsx" : ext;
                                        mimeType = getMimeTypeForExtension(fileExtension);
                                        formatFolder = "excel";

                                } else if (templateVersion != null &&
                                                templateVersion.getSourceType() == TemplateVersion.SourceType.DESIGNER
                                                &&
                                                templateVersion.getDefinition() != null) {
                                        fileContent = excelJsonRenderer.render(templateVersion.getDefinition(),
                                                        rendered.context());
                                        fileExtension = ".xlsx";
                                        mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                                        formatFolder = "excel";
                                } else {
                                        fileContent = excelGeneratorService.generateExcel(rendered.context());
                                        fileExtension = ".xlsx";
                                        mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                                        formatFolder = "excel";
                                }
                        }
                        case WORD -> {
                                GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);
                                var templateVersion = doc.getTemplateVersion();

                                if (templateVersion != null &&
                                                templateVersion.getSourceType() == TemplateVersion.SourceType.UPLOADED_WORD
                                                &&
                                                templateVersion.getStorageKey() != null) {
                                        fileContent = wordFileTemplateRenderer.render(templateVersion.getStorageKey(),
                                                        rendered.context());
                                        fileExtension = ".docx";
                                        mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                                        formatFolder = "word";
                                } else {
                                        throw new IllegalArgumentException(
                                                        "WORD output requires an uploaded Word template (sourceType = UPLOADED_WORD). "
                                                                        +
                                                                        "No such template found for document: "
                                                                        + documentId);
                                }
                        }
                        default -> { // PDF
                                GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);
                                var templateVersion = doc.getTemplateVersion();

                                if (templateVersion != null &&
                                                templateVersion.getSourceType() == TemplateVersion.SourceType.UPLOADED_PDF
                                                &&
                                                templateVersion.getStorageKey() != null) {
                                        fileContent = pdfFileTemplateRenderer.render(templateVersion.getStorageKey(),
                                                        rendered.context());
                                        fileExtension = ".pdf";
                                        mimeType = "application/pdf";
                                        formatFolder = "pdf";
                                } else {
                                        if (rendered.html() == null) {
                                                throw new IllegalStateException(
                                                                "No HTML content generated for PDF rendering");
                                        }
                                        fileContent = pdfGeneratorService.generatePdf(rendered.html());
                                        fileExtension = ".pdf";
                                        mimeType = "application/pdf";
                                        formatFolder = "pdf";
                                }
                        }
                }

                // ----- Build meaningful file name: DocumentTypeName_DocumentNumber.extension
                // -----
                String docTypeName = sanitizeFileName(rendered.context().documentTypeName());
                String docNumber = rendered.context().documentNumber();
                String finalFileName = docTypeName + "_" + docNumber + fileExtension;

                // Build storage key: generated/{formatFolder}/{finalFileName}
                String customKey = "generated/" + formatFolder + "/" + finalFileName;

                // Upload with custom key
                FileUploadResponse uploadResponse = fileStorageService.uploadFileWithKey(fileContent, customKey,
                                mimeType);

                // Persist the generated file metadata
                GeneratedDocumentResponse response = transactionService.persistGeneratedFile(documentId, uploadResponse,
                                mimeType);

                log.info("Document generated successfully: {} (version: {}) -> stored as {}",
                                response.documentNumber(), response.documentVersion(), customKey);
                return response;
        }

        // ---------- Helper Methods ----------

        /**
         * Extracts the file extension from a storage key.
         */
        private String getExtensionFromStorageKey(String storageKey) {
                if (storageKey == null || storageKey.isBlank()) {
                        return "";
                }
                int lastSlash = storageKey.lastIndexOf('/');
                String fileName = lastSlash >= 0 ? storageKey.substring(lastSlash + 1) : storageKey;
                int dot = fileName.lastIndexOf('.');
                if (dot < 0 || dot == fileName.length() - 1) {
                        return "";
                }
                return fileName.substring(dot);
        }

        /**
         * Returns the MIME type for a given file extension.
         */
        private String getMimeTypeForExtension(String extension) {
                if (extension == null || extension.isBlank()) {
                        return "application/octet-stream";
                }
                return switch (extension.toLowerCase()) {
                        case ".xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                        case ".xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12";
                        case ".xls" -> "application/vnd.ms-excel";
                        case ".xltx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.template";
                        case ".xltm" -> "application/vnd.ms-excel.template.macroEnabled.12";
                        case ".pdf" -> "application/pdf";
                        case ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                        default -> "application/octet-stream";
                };
        }

        /**
         * Sanitizes a string for use as a file name: replaces spaces and special
         * characters with underscores, removes anything not alphanumeric, underscore,
         * or dot.
         */
        private String sanitizeFileName(String input) {
                if (input == null || input.isBlank()) {
                        return "document";
                }
                return input.trim()
                                .replaceAll("[^a-zA-Z0-9_]", "_") // replace any non-alphanumeric/underscore with '_'
                                .replaceAll("_+", "_") // collapse multiple underscores
                                .replaceAll("^_|_$", ""); // trim leading/trailing underscores
        }

        // ---------- Async & Validation ----------

        /**
         * Generates a document asynchronously.
         */
        @Async
        public CompletableFuture<GeneratedDocumentResponse> generateDocumentAsync(UUID documentId, String format) {
                try {
                        GeneratedDocumentResponse result = generateDocument(documentId, format);
                        return CompletableFuture.completedFuture(result);
                } catch (Exception e) {
                        log.error("Async document generation failed for {}: {}", documentId, e.getMessage(), e);
                        CompletableFuture<GeneratedDocumentResponse> future = new CompletableFuture<>();
                        future.completeExceptionally(e);
                        return future;
                }
        }

        /**
         * Validates the document and template before generation.
         */
        public void validateBeforeGeneration(UUID documentId, String format) {
                GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);

                if (doc.getStatus() != GeneratedDocument.DocumentStatus.DRAFT &&
                                doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
                        throw new IllegalArgumentException(
                                        "Document must be DRAFT or PROCESSING. Current: " + doc.getStatus());
                }

                var templateVersion = doc.getTemplateVersion();
                if (templateVersion == null) {
                        throw new IllegalArgumentException("No template version associated with this document.");
                }

                if (templateVersion.getSourceType() == TemplateVersion.SourceType.DESIGNER &&
                                (templateVersion.getDefinition() == null
                                                || templateVersion.getDefinition().isBlank())) {
                        throw new IllegalArgumentException("Template definition is empty for document type: " +
                                        doc.getDocumentType().getCode());
                }

                if (templateVersion.getSourceType() == TemplateVersion.SourceType.UPLOADED_EXCEL &&
                                (templateVersion.getStorageKey() == null
                                                || templateVersion.getStorageKey().isBlank())) {
                        throw new IllegalArgumentException("Excel template file not found for document type: " +
                                        doc.getDocumentType().getCode());
                }

                if (templateVersion.getSourceType() == TemplateVersion.SourceType.UPLOADED_PDF &&
                                (templateVersion.getStorageKey() == null
                                                || templateVersion.getStorageKey().isBlank())) {
                        throw new IllegalArgumentException("PDF template file not found for document type: " +
                                        doc.getDocumentType().getCode());
                }

                if (templateVersion.getSourceType() == TemplateVersion.SourceType.UPLOADED_WORD &&
                                (templateVersion.getStorageKey() == null
                                                || templateVersion.getStorageKey().isBlank())) {
                        throw new IllegalArgumentException("Word template file not found for document type: " +
                                        doc.getDocumentType().getCode());
                }

                DocumentFormat.fromString(format);

                boolean hasSelections = documentSelectionRepository.existsByGeneratedDocumentId(documentId);
                if (!hasSelections) {
                        throw new IllegalArgumentException("No selections found for document: " + documentId +
                                        ". Cannot generate. Add selections first.");
                }

                log.debug("Validation passed for document {}", documentId);
        }
}