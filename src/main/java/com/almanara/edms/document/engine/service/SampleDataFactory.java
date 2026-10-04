package com.almanara.edms.document.engine.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.template.dto.TemplateBlockInfo;
import com.almanara.edms.document.type.entity.DocumentType;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class SampleDataFactory {

    /** Sample children per parent row of each relation. */
    private static final int SAMPLE_CHILDREN = 2;

    /**
     * Builds a sample document context based on the analyzed Excel template and document type.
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
                rows.add(sampleRow(entry.getValue(), i));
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
                Map.of());
    }

    /**
     * Builds a sample document context from a Word file.
     */
    public DocumentContext buildSampleContextFromWord(byte[] docxBytes, DocumentType documentType) {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
                XWPFDocument doc = new XWPFDocument(bais)) {
            Map<String, Set<String>> fieldsByTable = new LinkedHashMap<>();
            Pattern tokenPattern = Pattern
                    .compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");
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
                    Map.of());
        } catch (IOException e) {
            throw new RuntimeException("Failed to analyze Word for sample data", e);
        }
    }

    /**
     * A sample row with the given fields. A relation field ({@code items.productName}) gives the row
     * {@value #SAMPLE_CHILDREN} children under the relation's key, so a master/detail preview shows repeated rows.
     */
    private Map<String, Object> sampleRow(Set<String> fields, int rowNumber) {
        Map<String, Object> row = new LinkedHashMap<>();
        Map<String, Set<String>> childFields = new LinkedHashMap<>();
        for (String field : fields) {
            int dot = field.indexOf('.');
            if (dot < 0) {
                row.put(field, sampleValue(field, rowNumber));
            } else {
                childFields.computeIfAbsent(field.substring(0, dot), k -> new LinkedHashSet<>())
                        .add(field.substring(dot + 1));
            }
        }
        childFields.forEach((relation, relationFields) -> {
            List<Map<String, Object>> children = new ArrayList<>();
            for (int child = 1; child <= SAMPLE_CHILDREN; child++) {
                children.add(sampleRow(relationFields, child));
            }
            row.put(ChildRows.keyFor(relation), new ChildRows(children));
        });
        return row;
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