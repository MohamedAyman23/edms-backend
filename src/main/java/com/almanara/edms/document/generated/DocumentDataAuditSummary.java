package com.almanara.edms.document.generated;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.almanara.edms.document.engine.dto.TableData;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the audit log records when a document's data changes (spec 009 FR-012): a summary, not the contents. A
 * snapshot or the typed values can hold customer, price or bank data, so the log gets table row counts (or value
 * keys) and a SHA-256 of the canonical JSON, which is enough to see that, and roughly how, the data changed.
 */
public final class DocumentDataAuditSummary {

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private DocumentDataAuditSummary() {
    }

    /** {@code null} for no snapshot, so the audit row has no old value. */
    static Map<String, Object> ofSnapshot(List<TableData> snapshot) {
        if (snapshot == null) {
            return null;
        }
        Map<String, Integer> tables = new TreeMap<>();
        for (TableData table : snapshot) {
            tables.merge(table.tableName(), table.rows() == null ? 0 : table.rows().size(), Integer::sum);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tableRowCounts", tables);
        summary.put("sha256", digest(snapshot));
        return summary;
    }

    /** {@code null} for no values, so the audit row has no old value. */
    public static Map<String, Object> ofRuntimeValues(Map<String, String> values) {
        if (values == null) {
            return null;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("keys", new TreeMap<>(values).keySet());
        summary.put("sha256", digest(values));
        return summary;
    }

    private static String digest(Object value) {
        try {
            byte[] json = CANONICAL.writeValueAsBytes(value);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (JacksonException | NoSuchAlgorithmException e) {
            return "unavailable";
        }
    }
}
