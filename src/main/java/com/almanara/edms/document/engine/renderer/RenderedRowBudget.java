package com.almanara.edms.document.engine.renderer;

import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;

/**
 * The rows the repeating blocks of one document may expand to ({@code app.document.max-rendered-rows}), shared by every
 * expansion of that document: flat blocks, master/detail rows, nested child blocks. Rows are reserved before they are
 * created, so a template over the limit fails before anything is cloned, as a permanent
 * {@link TemplateResourceLimitException}. One instance per render: not thread-safe.
 */
final class RenderedRowBudget {

    /** Default for {@code app.document.max-rendered-rows}. */
    static final int DEFAULT_MAX_RENDERED_ROWS = 50000;

    private final int maxRows;
    private final String what;
    private long rows;

    /** @param what how a failure names the expansion, e.g. "Word template expands to too many table rows" */
    RenderedRowBudget(int maxRows, String what) {
        this.maxRows = maxRows;
        this.what = what;
    }

    /** Counts {@code count} more rows. @throws TemplateResourceLimitException when the total passes the maximum */
    void reserve(long count) {
        rows += count;
        if (rows > maxRows) {
            throw new TemplateResourceLimitException(what + ": " + rows + " (maximum " + maxRows + ").");
        }
    }
}
