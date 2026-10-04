package com.almanara.edms.document.engine.dto;

import java.util.Map;

/** Reads a data row without callers knowing how child rows are stored in it. */
public final class RowValues {

    private RowValues() {
    }

    /** A scalar column of the row, or null when absent. A child-rows key is never a scalar. */
    public static Object scalar(Map<String, Object> row, String field) {
        if (row == null || field == null || field.startsWith(ChildRows.KEY_PREFIX)) {
            return null;
        }
        return row.get(field);
    }

    public static ChildRows children(Map<String, Object> row, String relation) {
        return ChildRows.of(row, relation);
    }

    /** True when the row carries child rows for any relation (it came from a selection with relation fields). */
    public static boolean hasChildRows(Map<String, Object> row) {
        return row != null && row.keySet().stream().anyMatch(key -> key.startsWith(ChildRows.KEY_PREFIX));
    }
}
