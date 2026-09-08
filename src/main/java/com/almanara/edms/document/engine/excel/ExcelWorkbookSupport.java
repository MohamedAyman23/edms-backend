package com.almanara.edms.document.engine.excel;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import lombok.experimental.UtilityClass;

@UtilityClass
public class ExcelWorkbookSupport {

    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            "xlsx", "xlsm", "xltx", "xltm");

    /**
     * Opens an Excel workbook from a byte array.
     * @param bytes The byte array representing the Excel file.
     * @return The opened workbook.
     * @throws IOException If an error occurs while reading the file.
     */
    public static Workbook open(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Excel file is empty.");
        }
        Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes));
        if (workbook == null) {
            throw new IllegalArgumentException("Failed to create workbook – unknown error.");
        }
        if (!(workbook instanceof XSSFWorkbook)) {
            workbook.close();
            throw new IllegalArgumentException(
                    "Unsupported Excel format. Supported formats: .xlsx, .xlsm, .xltx, .xltm");
        }
        return workbook;
    }

    /**
     * Gets the extension of an Excel file.
     * @param filename The name of the Excel file.
     * @return The extension of the Excel file.
     * @throws IllegalArgumentException If the filename is invalid.
     */
    public static String extension(String filename) {
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("Excel filename is required.");
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            throw new IllegalArgumentException("Excel file must have an extension.");
        }
        String extension = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!SUPPORTED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException(
                    "Unsupported Excel extension '." + extension +
                    "'. Supported: " + SUPPORTED_EXTENSIONS);
        }
        return extension;
    }

    /**
     * Detects the MIME type of an Excel file based on its extension.
     * @param extension The extension of the Excel file.
     * @return The MIME type of the Excel file.
     * @throws IllegalArgumentException If the extension is unsupported.
     */
    public static boolean isSupportedExtension(String filename) {
        try {
            extension(filename);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Gets the MIME type of an Excel file based on its extension.
     * @param extension The extension of the Excel file.
     * @return The MIME type of the Excel file.
     * @throws IllegalArgumentException If the extension is unsupported.
     */
    public static String mimeType(String extension) {
        if (extension == null) {
            throw new IllegalArgumentException("Excel extension is required.");
        }
        return switch (extension.toLowerCase(Locale.ROOT)) {
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12";
            case "xltx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.template";
            case "xltm" -> "application/vnd.ms-excel.template.macroEnabled.12";
            default -> throw new IllegalArgumentException("Unsupported Excel extension: ." + extension);
        };
    }

    /**
     * Normalizes an Excel file extension to a standard format.
     * @param extension The extension of the Excel file.
     * @return The normalized extension of the Excel file.
     * @throws IllegalArgumentException If the extension is unsupported.
     */
    public static String normalizeExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            throw new IllegalArgumentException("Excel extension is required.");
        }
        String normalized = extension.startsWith(".") ? extension.substring(1) : extension;
        normalized = normalized.toLowerCase(Locale.ROOT);
        if (!SUPPORTED_EXTENSIONS.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported Excel extension: ." + normalized);
        }
        return normalized;
    }
}