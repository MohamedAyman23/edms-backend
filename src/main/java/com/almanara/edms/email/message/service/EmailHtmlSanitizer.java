package com.almanara.edms.email.message.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.jsoup.select.NodeVisitor;
import org.springframework.stereotype.Component;

/**
 * The email body's trust boundary: untrusted rich-editor HTML in, allowlisted HTML out, plus its plain-text form.
 * <ul>
 * <li>Formatting, lists, headings, quotes, code and tables are kept; images, scripts, styles, forms, embedded
 * content, comments and every attribute not listed below are removed.</li>
 * <li>Links keep {@code href} only for http, https and mailto (relative or other URLs lose it, the text stays),
 * {@code target} is dropped and {@code rel="noopener noreferrer"} is enforced.</li>
 * <li>CSS: only {@code text-align: left|right|center|justify} survives, on block elements.</li>
 * </ul>
 * The output is a UTF-8 body fragment and sanitizing it again returns it unchanged.
 */
@Component
public class EmailHtmlSanitizer {

    /** Removed together with their content before cleaning (the cleaner alone would keep their text). */
    private static final String REMOVE_WITH_CONTENT = "script, style, noscript, template, iframe, frame, frameset, "
            + "object, embed, applet, svg, math, audio, video, source, track, canvas, select, textarea, button, "
            + "input, meta, base, link, title, head";

    private static final String[] ALIGNABLE = { "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "td", "th", "li" };

    private static final Set<String> ALIGN_VALUES = Set.of("left", "right", "center", "justify");

    private static final Safelist SAFELIST = new Safelist()
            .addTags("p", "br", "div", "span", "b", "strong", "i", "em", "u", "s", "strike", "sub", "sup",
                    "blockquote", "pre", "code", "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "a",
                    "table", "thead", "tbody", "tfoot", "tr", "th", "td", "caption")
            .addAttributes("a", "href", "title")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addEnforcedAttribute("a", "rel", "noopener noreferrer")
            .addAttributes("td", "colspan", "rowspan")
            .addAttributes("th", "colspan", "rowspan");

    static {
        for (String tag : ALIGNABLE) {
            SAFELIST.addAttributes(tag, "style"); // reduced to a validated text-align below
        }
    }

    private static final Set<String> BLOCKS = Set.of("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote",
            "pre", "ul", "ol", "table", "thead", "tbody", "tfoot", "tr", "caption", "hr");

    /** Allowlisted HTML for untrusted {@code html}; empty for null. */
    public String sanitize(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        Document dirty = Jsoup.parseBodyFragment(html, "");
        dirty.select(REMOVE_WITH_CONTENT).remove();
        Document clean = new Cleaner(SAFELIST).clean(dirty);
        for (Element styled : clean.body().select("[style]")) {
            String align = textAlign(styled.attr("style"));
            if (align == null) {
                styled.removeAttr("style");
            } else {
                styled.attr("style", "text-align:" + align);
            }
        }
        clean.outputSettings().prettyPrint(false).charset(StandardCharsets.UTF_8);
        return clean.body().html();
    }

    /**
     * Plain text of sanitized HTML: blocks and {@code <br>} become line breaks, list items {@code - item}, links
     * {@code text (url)}; no tags or entities.
     */
    public String toPlainText(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        Jsoup.parseBodyFragment(sanitizedHtml).body().traverse(new NodeVisitor() {
            @Override
            public void head(Node node, int depth) {
                if (node instanceof TextNode textNode) {
                    boolean preformatted = node.parent() instanceof Element parent && parent.closest("pre") != null;
                    text.append(preformatted ? textNode.getWholeText() : textNode.text());
                } else if (node instanceof Element element) {
                    String tag = element.normalName();
                    if (tag.equals("br")) {
                        text.append('\n');
                    } else if (tag.equals("li")) {
                        newLine(text);
                        text.append("- ");
                    } else if (tag.equals("td") || tag.equals("th")) {
                        if (element.elementSiblingIndex() > 0) {
                            text.append('\t');
                        }
                    } else if (BLOCKS.contains(tag)) {
                        newLine(text);
                    }
                }
            }

            @Override
            public void tail(Node node, int depth) {
                if (node instanceof Element element) {
                    String tag = element.normalName();
                    if (tag.equals("a")) {
                        String href = element.attr("href");
                        if (!href.isEmpty() && !href.equals(element.text())) {
                            text.append(" (").append(href).append(')');
                        }
                    } else if (BLOCKS.contains(tag) || tag.equals("li")) {
                        newLine(text);
                    }
                }
            }
        });
        return text.toString()
                .replace(' ', ' ')
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    /** The validated text-align value of a style attribute, or null when there is none. */
    private static String textAlign(String style) {
        for (String declaration : style.split(";")) {
            int colon = declaration.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String property = declaration.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = declaration.substring(colon + 1).strip().toLowerCase(Locale.ROOT);
            if (property.equals("text-align") && ALIGN_VALUES.contains(value)) {
                return value;
            }
        }
        return null;
    }

    private static void newLine(StringBuilder text) {
        if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n') {
            text.append('\n');
        }
    }
}
