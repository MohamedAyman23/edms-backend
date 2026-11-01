package com.almanara.edms.common.exception;

/**
 * Marker for an exception whose message may name a storage key or path. Such an exception must not be logged with its
 * message or stack trace; see {@link com.almanara.edms.common.web.StorageLogSafety}.
 */
public interface StorageIdentifyingException {
}
