package com.almanara.edms.document.engine.token;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;

/**
 * For document generation: a token must read only data the document's selections include. A selection loads exactly
 * its fields into every row, a NULL value included, and every relation it names into every row of the level above
 * (empty when a row has no children), so what was selected is told apart from what was not by the keys of the rows:
 * <ul>
 * <li>a table without a selection is not checked (its tokens render blank, as before);</li>
 * <li>a field of a selected table must be a key of its rows; a key whose value is null is a NULL, which is valid;</li>
 * <li>each relation of a path must be a key of the rows above it ({@link ChildRows}, possibly empty); below a level
 * without any row there is nothing to read, so nothing more is checked.</li>
 * </ul>
 * The answer depends on the selection, not on the row being rendered, so it is computed once per reference.
 */
public final class SelectedDataGuard {

    private final Map<String, List<Map<String, Object>>> rowsByTable = new HashMap<>();
    private final Map<TokenReference, String> problems = new HashMap<>(); // "" when the reference is fine

    /** Keyed like {@link TokenResolver}: the table name in lower case. */
    public SelectedDataGuard(List<TableData> tables) {
        if (tables != null) {
            for (TableData table : tables) {
                if (table != null && table.tableName() != null && !table.tableName().isBlank()) {
                    rowsByTable.put(table.tableName().toLowerCase(Locale.ROOT),
                            table.rows() == null ? List.of() : table.rows());
                }
            }
        }
    }

    /**
     * @param token    the token as written, for the message
     * @param location where it is, for the message
     * @throws MissingTemplateDataException when the reference reads a field or relation its selection does not include
     */
    public void require(TokenReference reference, String token, String location) {
        String problem = problems.computeIfAbsent(reference, this::problem);
        if (!problem.isEmpty()) {
            throw new MissingTemplateDataException("Template token " + token + " at " + location + " reads " + problem
                    + ", which the document's selection does not include; add it to the selection.");
        }
    }

    private String problem(TokenReference reference) {
        List<Map<String, Object>> rows = rowsByTable.get(reference.root());
        if (rows == null || rows.isEmpty()) {
            return ""; // no selection of this table: not checked
        }
        String owner = reference.root();
        for (String relation : reference.relationPath()) {
            if (!rows.get(0).containsKey(ChildRows.keyFor(relation))) {
                return "relation '" + relation + "' of " + owner;
            }
            List<Map<String, Object>> children = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                children.addAll(ChildRows.of(row, relation).rows());
            }
            if (children.isEmpty()) {
                return ""; // no row at this level: nothing below it is read
            }
            rows = children;
            owner = owner + "." + relation;
        }
        return rows.get(0).containsKey(reference.field()) ? "" : "field '" + reference.field() + "' of " + owner;
    }
}
