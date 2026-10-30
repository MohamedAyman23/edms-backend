package com.almanara.edms.document.generated;

import java.util.Locale;
import java.util.Map;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * Spec 015 FR-F02-F04: the user-facing name of a generated document's file, {@code {documentNumber}.{extension}}, and
 * its content type. Derived from the database record at read time, so documents generated before spec 015 get the same
 * name without a data migration. The same name is used by the direct download, presigned URLs, e-mail attachments,
 * the {@code downloadFileName} response field and, for new files, the stored {@code fileName}.
 */
public final class GeneratedDocumentFileNames {

    /** Extensions a document file can have (engine output, regenerate uploads) and their content types. */
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "pdf", "application/pdf",
            "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "xlsm", "application/vnd.ms-excel.sheet.macroEnabled.12",
            "xls", "application/vnd.ms-excel",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private static final String FALLBACK_BASE_NAME = "document";
    private static final int MAX_BASE_NAME_LENGTH = 100;

    private GeneratedDocumentFileNames() {
    }

    /** Keeps only [A-Za-z0-9_-], replacing everything else with '_' and bounding the length; blank gives fallback. */
    static String sanitizeComponent(String value, String fallback, int maxLength) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String cleaned = value.replaceAll("[^A-Za-z0-9_-]", "_");
        return cleaned.length() > maxLength ? cleaned.substring(0, maxLength) : cleaned;
    }

    /** The file name for a document number and extension (without the dot); no extension gives the bare base name. */
    public static String of(String documentNumber, String extension) {
        String base = sanitizeComponent(documentNumber, FALLBACK_BASE_NAME, MAX_BASE_NAME_LENGTH);
        return extension == null ? base : base + "." + extension;
    }

    /** The user-facing file name of a document. */
    public static String of(GeneratedDocument document) {
        return of(document.getDocumentNumber(), extension(document.getStorageKey(), document.getMimeType()));
    }

    /** The user-facing file name of a document from its response fields. */
    public static String of(String documentNumber, String storageKey, String mimeType) {
        return of(documentNumber, extension(storageKey, mimeType));
    }

    /**
     * FR-F03: the storage key's last extension, lower-cased, when it is a known document extension; otherwise the
     * extension of a parseable stored MIME type; otherwise none.
     */
    static String extension(String storageKey, String mimeType) {
        if (storageKey != null) {
            int slash = storageKey.lastIndexOf('/');
            int dot = storageKey.lastIndexOf('.');
            if (dot > slash) {
                String extension = storageKey.substring(dot + 1).toLowerCase(Locale.ROOT);
                if (CONTENT_TYPES.containsKey(extension)) {
                    return extension;
                }
            }
        }
        MediaType stored = parse(mimeType);
        if (stored != null) {
            for (Map.Entry<String, String> entry : CONTENT_TYPES.entrySet()) {
                if (MediaType.parseMediaType(entry.getValue()).equalsTypeAndSubtype(stored)) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /**
     * FR-F04: the type of the FR-F03 extension; else the stored MIME type if it parses and is concrete; else the
     * storage object's content type if it parses; else {@code application/octet-stream}. Never throws.
     */
    public static MediaType contentType(String storageKey, String mimeType, String objectContentType) {
        String extension = extension(storageKey, mimeType);
        if (extension != null) {
            return MediaType.parseMediaType(CONTENT_TYPES.get(extension));
        }
        MediaType stored = parse(mimeType);
        if (stored != null && stored.isConcrete()) {
            return stored;
        }
        MediaType object = parse(objectContentType);
        if (object != null && object.isConcrete()) {
            return object;
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }

    private static MediaType parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return MediaType.parseMediaType(value);
        } catch (InvalidMediaTypeException e) {
            return null;
        }
    }
}
