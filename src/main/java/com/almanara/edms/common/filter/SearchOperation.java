package com.almanara.edms.common.filter;

/**
 * Operators supported by the generic filter query language, e.g. {@code ?filter=status:eq:ISSUED}.
 * Kept intentionally small and explicit — every operator maps to a safe, parameterized
 * JPA Criteria predicate. There is no path from a query parameter to raw SQL.
 */
public enum SearchOperation {
    EQUALS("eq"),
    NOT_EQUALS("ne"),
    GREATER_THAN("gt"),
    GREATER_THAN_OR_EQUAL("gte"),
    LESS_THAN("lt"),
    LESS_THAN_OR_EQUAL("lte"),
    LIKE("like"),
    IN("in");

    private final String code;

    SearchOperation(String code) {
        this.code = code;
    }

    public static SearchOperation fromCode(String code) {
        for (SearchOperation op : values()) {
            if (op.code.equalsIgnoreCase(code)) {
                return op;
            }
        }
        throw new IllegalArgumentException("Unsupported filter operator: " + code);
    }
}
