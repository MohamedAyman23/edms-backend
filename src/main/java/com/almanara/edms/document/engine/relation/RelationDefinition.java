package com.almanara.edms.document.engine.relation;

import java.util.List;
import java.util.Locale;

/**
 * An allowlisted parent-to-child relation between two registered tables, e.g. {@code orders.items} =
 * {@code order_items} rows whose {@code order} points at the parent.
 * <p>
 * Children are fetched from the child side ({@code child.<childToParentAttribute>.id in (parent ids)}), never by
 * walking the parent's lazy collection. The child's read authority is the existing one for {@link #childTable()}; it
 * is not duplicated here.
 *
 * @param parentTable          registered table of the parent rows (lower case)
 * @param name                 relation name as written in tokens ({@code items})
 * @param childTable           registered table of the child rows (lower case)
 * @param childToParentAttribute the child entity's many-to-one attribute that points at the parent
 * @param orderBy              child ordering; the child id is always appended as the last tie-breaker
 */
public record RelationDefinition(String parentTable, String name, String childTable, String childToParentAttribute,
        List<OrderBy> orderBy) {

    /** One ordering column of the child rows. */
    public record OrderBy(String attribute, boolean ascending) {
    }

    public RelationDefinition {
        parentTable = parentTable.toLowerCase(Locale.ROOT);
        childTable = childTable.toLowerCase(Locale.ROOT);
        orderBy = List.copyOf(orderBy);
    }
}
