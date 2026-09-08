package com.almanara.edms.document.engine.parser;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.template.dto.DetectedText;
import com.almanara.edms.document.template.dto.TemplateTokenIssue;
import com.almanara.edms.document.template.dto.TemplateValidationResult;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PdfTemplateAnalyzer {

    private final DataFetcherService dataFetcherService;

    /**
     * Analyzes a PDF template for validation.
     * @param pdfInputStream The input stream of the PDF file.
     * @return The validation result.
     * @throws IOException If there is an error reading the PDF file.
     */
    public TemplateValidationResult analyze(InputStream pdfInputStream) throws IOException {
        List<TemplateTokenIssue> issues = new ArrayList<>();
        int tokenCount = 0;

        try (PDDocument doc = Loader.loadPDF(pdfInputStream.readAllBytes())) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            if (form == null) {
                issues.add(new TemplateTokenIssue("PDF", "acroform", null, null, null, false,
                        "No form fields found in the PDF. Please use a PDF with AcroForm fields."));
                return new TemplateValidationResult(false, 0, issues, List.of());
            }

            for (PDField field : form.getFields()) {
                String fieldName = field.getFullyQualifiedName();
                if (!fieldName.contains(".")) {
                    issues.add(new TemplateTokenIssue("PDF", "field '" + fieldName + "'", null,
                            null, null, false,
                            "Field name must follow format 'table.field' (e.g., customers.companyName)"));
                    continue;
                }
                String[] parts = fieldName.split("\\.");
                if (parts.length != 2) {
                    issues.add(new TemplateTokenIssue("PDF", "field '" + fieldName + "'", null,
                            null, null, false,
                            "Field name must have exactly one dot (table.field)"));
                    continue;
                }
                String tableName = parts[0];
                String fieldNameOnly = parts[1];
                tokenCount++;

                if (!dataFetcherService.isTableRegistered(tableName)) {
                    issues.add(new TemplateTokenIssue("PDF", "field '" + fieldName + "'", null,
                            tableName, fieldNameOnly, false,
                            "Table '" + tableName + "' is not registered."));
                    continue;
                }
                try {
                    dataFetcherService.validateFieldNames(tableName, List.of(fieldNameOnly));
                    issues.add(new TemplateTokenIssue("PDF", "field '" + fieldName + "'", null,
                            tableName, fieldNameOnly, true, null));
                } catch (IllegalArgumentException e) {
                    issues.add(new TemplateTokenIssue("PDF", "field '" + fieldName + "'", null,
                            tableName, fieldNameOnly, false, e.getMessage()));
                }
            }
        }

        boolean valid = issues.stream().allMatch(issue -> issue != null && issue.valid());
        return new TemplateValidationResult(valid, tokenCount, issues, List.of());
    }

    public List<DetectedText> extractFieldNames(byte[] pdfBytes) throws IOException {
        List<DetectedText> fields = new ArrayList<>();
        int id = 0;
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            if (form != null) {
                for (PDField field : form.getFields()) {
                    String name = field.getFullyQualifiedName();
                    fields.add(new DetectedText("field" + (id++), name, name));
                }
            }
        }
        return fields;
    }
}