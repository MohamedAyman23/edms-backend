package com.almanara.edms.document.engine.dto;

import java.util.List;
import java.util.Map;

/**
 * The rows of a related table that belong to one parent row, ordered. A parent row (a plain {@code Map}) holds them
 * under {@link #keyFor(String)} ({@code "@items"} for the relation {@code items}). The {@code @} prefix cannot start a
 * Java field name, so child data can never collide with a scalar column, and a row of a flat selection has no such key.
 * A parent with no children holds an empty {@code ChildRows}.
 */
public record ChildRows(List<Map<String, Object>> rows) {

    public static final String KEY_PREFIX = "@";
    private static final ChildRows EMPTY = new ChildRows(List.of());

    public ChildRows {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    public static String keyFor(String relation) {
        return KEY_PREFIX + relation;
    }

    /** The children of {@code parentRow} for {@code relation}, or an empty {@code ChildRows} when it has none. */
    public static ChildRows of(Map<String, Object> parentRow, String relation) {
        Object value = parentRow == null ? null : parentRow.get(keyFor(relation));
        return value instanceof ChildRows children ? children : EMPTY;
    }

    public boolean isEmpty() {
        return rows.isEmpty();
    }

    public int size() {
        return rows.size();
    }
}
