package com.almanara.edms.file.service;

import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.common.exception.BadRequestException;

/**
 * The upload rules every {@link FileStorageService} applies before writing an uploaded file: not empty, at most the
 * configured size, a file name, and content whose magic bytes match an allowed type (a declared content type must
 * agree with it). Shared so the R2 and local stores refuse exactly the same files (L3). Violations are
 * {@link BadRequestException}s: their messages are written for the API client.
 */
final class UploadValidation {

    // ----- ALLOWED CONTENT TYPES (FIXED: added .xlsm MIME) -----
    static final String[] ALLOWED_CONTENT_TYPES = {
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/vnd.ms-excel.sheet.macroEnabled.12",  // <-- .xlsm
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.ms-excel.template.macroEnabled.12",
            "application/octet-stream",
            "image/png",
            "image/jpeg"
    };

    private UploadValidation() {
    }

    private static final String PDF = "application/pdf";
    private static final String PNG = "image/png";
    private static final String JPEG = "image/jpeg";
    private static final String XLS = "application/vnd.ms-excel";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String XLSM = "application/vnd.ms-excel.sheet.macroEnabled.12";
    private static final String XLTX = "application/vnd.openxmlformats-officedocument.spreadsheetml.template";
    private static final String XLTM = "application/vnd.ms-excel.template.macroEnabled.12";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String DOC = "application/msword";
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final String MISMATCH = "Unsupported or mismatched file content";
    /** A PDF header may follow up to 1 KB of leading bytes (ISO 32000 implementation note); the others start at 0. */
    private static final int HEADER_LENGTH = 1024;

    /**
     * The checks on the upload: emptiness, declared size, declared content type, a non-blank name, then the real type
     * from the first bytes of the content (which must agree with the declared one). Returns the detected type.
     */
    static String validate(MultipartFile file, DataSize maxFileSize) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("File cannot be empty");
        }
        if (file.getSize() > maxFileSize.toBytes()) {
            throw new BadRequestException(
                    "File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }
        checkContentType(file.getContentType());
        checkFileName(file.getOriginalFilename());
        return detect(file);
    }

    /** The detected type of a multipart file, reading only its first bytes. */
    static String detect(MultipartFile file) {
        return detect(readHeader(file), file.getOriginalFilename(), file.getContentType());
    }

    /** Returns the detected content type. */
    static String validate(byte[] content, String fileName, String contentType, DataSize maxFileSize) {
        if (content == null || content.length == 0) {
            throw new BadRequestException("File content cannot be empty");
        }
        checkFileName(fileName);
        if (content.length > maxFileSize.toBytes()) {
            throw new BadRequestException(
                    "File size exceeds maximum allowed: " + maxFileSize.toMegabytes() + " MB");
        }
        checkContentType(contentType);
        return detect(content, fileName, contentType);
    }

    private static byte[] readHeader(MultipartFile file) {
        try (java.io.InputStream in = file.getInputStream()) {
            return in.readNBytes(HEADER_LENGTH);
        } catch (java.io.IOException e) {
            throw new BadRequestException("File content could not be read");
        }
    }

    /**
     * The real type from the magic bytes. A ZIP container is accepted only as docx/xlsx/xlsm/xltx/xltm and an OLE
     * container only as xls/doc, by file extension; the declared type (if any, and not octet-stream) must equal the
     * detected one, except that browsers may declare any Excel workbook as application/vnd.ms-excel.
     */
    static String detect(byte[] content, String fileName, String declaredContentType) {
        String detected = detectFromBytes(content, extensionOf(fileName));
        if (declaredContentType != null) {
            String declared = declaredContentType;
            int semicolon = declared.indexOf(';');
            if (semicolon >= 0) {
                declared = declared.substring(0, semicolon);
            }
            declared = declared.trim();
            boolean excelAlias = XLS.equalsIgnoreCase(declared) && detected.startsWith("application/vnd.")
                    && !DOCX.equals(detected);
            if (!declared.isEmpty() && !OCTET_STREAM.equalsIgnoreCase(declared)
                    && !detected.equalsIgnoreCase(declared) && !excelAlias) {
                throw new BadRequestException(MISMATCH);
            }
        }
        return detected;
    }

    private static String detectFromBytes(byte[] c, String extension) {
        if (c == null) {
            throw new BadRequestException(MISMATCH);
        }
        if (containsPdfHeader(c)) {
            return PDF;
        }
        if (startsWith(c, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return PNG;
        }
        if (startsWith(c, 0xFF, 0xD8, 0xFF)) {
            return JPEG;
        }
        if (startsWith(c, 0x50, 0x4B, 0x03, 0x04)) {
            switch (extension) {
                case "docx":
                    return DOCX;
                case "xlsx":
                    return XLSX;
                case "xlsm":
                    return XLSM;
                case "xltx":
                    return XLTX;
                case "xltm":
                    return XLTM;
                default:
                    throw new BadRequestException(MISMATCH);
            }
        }
        if (startsWith(c, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)) {
            if ("xls".equals(extension)) {
                return XLS;
            }
            if ("doc".equals(extension)) {
                return DOC;
            }
        }
        throw new BadRequestException(MISMATCH);
    }

    private static boolean containsPdfHeader(byte[] content) {
        byte[] header = { '%', 'P', 'D', 'F', '-' };
        for (int start = 0; start + header.length <= content.length; start++) {
            boolean match = true;
            for (int i = 0; i < header.length && match; i++) {
                match = content[start + i] == header[i];
            }
            if (match) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(byte[] content, int... prefix) {
        if (content.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((content[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).trim().toLowerCase(java.util.Locale.ROOT);
    }

    static void requireKey(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Storage key cannot be empty");
        }
    }

    private static void checkFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new BadRequestException("File name cannot be empty");
        }
    }

    private static void checkContentType(String contentType) {
        if (contentType != null && !isAllowedContentType(contentType)) {
            throw new BadRequestException(
                    "File type not allowed: " + contentType + ". Allowed: " + String.join(", ", ALLOWED_CONTENT_TYPES));
        }
    }

    private static boolean isAllowedContentType(String contentType) {
        for (String allowed : ALLOWED_CONTENT_TYPES) {
            if (allowed.equalsIgnoreCase(contentType)) {
                return true;
            }
        }
        return false;
    }
}
