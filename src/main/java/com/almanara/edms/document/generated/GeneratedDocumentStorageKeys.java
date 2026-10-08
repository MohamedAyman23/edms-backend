package com.almanara.edms.document.generated;

/**
 * Validates that a storage key is a server-generated document key. Rendering writes
 * {@code generated/<pdf|excel|word>/<name>} and regenerate writes
 * {@code generated/<pdf|excel>/<type-code>/<name>_<uuid>.<ext>}; anything else stored on a document
 * (the {@code documents/pending/...} placeholder, client-supplied or legacy values) must never be
 * read from storage.
 */
public final class GeneratedDocumentStorageKeys {

    private static final String PREFIX = "generated/";

    private GeneratedDocumentStorageKeys() {
    }

    public static boolean isGenerated(String key) {
        if (key == null || !key.startsWith(PREFIX) || key.contains("..") || key.contains("\\")
                || key.contains("//") || key.endsWith("/")) {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            if (Character.isISOControl(key.charAt(i))) {
                return false;
            }
        }
        String rest = key.substring(PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return false;
        }
        String folder = rest.substring(0, slash);
        return folder.equals("pdf") || folder.equals("excel") || folder.equals("word");
    }

    /** @throws IllegalArgumentException when the key is not a server-generated document key */
    public static String require(String key) {
        if (!isGenerated(key)) {
            throw new IllegalArgumentException("Document file is not a server-generated file.");
        }
        return key;
    }
}
