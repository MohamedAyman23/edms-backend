package com.almanara.edms.document.engine.service;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.template.DocumentTemplateRepository;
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

    private final DocumentGenerationTransactionService documentGenerationTransactionService;
    private final PdfGeneratorService pdfGeneratorService;
    private final ExcelGeneratorService excelGeneratorService;
    private final FileStorageService fileStorageService;
    private final GeneratedDocumentService generatedDocumentService;
    private final DocumentTemplateRepository documentTemplateRepository;
    private final DocumentSelectionRepository documentSelectionRepository; // for checking if selections exist before
                                                                           // generation

    public GeneratedDocumentResponse generateDocument(UUID documentId, String formatValue) {
        DocumentFormat format = DocumentFormat.fromString(formatValue);
        log.info("Starting document generation for: {} (format: {})", documentId, format);

        RenderedDocument rendered = documentGenerationTransactionService.loadAndRender(documentId, format);

        byte[] fileContent;
        String mimeType;
        String fileExtension;
        if (format == DocumentFormat.EXCEL) {
            fileContent = excelGeneratorService.generateExcel(rendered.context());
            mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            fileExtension = ".xlsx";
        } else {
            fileContent = pdfGeneratorService.generatePdf(rendered.html());
            mimeType = "application/pdf";
            fileExtension = ".pdf";
        }

        String fileName = rendered.context().documentNumber() + fileExtension;
        String pathPrefix = "documents/" + rendered.documentTypeCode().toLowerCase();
        FileUploadResponse uploadResponse = fileStorageService.uploadFile(fileContent, fileName, mimeType, pathPrefix);

        GeneratedDocumentResponse response = documentGenerationTransactionService
                .persistGeneratedFile(documentId, uploadResponse, mimeType);

        log.info("Document generated successfully: {} (version: {})",
                response.documentNumber(), response.documentVersion());
        return response;
    }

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
     * Validates that the document is ready for generation:
     * - Document status is DRAFT or PROCESSING
     * - A template exists for the document type
     * - Format is supported (PDF or EXCEL)
     * - At least one selection exists for the document
     * Throws IllegalArgumentException on permanent failure (no retry).
     */
    public void validateBeforeGeneration(UUID documentId, String format) {
        GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);

        // 1. Status check
        if (doc.getStatus() != GeneratedDocument.DocumentStatus.DRAFT &&
                doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
            throw new IllegalArgumentException(
                    "Document must be DRAFT or PROCESSING to generate. Current: " + doc.getStatus());
        }

        // 2. Template check
        String typeCode = doc.getDocumentType().getCode();
        boolean templateExists = documentTemplateRepository.findByDocumentTypeCode(typeCode).isPresent();
        if (!templateExists) {
            throw new IllegalArgumentException("No template found for document type: " + typeCode);
        }

        // 3. Format check
        if (!"PDF".equalsIgnoreCase(format) && !"EXCEL".equalsIgnoreCase(format)) {
            throw new IllegalArgumentException("Unsupported format: " + format + ". Use PDF or EXCEL.");
        }

        // 4. Selection existence check – fail fast if no selections
        boolean hasSelections = documentSelectionRepository.existsByGeneratedDocumentId(documentId);
        if (!hasSelections) {
            throw new IllegalArgumentException("No selections found for document: " + documentId +
                    ". Cannot generate. Add selections first.");
        }

        log.debug("Validation passed for document {}", documentId);
    }
}