package com.almanara.edms.document.template.service;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Validates that a template storage key is a server-generated one. {@code TemplateMappingService.createFromMapping}
 * stores the working template at {@code templates/<excel|word>/<documentTypeId>/<name>_<uuid><ext>}; a key of any
 * other shape (client-supplied, traversal, foreign prefix) must never be read from storage.
 */
public final class TemplateStorageKeys {

    private static final Pattern SHAPE = Pattern.compile(
            "templates/(?:excel|word)/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/[^/]+");

    private TemplateStorageKeys() {
    }

    /** True for {@code templates/<excel|word>/<uuid>/<file>} without traversal, backslashes or control chars. */
    public static boolean isTemplateKey(String key) {
        if (key == null || !SHAPE.matcher(key).matches() || key.contains("..") || key.contains("\\")) {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            if (Character.isISOControl(key.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Same, and the key's folder must belong to the given document type. */
    public static boolean isTemplateKeyFor(String key, UUID documentTypeId) {
        if (documentTypeId == null || !isTemplateKey(key)) {
            return false;
        }
        String folder = key.substring(key.indexOf('/', "templates/".length()) + 1);
        return folder.startsWith(documentTypeId + "/");
    }

    /** @throws IllegalArgumentException when the key is not a server-generated template key */
    public static String require(String key) {
        if (!isTemplateKey(key)) {
            throw new IllegalArgumentException("Template file is not a server-generated template file.");
        }
        return key;
    }

    /** @throws IllegalArgumentException when the key is not a server-generated key of this document type */
    public static String requireFor(String key, UUID documentTypeId) {
        if (!isTemplateKeyFor(key, documentTypeId)) {
            throw new IllegalArgumentException("Invalid template storageKey for this document type.");
        }
        return key;
    }
}
