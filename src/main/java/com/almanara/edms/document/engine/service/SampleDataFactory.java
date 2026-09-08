package com.almanara.edms.document.engine.service;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.parser.PdfTemplateAnalyzer;
import com.almanara.edms.document.template.dto.TemplateBlockInfo;
import com.almanara.edms.document.template.dto.TemplateTokenIssue;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.type.entity.DocumentType;
import lombok.RequiredArgsConstructor;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.springframework.stereotype.Service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SampleDataFactory {

    private final PdfTemplateAnalyzer pdfAnalyzer;

    /**
     * Builds a sample document context based on the analyzed template and document type.
     */
    public DocumentContext buildSampleContext(AnalyzedTemplate analyzed, DocumentType documentType) {
        Map<String, Set<String>> fieldsByTable = new LinkedHashMap<>();

        for (TemplateBlockInfo block : analyzed.repeatingBlocks()) {
            fieldsByTable.computeIfAbsent(block.tableName().toLowerCase(), k -> new LinkedHashSet<>())
                    .addAll(block.fields());
        }
        analyzed.tokens().forEach(t -> {
            if (!"document".equals(t.tableName())) {
                fieldsByTable.computeIfAbsent(t.tableName().toLowerCase(), k -> new LinkedHashSet<>())
                        .add(t.fieldName());
            }
        });

        List<TableData> tables = new ArrayList<>();
        for (var entry : fieldsByTable.entrySet()) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 1; i <= 2; i++) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (String field : entry.getValue()) {
                    row.put(field, sampleValue(field, i));
                }
                rows.add(row);
            }
            tables.add(new TableData(entry.getKey(), rows));
        }

        return new DocumentContext(
                "SAMPLE-0001",
                documentType != null ? documentType.getCode() : "SAMPLE",
                documentType != null ? documentType.getName() : "Sample Document",
                "DRAFT",
                "1.0",
                Instant.now(),
                Map.of("preview", true),
                tables,
                Map.of()); // NEW — no runtime input for a sample/preview context
    }

    /**
     * Builds a sample document context from a PDF file.
     */
    public DocumentContext buildSampleContextFromPdf(byte[] pdfBytes, DocumentType documentType) {
        try (ByteArrayInputStream is = new ByteArrayInputStream(pdfBytes)) {
            TemplateValidationResult result = pdfAnalyzer.analyze(is);
            Map<String, Set<String>> fieldsByTable = new LinkedHashMap<>();
            for (TemplateTokenIssue issue : result.issues()) {
                if (issue.valid() && issue.tableName() != null && issue.fieldName() != null) {
                    fieldsByTable.computeIfAbsent(issue.tableName().toLowerCase(), k -> new LinkedHashSet<>())
                            .add(issue.fieldName());
                }
            }
            List<TableData> tables = new ArrayList<>();
            for (var entry : fieldsByTable.entrySet()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (int i = 1; i <= 2; i++) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (String field : entry.getValue()) {
                        row.put(field, sampleValue(field, i));
                    }
                    rows.add(row);
                }
                tables.add(new TableData(entry.getKey(), rows));
            }
            return new DocumentContext(
                    "SAMPLE-0001",
                    documentType != null ? documentType.getCode() : "SAMPLE",
                    documentType != null ? documentType.getName() : "Sample Document",
                    "DRAFT",
                    "1.0",
                    Instant.now(),
                    Map.of("preview", true),
                    tables,
                    Map.of()); // NEW
        } catch (IOException e) {
            throw new RuntimeException("Failed to analyze PDF for sample data", e);
        }
    }

    /**
     * Builds a sample document context from a Word file.
     */
    public DocumentContext buildSampleContextFromWord(byte[] docxBytes, DocumentType documentType) {
        // We can reuse the same logic as Excel/PDF: extract placeholders and build
        // sample rows.
        // For simplicity, we can use a generic method that extracts tokens from the
        // Word file.
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
                XWPFDocument doc = new XWPFDocument(bais)) {
            Map<String, Set<String>> fieldsByTable = new LinkedHashMap<>();
            Pattern tokenPattern = Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");
            for (XWPFParagraph paragraph : doc.getParagraphs()) {
                String text = paragraph.getText();
                if (text == null)
                    continue;
                Matcher m = tokenPattern.matcher(text);
                while (m.find()) {
                    String tableName = m.group(1);
                    String fieldName = m.group(2);
                    if (!"document".equals(tableName)) {
                        fieldsByTable.computeIfAbsent(tableName.toLowerCase(), k -> new LinkedHashSet<>())
                                .add(fieldName);
                    }
                }
            }
            // Build tables with 2 sample rows
            List<TableData> tables = new ArrayList<>();
            for (var entry : fieldsByTable.entrySet()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                for (int i = 1; i <= 2; i++) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (String field : entry.getValue()) {
                        row.put(field, sampleValue(field, i));
                    }
                    rows.add(row);
                }
                tables.add(new TableData(entry.getKey(), rows));
            }
            return new DocumentContext(
                    "SAMPLE-0001",
                    documentType != null ? documentType.getCode() : "SAMPLE",
                    documentType != null ? documentType.getName() : "Sample Document",
                    "DRAFT",
                    "1.0",
                    Instant.now(),
                    Map.of("preview", true),
                    tables,
                    Map.of()); // NEW
        } catch (IOException e) {
            throw new RuntimeException("Failed to analyze Word for sample data", e);
        }
    }

    /**
     * Generates a sample value for a given field and row number.
     */
    private Object sampleValue(String field, int rowNumber) {
        String lower = field.toLowerCase();
        boolean numeric = lower.contains("qty") || lower.contains("quantity") || lower.contains("amount")
                || lower.contains("price") || lower.contains("weight") || lower.contains("total");
        return numeric ? 10.0 * rowNumber : "Sample " + field + " " + rowNumber;
    }
}