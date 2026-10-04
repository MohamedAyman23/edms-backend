package com.almanara.edms.document.engine.token;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import com.almanara.edms.document.engine.dto.ChildRows;

/**
 * A reference to a data field in a template token or a selection field name: {@code root.field} (a flat reference,
 * e.g. {@code orders.orderNumber}) or {@code root.relation.field} (a reference to the rows of a related table,
 * e.g. {@code orders.items.productName}).
 * <p>
 * Grammar: {@code ident(.ident)+} with {@code ident = [a-zA-Z_][a-zA-Z0-9_]*}. The first segment is the root table
 * (lower-cased, as table names are everywhere else), the last is the field, and any segments between are the relation
 * path. The parser accepts any depth; whether a relation path is supported is decided by the relation registry
 * (M1: exactly one relation segment), and an unsupported reference stays literal text in the document.
 */
public record TokenReference(String root, List<String> relationPath, String field) {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    public TokenReference {
        relationPath = List.copyOf(relationPath);
    }

    /** @return the reference, or empty when {@code reference} is not a well-formed {@code ident(.ident)+} */
    public static Optional<TokenReference> parse(String reference) {
        if (reference == null || reference.isBlank()) {
            return Optional.empty();
        }
        String[] segments = reference.trim().split("\\.", -1);
        if (segments.length < 2) {
            return Optional.empty();
        }
        for (String segment : segments) {
            if (!IDENTIFIER.matcher(segment).matches()) {
                return Optional.empty();
            }
        }
        List<String> relationPath = new ArrayList<>(List.of(segments).subList(1, segments.length - 1));
        return Optional.of(new TokenReference(segments[0].toLowerCase(Locale.ROOT), relationPath,
                segments[segments.length - 1]));
    }

    /** A selection's field name ({@code productName} or {@code items.productName}) as a reference on {@code table}. */
    public static Optional<TokenReference> ofSelectionField(String table, String fieldName) {
        return table == null || fieldName == null ? Optional.empty() : parse(table + "." + fieldName);
    }

    /** True for a plain {@code root.field} reference: the case every existing template uses. */
    public boolean isFlat() {
        return relationPath.isEmpty();
    }

    /** The first (for now the only) relation segment. */
    public String relationName() {
        if (isFlat()) {
            throw new IllegalStateException("Not a relation reference: " + this);
        }
        return relationPath.get(0);
    }

    /** The key under which a parent row holds the child rows of this reference's relation. */
    public String relationKey() {
        return ChildRows.keyFor(relationName());
    }

    @Override
    public String toString() {
        List<String> all = new ArrayList<>();
        all.add(root);
        all.addAll(relationPath);
        all.add(field);
        return String.join(".", all);
    }
}
