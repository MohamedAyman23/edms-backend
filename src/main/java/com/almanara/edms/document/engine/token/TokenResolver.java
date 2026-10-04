package com.almanara.edms.document.engine.token;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.RowValues;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;

/**
 * Resolves a {@link TokenReference} against the data of a document, without knowing anything about Word or Excel:
 * the renderer decides the {@link Scope} (which parent row and child row it is currently rendering) and what to do
 * with the answer.
 * <p>
 * Scalar value: the row at the scope's index (0 when the scope has none, the last row when it is past the end, as the
 * renderers do today). A relation reference reads the child rows of that parent row. {@code sum} and {@code collection}
 * over a flat reference cover every row of the table (unchanged behaviour); over a relation reference they cover the
 * children of the scope's parent row, or of every parent row when the scope has no parent.
 */
public final class TokenResolver {

    /** The row being rendered: a parent row index and, inside a child block, a child row index. Null means none. */
    public record Scope(Integer parentIndex, Integer childIndex) {
        public static final Scope DOCUMENT = new Scope(null, null);

        public static Scope parent(int parentIndex) {
            return new Scope(parentIndex, null);
        }

        public static Scope child(int parentIndex, int childIndex) {
            return new Scope(parentIndex, childIndex);
        }
    }

    private final Map<String, List<Map<String, Object>>> rowsByTable = new HashMap<>();
    private final RelationRegistry registry;

    public TokenResolver(List<TableData> tables, RelationRegistry registry) {
        this.registry = registry;
        if (tables != null) {
            for (TableData table : tables) {
                if (table != null && table.tableName() != null && !table.tableName().isBlank()) {
                    rowsByTable.put(table.tableName().toLowerCase(Locale.ROOT),
                            table.rows() == null ? List.of() : table.rows());
                }
            }
        }
    }

    /** True for a flat reference and for a registered relation reference; anything else stays literal text. */
    public boolean supports(TokenReference reference) {
        return reference != null && (reference.isFlat() || registry.resolve(reference).isPresent());
    }

    public Object value(TokenReference reference, Scope scope) {
        List<Map<String, Object>> parents = parents(reference);
        if (parents.isEmpty()) {
            return null;
        }
        Map<String, Object> parent = parents.get(index(scope.parentIndex(), parents.size()));
        if (reference.isFlat()) {
            return RowValues.scalar(parent, reference.field());
        }
        List<Map<String, Object>> children = childRows(parent, reference);
        if (children.isEmpty()) {
            return null;
        }
        // a child index only means something inside a parent row
        Integer childIndex = scope.parentIndex() == null ? null : scope.childIndex();
        return RowValues.scalar(children.get(index(childIndex, children.size())), reference.field());
    }

    public BigDecimal sum(TokenReference reference, Scope scope) {
        BigDecimal total = BigDecimal.ZERO;
        for (Object value : values(reference, scope)) {
            BigDecimal decimal = toDecimal(value);
            if (decimal != null) {
                total = total.add(decimal);
            }
        }
        return total;
    }

    /** The non-null values joined by {@code delimiter} (", " when null). */
    public String collection(TokenReference reference, String delimiter, Scope scope) {
        return values(reference, scope).stream().filter(Objects::nonNull).map(String::valueOf)
                .collect(Collectors.joining(delimiter == null ? ", " : delimiter));
    }

    // ------------------------------------------------------------ scoping

    private List<Object> values(TokenReference reference, Scope scope) {
        List<Map<String, Object>> parents = parents(reference);
        List<Object> values = new ArrayList<>();
        if (reference.isFlat()) {
            parents.forEach(row -> values.add(RowValues.scalar(row, reference.field())));
            return values;
        }
        List<Map<String, Object>> scoped = scope.parentIndex() == null ? parents
                : parents.isEmpty() ? parents : List.of(parents.get(index(scope.parentIndex(), parents.size())));
        for (Map<String, Object> parent : scoped) {
            childRows(parent, reference).forEach(child -> values.add(RowValues.scalar(child, reference.field())));
        }
        return values;
    }

    private List<Map<String, Object>> parents(TokenReference reference) {
        if (!supports(reference)) {
            throw new IllegalArgumentException("Unsupported reference: " + reference);
        }
        return rowsByTable.getOrDefault(reference.root(), List.of());
    }

    private List<Map<String, Object>> childRows(Map<String, Object> parent, TokenReference reference) {
        RelationDefinition relation = registry.resolve(reference).orElseThrow();
        return ChildRows.of(parent, relation.name()).rows();
    }

    private static int index(Integer requested, int size) {
        return requested == null ? 0 : Math.max(0, Math.min(requested, size - 1));
    }

    /** Numbers are added as decimals, numeric text is parsed, everything else (null, non-numeric, NaN) is ignored. */
    private static BigDecimal toDecimal(Object value) {
        if (value == null) {
            return null;
        }
        try {
            if (value instanceof BigDecimal decimal) {
                return decimal;
            }
            if (value instanceof Double || value instanceof Float) {
                double number = ((Number) value).doubleValue();
                return Double.isFinite(number) ? new BigDecimal(value.toString()) : null;
            }
            if (value instanceof Number number) {
                return new BigDecimal(number.toString());
            }
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
