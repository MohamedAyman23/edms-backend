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
 * Scalar value: at each level of the reference (the table's rows, then the children of the chosen row along each
 * relation of its path), the row at the scope's index for that level (0 when the scope has none, the last row when it
 * is past the end, as the renderers do today). {@code sum} and {@code collection} over a flat reference cover every
 * row of the table (unchanged behaviour); over a relation reference they cover the rows at the end of the path below
 * the rows the scope fixes, fanning out over every row of each level the scope does not fix.
 */
public final class TokenResolver {

    /**
     * The row being rendered, as one index per level: the parent row, then inside a child block the child row, and so
     * on down a relation path. Indices after the first null are ignored (a child index only means something inside a
     * parent row); an empty scope is the document.
     */
    public record Scope(List<Integer> indices) {
        public static final Scope DOCUMENT = new Scope(List.of());

        public Scope {
            List<Integer> known = new ArrayList<>();
            if (indices != null) {
                for (Integer index : indices) {
                    if (index == null) {
                        break;
                    }
                    known.add(index);
                }
            }
            indices = List.copyOf(known);
        }

        public Scope(Integer parentIndex, Integer childIndex) {
            this(java.util.Arrays.asList(parentIndex, childIndex));
        }

        public static Scope parent(int parentIndex) {
            return new Scope(List.of(parentIndex));
        }

        public static Scope child(int parentIndex, int childIndex) {
            return new Scope(List.of(parentIndex, childIndex));
        }

        /** This scope with one more level: the row at {@code index} among the children of this scope's row. */
        public Scope descend(int index) {
            List<Integer> deeper = new ArrayList<>(indices);
            deeper.add(index);
            return new Scope(deeper);
        }

        public Integer parentIndex() {
            return index(0);
        }

        public Integer childIndex() {
            return index(1);
        }

        /** The index for {@code level} (0 = the table's rows), or null when the scope does not fix it. */
        public Integer index(int level) {
            return level < indices.size() ? indices.get(level) : null;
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
        List<RelationDefinition> chain = chain(reference);
        List<Map<String, Object>> rows = parents(reference);
        for (int level = 0;; level++) {
            if (rows.isEmpty()) {
                return null;
            }
            Map<String, Object> row = rows.get(index(scope.index(level), rows.size()));
            if (level == chain.size()) {
                return RowValues.scalar(row, reference.field());
            }
            rows = ChildRows.of(row, chain.get(level).name()).rows();
        }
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
        List<RelationDefinition> chain = chain(reference);
        List<Map<String, Object>> rows = parents(reference);
        // a flat reference covers every row of its table, whatever the scope
        for (int level = 0; level < chain.size(); level++) {
            Integer fixed = scope.index(level);
            List<Map<String, Object>> scoped = fixed == null || rows.isEmpty() ? rows
                    : List.of(rows.get(index(fixed, rows.size())));
            List<Map<String, Object>> children = new ArrayList<>();
            for (Map<String, Object> row : scoped) {
                children.addAll(ChildRows.of(row, chain.get(level).name()).rows());
            }
            rows = children;
        }
        List<Object> values = new ArrayList<>(rows.size());
        rows.forEach(row -> values.add(RowValues.scalar(row, reference.field())));
        return values;
    }

    private List<Map<String, Object>> parents(TokenReference reference) {
        if (!supports(reference)) {
            throw new IllegalArgumentException("Unsupported reference: " + reference);
        }
        return rowsByTable.getOrDefault(reference.root(), List.of());
    }

    /** The relations of a supported reference's path; empty for a flat reference. */
    private List<RelationDefinition> chain(TokenReference reference) {
        if (!supports(reference)) {
            throw new IllegalArgumentException("Unsupported reference: " + reference);
        }
        return reference.isFlat() ? List.of() : registry.resolveChain(reference).orElseThrow();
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
