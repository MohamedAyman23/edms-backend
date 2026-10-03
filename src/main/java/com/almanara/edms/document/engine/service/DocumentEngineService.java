package com.almanara.edms.document.engine.service;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.GeneratedDocumentStorageKeys;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.service.TemplateStorageKeys;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentEngineService {

        private final DocumentConversionService conversionService;
        private final SignatureStamper signatureStamper;
        private final SignatureService signatureService;
        private final DocumentGenerationTransactionService transactionService;
        private final ExcelTemplateRenderer excelTemplateRenderer;
        private final FileStorageService fileStorageService;
        private final GeneratedDocumentService generatedDocumentService;
        private final DocumentSelectionRepository documentSelectionRepository;
        private final WordFileTemplateRenderer wordFileTemplateRenderer;
        private final DataFetcherService dataFetcherService;

        /**
         * Generates a document for the given ID and format.
         * @param documentId The ID of the document to generate.
         * @param formatValue The desired output format (PDF, EXCEL, WORD).
         * @return A response containing details of the generated document.
         * @throws IllegalArgumentException If the document ID or format is invalid, or if the document is not in a valid state for generation.
         * @throws IllegalStateException If the generated content is invalid or missing for the specified format.
         */
        public GeneratedDocumentResponse generateDocument(UUID documentId, String formatValue) {
                return generateDocument(documentId, formatValue, null);
        }

        /**
         * Generates a document, stamping {@code signatureOverride} when given
         * instead of the signature resolved from the document/template.
         */
        public GeneratedDocumentResponse generateDocument(UUID documentId, String formatValue,
                        UUID signatureOverride) {
                return generateDocument(documentId, formatValue, signatureOverride, null);
        }

        /**
         * Generates a document on behalf of {@code requester} (the user who asked for it). A supplied
         * signature override or {@code _signatureId} must belong to the requester; otherwise generation
         * fails with {@link IllegalArgumentException} before anything is rendered or stamped. With no
         * requester only the template's pinned signature is stamped.
         */
        public GeneratedDocumentResponse generateDocument(UUID documentId, String formatValue,
                        UUID signatureOverride, String requester) {
                DocumentFormat format = DocumentFormat.fromString(formatValue);
                log.info("Starting document generation for: {} (format: {})", documentId, format);

                // Load doc + its template version once
                GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);
                TemplateVersion templateVersion = doc.getTemplateVersion();
                if (templateVersion == null) {
                        throw new IllegalStateException(
                                        "No template version associated with document " + documentId);
                }
                TemplateVersion.SourceType sourceType = templateVersion.getSourceType();
                // The file this generation replaces (a requeued document keeps its previous storage reference).
                String previousStorageKey = doc.getStorageKey();

                // Never read a template object whose key is not a server-generated template key.
                TemplateStorageKeys.require(templateVersion.getStorageKey());

                // Authorization first: nothing is rendered or stamped for a foreign signature.
                Signature sig = resolveSignatureForStamping(doc, templateVersion, signatureOverride, requester);

                RenderedDocument rendered = transactionService.loadAndRender(documentId, format);

                // ---- 1. Render the template in its NATIVE shape ----
                byte[] renderedNative;
                switch (sourceType) {
                        case UPLOADED_EXCEL -> renderedNative = excelTemplateRenderer.render(
                                        templateVersion.getStorageKey(), rendered.context());
                        case UPLOADED_WORD -> renderedNative = wordFileTemplateRenderer.render(
                                        templateVersion.getStorageKey(), rendered.context());
                        default -> throw new IllegalArgumentException(
                                        "Only Excel and Word templates are supported. " +
                                                        "PDF and Designer templates are no longer accepted (PDF is derived).");
                }

                // ---- 2. Stamp the resolved signature ----
                if (sig != null) {
                        UUID signatureId = sig.getId();
                        FileDownloadResponse sigDownload = fileStorageService.downloadFile(sig.getStorageKey());
                        if (sigDownload == null) {
                                log.warn("Signature {} image (storage key '{}') could not be downloaded — skipping.",
                                                signatureId, sig.getStorageKey());
                        } else {
                                byte[] sigImage = sigDownload.content();
                                try {
                                        renderedNative = switch (sourceType) {
                                                case UPLOADED_EXCEL -> signatureStamper.stampExcel(renderedNative, sigImage);
                                                case UPLOADED_WORD -> signatureStamper.stampWord(renderedNative, sigImage);
                                                default -> renderedNative;
                                        };
                                        log.info("Stamped signature {} onto document {}", signatureId, documentId);
                                } catch (IOException e) {
                                        throw new RuntimeException(
                                                        "Failed to stamp signature " + signatureId + " onto document "
                                                                        + documentId,
                                                        e);
                                }
                        }
                }

                // ---- 3. Decide the final export format ----
                boolean templateIsExcel = sourceType == TemplateVersion.SourceType.UPLOADED_EXCEL;
                boolean templateIsWord = sourceType == TemplateVersion.SourceType.UPLOADED_WORD;
                boolean wantsPdf = format == DocumentFormat.PDF;

                // The requested format must be PDF (always derivable via conversion) or
                // match the template's own native type. Without this, requesting e.g.
                // EXCEL against a Word-sourced template silently returned a .docx file
                // instead of failing — "format" was otherwise ignored for non-PDF requests.
                if (!wantsPdf) {
                        if (format == DocumentFormat.EXCEL && !templateIsExcel) {
                                throw new IllegalArgumentException(
                                                "EXCEL was requested but template version " + templateVersion.getId()
                                                                + " is not an uploaded Excel template.");
                        }
                        if (format == DocumentFormat.WORD && !templateIsWord) {
                                throw new IllegalArgumentException(
                                                "WORD was requested but template version " + templateVersion.getId()
                                                                + " is not an uploaded Word template.");
                        }
                }

                byte[] fileContent;
                String fileExtension;
                String mimeType;
                String formatFolder;

                if (wantsPdf && (templateIsExcel || templateIsWord)) {
                        // PDF conversion path. The source extension matters for LibreOffice —
                        // it needs to know whether to invoke the Calc or Writer filter. For
                        // Excel we read the extension off the storage key so that an .xlsm /
                        // .xltx / .xltm template still converts correctly; for Word, only
                        // .docx is accepted so we can hard-code it.
                        String srcExt = templateIsExcel
                                        ? resolveExcelSourceExtension(templateVersion.getStorageKey())
                                        : "docx";
                        fileContent = conversionService.toPdf(renderedNative, srcExt);
                        fileExtension = ".pdf";
                        mimeType = "application/pdf";
                        formatFolder = "pdf";
                } else if (templateIsExcel) {
                        // Native Excel output — preserve the template's original extension
                        // (.xlsx / .xlsm / .xltx / .xltm) and pick the matching MIME type, so
                        // a macro-enabled template doesn't get silently renamed to .xlsx.
                        fileContent = renderedNative;
                        String storageKey = templateVersion.getStorageKey();
                        String ext = getExtensionFromStorageKey(storageKey);
                        fileExtension = ext.isBlank() ? ".xlsx" : ext;
                        mimeType = getMimeTypeForExtension(fileExtension);
                        formatFolder = "excel";
                } else {
                        fileContent = renderedNative;
                        fileExtension = ".docx";
                        mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                        formatFolder = "word";
                }

                // ----- Build meaningful file name -----
                String docTypeName = sanitizeFileName(rendered.context().documentTypeName());
                String docNumber = rendered.context().documentNumber();
                String finalFileName = docTypeName + "_" + docNumber + fileExtension;

                String customKey = "generated/" + formatFolder + "/" + finalFileName;

                FileUploadResponse uploadResponse = fileStorageService.uploadFileWithKey(
                                fileContent, customKey, mimeType);

                GeneratedDocumentResponse response = transactionService.persistGeneratedFile(
                                documentId, uploadResponse, mimeType);

                // Only now, with the new file stored and persisted, is the replaced object safe to remove.
                deleteReplacedFile(previousStorageKey, uploadResponse.storageKey(), documentId);

                log.info("Document generated successfully: {} (version: {}) -> stored as {}",
                                response.documentNumber(), response.documentVersion(), customKey);
                return response;
        }

        /**
         * Deletes the object a successful generation replaced. Best-effort (the document is already COMPLETED),
         * and only for a real generated file ({@code generated/...}) other than the new one: never the
         * placeholder of a first generation, the new key itself, or anything outside the generated area.
         */
        private void deleteReplacedFile(String previousKey, String newKey, UUID documentId) {
                if (previousKey == null || previousKey.equals(newKey)
                                || !GeneratedDocumentStorageKeys.isGenerated(previousKey)) {
                        return;
                }
                try {
                        fileStorageService.deleteFile(previousKey);
                        log.info("Deleted replaced file of document {}: {}", documentId, previousKey);
                } catch (Exception e) {
                        log.warn("Could not delete replaced file of document {} ({}): {}", documentId, previousKey,
                                        e.getMessage());
                }
        }

        /**
         * Rejects, as a permanent failure, a signature override or {@code _signatureId} that the
         * requester does not own. Called by the worker before generation so the failure is final.
         */
        public void validateSignatureAccess(UUID documentId, UUID signatureOverride, String requester) {
                GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(documentId);
                TemplateVersion templateVersion = doc.getTemplateVersion();
                if (templateVersion == null) {
                        return; // reported by validateBeforeGeneration
                }
                resolveSignatureForStamping(doc, templateVersion, signatureOverride, requester);
        }

        /**
         * Resolves which signature (if any) to stamp on this document.
         *
         * Priority:
         *   1. Per-generation override (message signatureId).
         *   2. The document's runtimeValues {@code "_signatureId"}, if present and well-formed.
         *   3. The template version's pinned signature (validated against the template author when pinned).
         *   4. Null — no signature stamped.
         *
         * Cases 1 and 2 are user-supplied and must belong to {@code requester}; otherwise
         * {@link IllegalArgumentException} is thrown (permanent failure, never silently skipped).
         */
        private Signature resolveSignatureForStamping(GeneratedDocument doc, TemplateVersion templateVersion,
                        UUID signatureOverride, String requester) {
                UUID requested = signatureOverride != null ? signatureOverride : runtimeSignatureId(doc);
                if (requested != null) {
                        Signature owned = signatureService.resolveForStamping(requested, requester);
                        if (owned == null) {
                                throw new IllegalArgumentException(
                                                "Signature not found or not owned by the requesting user: " + requested);
                        }
                        return owned;
                }
                if (templateVersion.getSignature() == null) {
                        return null;
                }
                UUID pinnedId = templateVersion.getSignature().getId();
                Signature pinned = signatureService.resolveForStamping(pinnedId);
                if (pinned == null) {
                        log.warn("Signature {} was not found or is inactive — skipping.", pinnedId);
                }
                return pinned;
        }

        private UUID runtimeSignatureId(GeneratedDocument doc) {
                var rv = doc.getRuntimeValues();
                if (rv != null) {
                        String raw = rv.get("_signatureId");
                        if (raw != null && !raw.isBlank()) {
                                try {
                                        return UUID.fromString(raw);
                                } catch (IllegalArgumentException e) {
                                        log.warn("Invalid _signatureId in runtime values: {}", raw);
                                }
                        }
                }
                return null;
        }

        // ---------- Helper Methods ----------

        /**
         * Extracts the file extension from a storage key, including the leading dot.
         * Returns an empty string when the storage key has no extension.
         *
         * Example: "templates/excel/{docTypeId}/Packing_List_<uuid>.xlsm" -> ".xlsm"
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
         * Maps an Excel storage key to the extension LibreOffice needs for PDF conversion.
         * Falls back to "xlsx" if the storage key has no extension or the extension
         * is not one LibreOffice recognises.
         */
        private String resolveExcelSourceExtension(String storageKey) {
                String ext = getExtensionFromStorageKey(storageKey).toLowerCase();
                if (ext.startsWith(".")) {
                        ext = ext.substring(1);
                }
                return switch (ext) {
                        case "xlsx", "xlsm", "xltx", "xltm" -> ext;
                        default -> "xlsx";
                };
        }

        /**
         * Returns the MIME type for a given file extension. Accepts the extension
         * with or without a leading dot.
         */
        private String getMimeTypeForExtension(String extension) {
                if (extension == null || extension.isBlank()) {
                        return "application/octet-stream";
                }
                String ext = extension.startsWith(".") ? extension.toLowerCase() : ("." + extension.toLowerCase());
                return switch (ext) {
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
        @Async("documentGenerationExecutor")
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

                var sourceType = templateVersion.getSourceType();
                if (sourceType != TemplateVersion.SourceType.UPLOADED_EXCEL
                                && sourceType != TemplateVersion.SourceType.UPLOADED_WORD) {
                        throw new IllegalArgumentException(
                                        "Only Excel and Word templates are supported. Source type was: " + sourceType);
                }

                if (templateVersion.getStorageKey() == null
                                || templateVersion.getStorageKey().isBlank()) {
                        throw new IllegalArgumentException("Template file not found for document type: "
                                        + doc.getDocumentType().getCode()
                                        + " (sourceType=" + sourceType + ")");
                }

                TemplateStorageKeys.require(templateVersion.getStorageKey());

                DocumentFormat.fromString(format);

                boolean hasSelections = documentSelectionRepository.existsByGeneratedDocumentId(documentId);
                if (!hasSelections) {
                        throw new IllegalArgumentException("No selections found for document: " + documentId +
                                        ". Cannot generate. Add selections first.");
                }

                // Selected rows that no longer exist / are inactive are a permanent failure, never dropped.
                for (var selection : documentSelectionRepository.findByGeneratedDocumentId(documentId)) {
                        Class<?> entityClass = dataFetcherService.resolveEntityClass(selection.getTableName());
                        if (entityClass == null) {
                                continue; // reported when the data is loaded
                        }
                        // Persisted selections can predate the limit: reject them before any fetch or render work.
                        dataFetcherService.requireWithinRowLimit(
                                        selection.getRowIds() == null ? 0 : selection.getRowIds().size(),
                                        selection.getTableName());
                        int missing = dataFetcherService.countMissingRows(entityClass, selection.getRowIds());
                        if (missing > 0) {
                                throw new IllegalArgumentException("Selected rows are missing or inactive for table "
                                                + selection.getTableName() + ": " + missing);
                        }
                }

                log.debug("Validation passed for document {}", documentId);
        }
}