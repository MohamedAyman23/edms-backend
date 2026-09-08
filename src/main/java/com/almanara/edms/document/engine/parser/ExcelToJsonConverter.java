package com.almanara.edms.document.engine.parser;

import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelToJsonConverter {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");
    private final ObjectMapper objectMapper;

    public String convert(MultipartFile excelFile) throws IOException {
        try (Workbook workbook = new XSSFWorkbook(excelFile.getInputStream())) {
            Sheet sheet = workbook.getSheetAt(0);
            Map<String, Set<String>> tableFields = new HashMap<>();

            // Scan all cells for placeholders
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() == CellType.STRING) {
                        String value = cell.getStringCellValue();
                        var matcher = PLACEHOLDER_PATTERN.matcher(value);
                        while (matcher.find()) {
                            String tableName = matcher.group(1);
                            String fieldName = matcher.group(2);
                            tableFields.computeIfAbsent(tableName, k -> new HashSet<>()).add(fieldName);
                        }
                    }
                }
            }

            // If no placeholders, treat sheet as a table with header row as fields
            if (tableFields.isEmpty()) {
                Row headerRow = sheet.getRow(0);
                if (headerRow != null) {
                    Set<String> fields = new HashSet<>();
                    for (Cell cell : headerRow) {
                        String header = cell.getStringCellValue();
                        if (header != null && !header.isBlank()) {
                            fields.add(header);
                        }
                    }
                    String tableName = sheet.getSheetName().toLowerCase().replaceAll("\\s+", "_");
                    if (!fields.isEmpty()) {
                        tableFields.put(tableName, fields);
                    }
                }
            }

            // Build JSON
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("page", Map.of("size", "A4", "orientation", "PORTRAIT"));

            List<Map<String, Object>> elements = new ArrayList<>();
            int yPosition = 150;
            for (Map.Entry<String, Set<String>> entry : tableFields.entrySet()) {
                Map<String, Object> tableElement = new LinkedHashMap<>();
                tableElement.put("type", "TABLE");
                tableElement.put("tableName", entry.getKey());
                tableElement.put("fields", new ArrayList<>(entry.getValue()));
                tableElement.put("x", 50);
                tableElement.put("y", yPosition);
                elements.add(tableElement);
                yPosition += 50;
            }

            json.put("elements", elements);
            return objectMapper.writeValueAsString(json);
        }
    }
}