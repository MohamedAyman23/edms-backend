package com.almanara.edms.document.engine.relation;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.almanara.edms.document.engine.relation.RelationDefinition.OrderBy;
import com.almanara.edms.document.engine.token.TokenReference;

/**
 * The relations templates may use, as an explicit allowlist (like the table registry in {@code DataFetcherService}):
 * nothing is derived by walking JPA associations, so a relation to a sensitive entity cannot be reached by naming it.
 * <p>
 * M1 supports a single relation segment ({@link #MAX_DEPTH}). Deeper paths ({@code orders.items.lines.field}) are the
 * extension point: add definitions whose {@code parentTable} is a child table, and raise the depth.
 */
public final class RelationRegistry {

    public static final int MAX_DEPTH = 1;

    private final Map<String, RelationDefinition> byKey = new HashMap<>();

    public RelationRegistry(Collection<RelationDefinition> definitions) {
        for (RelationDefinition definition : definitions) {
            if (byKey.put(key(definition.parentTable(), definition.name()), definition) != null) {
                throw new IllegalArgumentException("Duplicate relation " + definition.parentTable() + "."
                        + definition.name());
            }
        }
    }

    /** The relations of the application. M1: {@code orders.items} over {@code order_items.order}. */
    public static RelationRegistry standard() {
        return new RelationRegistry(List.of(new RelationDefinition("orders", "items", "order_items", "order",
                List.of(new OrderBy("createdAt", true)))));
    }

    public Optional<RelationDefinition> find(String parentTable, String name) {
        if (parentTable == null || name == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byKey.get(key(parentTable, name)));
    }

    /** The relations along {@code path} from {@code root}; empty when any is unknown or the path is too deep. */
    public Optional<List<RelationDefinition>> resolvePath(String root, List<String> path) {
        if (path == null || path.isEmpty() || path.size() > MAX_DEPTH) {
            return Optional.empty();
        }
        Optional<RelationDefinition> relation = find(root, path.get(0));
        return relation.map(List::of);
    }

    /** The relation a non-flat reference points at, if it is registered and within the supported depth. */
    public Optional<RelationDefinition> resolve(TokenReference reference) {
        if (reference == null || reference.isFlat()) {
            return Optional.empty();
        }
        return resolvePath(reference.root(), reference.relationPath()).map(path -> path.get(0));
    }

    /** True when a selection's field names include a relation field ({@code items.productName}). */
    public static boolean hasRelationFields(List<String> fieldNames) {
        return fieldNames != null && fieldNames.stream().anyMatch(name -> name != null && name.contains("."));
    }

    /**
     * The Word token pattern: {@code {{root.field}}} or {@code {{root.relation.field}}}, where {@code relation} is one of
     * the registered relation names. Groups: 1 = root, 2 = relation (null for a flat token), 3 = field. A three-part
     * token naming a relation that is not registered does not match at all, so it stays untouched text. Whether
     * {@code relation} belongs to {@code root} is a separate check (see {@link #find}).
     */
    public Pattern tokenPattern() {
        String relations = byKey.values().stream().map(RelationDefinition::name).distinct().sorted()
                .collect(Collectors.joining("|"));
        return Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.(?:(" + (relations.isEmpty() ? "(?!)" : relations)
                + ")\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");
    }

    private static String key(String parentTable, String name) {
        return parentTable.toLowerCase(Locale.ROOT) + "|" + name;
    }
}
