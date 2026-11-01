package com.almanara.edms.common.web;

import java.nio.file.FileSystemException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import com.almanara.edms.common.exception.StorageIdentifyingException;

/**
 * Helpers to keep storage keys and paths out of the logs: an exception chain that may carry one is logged by class
 * names only.
 */
public final class StorageLogSafety {

    private StorageLogSafety() {
    }

    /** True when any throwable in the cause chain may name a storage key or path in its message. */
    public static boolean identifiesStorage(Throwable t) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cur = t; cur != null && seen.add(cur); cur = cur.getCause()) {
            if (cur instanceof StorageIdentifyingException || cur instanceof FileSystemException) {
                return true;
            }
        }
        return false;
    }

    /** Simple class names of the cause chain joined with " <- ", never a message. */
    public static String classChain(Throwable t) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        StringBuilder chain = new StringBuilder();
        for (Throwable cur = t; cur != null && seen.add(cur); cur = cur.getCause()) {
            if (!chain.isEmpty()) {
                chain.append(" <- ");
            }
            chain.append(cur.getClass().getSimpleName());
        }
        return chain.toString();
    }
}
