package com.almanara.edms.common.cache;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * F7: cache key for paged list queries ({@code filters}, {@code search}, {@code pageable}).
 *
 * The inputs are written in a length-prefixed binary form (so {@code ["a,b"]} and {@code ["a", "b"]}, or a null
 * and an empty search, never encode the same way) and hashed with SHA-256. Unlike {@code Objects.hash}, two
 * different queries cannot realistically share a key, so one query can never be served another query's page.
 *
 * Usage: {@code key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)"}.
 */
public final class ListCacheKey {

    private static final int NULL = -1;
    private static final String VERSION = "list-v1";

    private ListCacheKey() {
    }

    /** Returns the lowercase hex SHA-256 of the canonical encoding of the list-query inputs. */
    public static String of(List<String> filters, String search, Pageable pageable) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writeString(out, VERSION);
            writeFilters(out, filters);
            writeString(out, search);
            writePageable(out, pageable);
        } catch (IOException e) {
            throw new UncheckedIOException(e); // in-memory stream; cannot happen
        }
        return HexFormat.of().formatHex(sha256(bytes.toByteArray()));
    }

    private static void writeFilters(DataOutputStream out, List<String> filters) throws IOException {
        if (filters == null) {
            out.writeInt(NULL);
            return;
        }
        out.writeInt(filters.size());
        for (String filter : filters) {
            writeString(out, filter);
        }
    }

    private static void writePageable(DataOutputStream out, Pageable pageable) throws IOException {
        if (pageable == null) {
            out.writeInt(NULL);
            return;
        }
        if (pageable.isPaged()) {
            out.writeInt(1);
            out.writeInt(pageable.getPageNumber());
            out.writeInt(pageable.getPageSize());
        } else {
            out.writeInt(0);
        }
        Sort sort = pageable.getSort();
        List<Sort.Order> orders = sort.toList();
        out.writeInt(orders.size());
        for (Sort.Order order : orders) {
            writeString(out, order.getProperty());
            writeString(out, order.getDirection().name());
            out.writeBoolean(order.isIgnoreCase());
            writeString(out, order.getNullHandling().name());
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(NULL);
            return;
        }
        // UTF-16 code units, not UTF-8: getBytes(UTF_8) maps an unpaired surrogate to '?', which would collide.
        out.writeInt(value.length());
        out.writeChars(value);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
