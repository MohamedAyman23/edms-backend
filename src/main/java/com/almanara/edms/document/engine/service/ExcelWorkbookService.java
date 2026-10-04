package com.almanara.edms.document.engine.service;

import java.io.IOException;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.document.engine.excel.ExcelWorkbookSupport;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.renderer.PoiResourceLimits;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ExcelWorkbookService {

    /**
     * Opens an Excel workbook from a byte array.
     */
    public Workbook open(byte[] bytes) {
        try {
            return ExcelWorkbookSupport.open(bytes);
        } catch (IOException e) {
            if (PoiResourceLimits.isLimitViolation(e)) {
                throw new TemplateResourceLimitException("Excel template exceeds the allowed size limits.", e);
            }
            throw new IllegalArgumentException("Invalid or unsupported Excel workbook.", e);
        }
    }

    /**
     * Opens an Excel workbook from a multipart file.
     */
    public Workbook open(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Excel file is empty.");
        }
        try {
            return ExcelWorkbookSupport.open(file.getBytes());
        } catch (IOException e) {
            if (PoiResourceLimits.isLimitViolation(e)) {
                throw new TemplateResourceLimitException("Excel template exceeds the allowed size limits.", e);
            }
            throw new IllegalArgumentException("Invalid or unsupported Excel workbook.", e);
        }
    }

    /**
     * Detects the extension of an Excel file.
     */
    public String detectExtension(MultipartFile file) {
        if (file == null) {
            throw new IllegalArgumentException("Excel file is required.");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("Excel filename is required.");
        }
        return ExcelWorkbookSupport.extension(filename);
    }

    /**
     * Detects the MIME type of an Excel file based on its extension.
     */
    public String detectMimeType(String extension) {
        return ExcelWorkbookSupport.mimeType(extension);
    }

    /**
     * Checks if the given workbook is an XLSX family workbook.
     */
    public boolean isXlsxFamily(Workbook workbook) {
        return workbook instanceof XSSFWorkbook;
    }

    /**
     * Checks if the given workbook is a legacy XLS workbook.
     */
    public boolean isLegacyXls(Workbook workbook) {
        return workbook instanceof HSSFWorkbook;
    }

    /**
     * Checks if the given workbook is an XLSX workbook.
     */
    public boolean isXlsx(Workbook workbook) {
        return workbook instanceof XSSFWorkbook;
    }
}