package com.almanara.edms.document.engine.renderer;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The token grammar of Excel templates, shared by the renderer, its block planner and the template analyzer so they
 * read a template the same way.
 * <p>
 * A reference is {@code table.field} or {@code table.relation.field} (any depth: whether a path is a registered
 * relation is the {@code RelationRegistry}'s decision, and an unregistered one stays literal text). For two-segment
 * references the patterns accept exactly what the earlier {@code table.field} patterns accepted.
 */
public final class ExcelTokenGrammar {

    private static final String IDENT = "[a-zA-Z_][a-zA-Z0-9_]*";

    /** {@code table.field}, {@code table.relation.field}, ... */
    private static final String REFERENCE = IDENT + "(?:\\." + IDENT + ")+";

    /** {@code {{table.field}}}; group 1 = the reference. */
    public static final Pattern SCALAR = Pattern.compile("\\{\\{(" + REFERENCE + ")\\}\\}");

    /** {@code {{sum:table.field}}}; group 1 = the reference. */
    public static final Pattern SUM = Pattern.compile("\\{\\{sum:(" + REFERENCE + ")\\}\\}");

    /** {@code {{collection:table.field|delimiter}}}; group 1 = the reference, 2 = the raw delimiter. */
    public static final Pattern COLLECTION = Pattern.compile(
            "\\{\\{collection:(" + REFERENCE + ")(?:\\|([^}]*))?\\}\\}");

    /** {@code {{runtime:key|default}}}; group 1 = the key, 2 = the raw default. */
    public static final Pattern RUNTIME = Pattern.compile("\\{\\{runtime:(" + IDENT + ")(?:\\|([^}]*))?\\}\\}");

    /** {@code {{formula:<expression>}}}, the whole cell; group 1 = the expression. */
    public static final Pattern FORMULA = Pattern.compile("\\{\\{formula:(.+)\\}\\}");

    /** An {@code @table.field} (or relation) reference inside a formula expression; group 1 = the reference. */
    public static final Pattern FORMULA_REFERENCE = Pattern.compile("@(" + REFERENCE + ")");

    /** Every replaceable kind as alternatives: sum (1), collection (2-3), runtime (4-5), scalar (6). */
    private static final Pattern ANY = Pattern.compile(String.join("|", SUM.pattern(), COLLECTION.pattern(),
            RUNTIME.pattern(), SCALAR.pattern()));

    private ExcelTokenGrammar() {
    }

    /** The kind of a token found in a cell text. */
    public enum Kind {
        SUM, COLLECTION, RUNTIME, SCALAR
    }

    /**
     * One token of a cell text.
     *
     * @param raw       the token as written
     * @param reference the dotted reference ({@code table.field}), or the runtime key
     * @param argument  the raw collection delimiter or runtime default, or null
     */
    public record Token(Kind kind, String raw, String reference, String argument, int start, int end) {
    }

    /** The tokens of a cell text, left to right; a token is never part of another. */
    public static List<Token> scan(String text) {
        List<Token> tokens = new ArrayList<>();
        if (text == null || !text.contains("{{")) {
            return tokens;
        }
        Matcher matcher = ANY.matcher(text);
        while (matcher.find()) {
            Token token;
            if (matcher.group(1) != null) {
                token = new Token(Kind.SUM, matcher.group(), matcher.group(1), null, matcher.start(), matcher.end());
            } else if (matcher.group(2) != null) {
                token = new Token(Kind.COLLECTION, matcher.group(), matcher.group(2), matcher.group(3),
                        matcher.start(), matcher.end());
            } else if (matcher.group(4) != null) {
                token = new Token(Kind.RUNTIME, matcher.group(), matcher.group(4), matcher.group(5),
                        matcher.start(), matcher.end());
            } else {
                token = new Token(Kind.SCALAR, matcher.group(), matcher.group(6), null, matcher.start(),
                        matcher.end());
            }
            tokens.add(token);
        }
        return tokens;
    }

    /** The expression of a cell that is exactly one formula token (surrounding blanks allowed), else null. */
    public static String formulaExpression(String text) {
        if (text == null || !text.contains("{{formula:")) {
            return null;
        }
        Matcher matcher = FORMULA.matcher(text.trim());
        return matcher.matches() ? matcher.group(1) : null;
    }

    /** The {@code @} references of a formula expression, as dotted references, left to right. */
    public static List<String> formulaReferences(String expression) {
        List<String> references = new ArrayList<>();
        Matcher matcher = FORMULA_REFERENCE.matcher(expression);
        while (matcher.find()) {
            references.add(matcher.group(1));
        }
        return references;
    }
}
