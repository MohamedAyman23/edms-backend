package com.almanara.edms.document.engine.relation;

import java.util.ArrayList;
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
 * A relation path is a chain of up to {@link #MAX_DEPTH} relations, each starting at the child table of the one before
 * ({@code customers.orders.items.field}: {@code customers.orders}, then {@code orders.items}). The bound also stops a
 * cyclic allowlist (a table related to itself) from producing unbounded paths.
 */
public final class RelationRegistry {

    public static final int MAX_DEPTH = 3;

    private final Map<String, RelationDefinition> byKey = new HashMap<>();

    public RelationRegistry(Collection<RelationDefinition> definitions) {
        for (RelationDefinition definition : definitions) {
            if (byKey.put(key(definition.parentTable(), definition.name()), definition) != null) {
                throw new IllegalArgumentException("Duplicate relation " + definition.parentTable() + "."
                        + definition.name());
            }
        }
    }

    /**
     * The relations of the application: {@code orders.items} over {@code order_items.order} (oldest first), and
     * {@code customers.orders} over {@code orders.customer}, newest first like the customer's orders page, so
     * {@code customers.orders.items} is a chain.
     */
    public static RelationRegistry standard() {
        return new RelationRegistry(List.of(
                new RelationDefinition("orders", "items", "order_items", "order",
                        List.of(new OrderBy("createdAt", true))),
                new RelationDefinition("customers", "orders", "orders", "customer",
                        List.of(new OrderBy("createdAt", false)))));
    }

    public Optional<RelationDefinition> find(String parentTable, String name) {
        if (parentTable == null || name == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byKey.get(key(parentTable, name)));
    }

    /**
     * The relations along {@code path} from {@code root}, each starting at the child table of the previous one; empty
     * when any is unknown, the chain breaks or the path is longer than {@link #MAX_DEPTH}.
     */
    public Optional<List<RelationDefinition>> resolvePath(String root, List<String> path) {
        if (path == null || path.isEmpty() || path.size() > MAX_DEPTH) {
            return Optional.empty();
        }
        List<RelationDefinition> chain = new ArrayList<>(path.size());
        String table = root;
        for (String name : path) {
            Optional<RelationDefinition> relation = find(table, name);
            if (relation.isEmpty()) {
                return Optional.empty();
            }
            chain.add(relation.get());
            table = relation.get().childTable();
        }
        return Optional.of(List.copyOf(chain));
    }

    /** The first relation a non-flat reference points at, if its whole path is registered and within the depth. */
    public Optional<RelationDefinition> resolve(TokenReference reference) {
        return resolveChain(reference).map(chain -> chain.get(0));
    }

    /** The relations along a non-flat reference's path, if it is registered and within the supported depth. */
    public Optional<List<RelationDefinition>> resolveChain(TokenReference reference) {
        if (reference == null || reference.isFlat()) {
            return Optional.empty();
        }
        return resolvePath(reference.root(), reference.relationPath());
    }

    /** True when a selection's field names include a relation field ({@code items.productName}). */
    public static boolean hasRelationFields(List<String> fieldNames) {
        return fieldNames != null && fieldNames.stream().anyMatch(name -> name != null && name.contains("."));
    }

    /**
     * The Word token pattern: {@code {{root.field}}} or {@code {{root.relation(.relation)*.field}}}, where every
     * {@code relation} is one of the registered relation names. Groups: 1 = root, 2 = the relation path joined by dots
     * (null for a flat token), 3 = field. A token naming a relation that is not registered does not match at all, so
     * it stays untouched text. Whether the path is a chain from {@code root} is a separate check (see
     * {@link #resolvePath}).
     */
    public Pattern tokenPattern() {
        String relations = byKey.values().stream().map(RelationDefinition::name).distinct().sorted()
                .collect(Collectors.joining("|"));
        String relation = "(?:" + (relations.isEmpty() ? "(?!)" : relations) + ")";
        return Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.(?:(" + relation + "(?:\\." + relation + "){0,"
                + (MAX_DEPTH - 1) + "})\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");
    }

    private static String key(String parentTable, String name) {
        return parentTable.toLowerCase(Locale.ROOT) + "|" + name;
    }
}
