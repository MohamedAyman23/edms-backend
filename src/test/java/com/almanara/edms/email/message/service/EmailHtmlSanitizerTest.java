package com.almanara.edms.email.message.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** spec Phase 5: the allowlist email HTML policy and the plain-text form derived from it. */
class EmailHtmlSanitizerTest {

    private final EmailHtmlSanitizer sanitizer = new EmailHtmlSanitizer();

    // ------------------------------------------------------------ kept

    @Test
    void ordinaryFormattingIsKept() {
        String html = "<p><b>Bold</b> <strong>strong</strong> <i>it</i> <em>em</em> <u>under</u> <s>s</s>"
                + " <strike>x</strike> H<sub>2</sub>O x<sup>2</sup> <span>span</span><br><code>c</code></p>"
                + "<div>div</div><pre>  pre  </pre><hr>";

        assertThat(sanitizer.sanitize(html)).isEqualTo(html);
    }

    @Test
    void headingsListsAndQuotesAreKept() {
        String html = "<h1>H1</h1><h2>H2</h2><h3>H3</h3><h4>H4</h4><h5>H5</h5><h6>H6</h6>"
                + "<ul><li>one</li><li>two</li></ul><ol><li>first</li></ol><blockquote>quoted</blockquote>";

        assertThat(sanitizer.sanitize(html)).isEqualTo(html);
    }

    @Test
    void tablesWithColspanAndRowspanAreKept() {
        String html = "<table><caption>Items</caption><thead><tr><th colspan=\"2\">Head</th></tr></thead>"
                + "<tbody><tr><td rowspan=\"2\">A</td><td>B</td></tr><tr><td>C</td></tr></tbody>"
                + "<tfoot><tr><td>F</td></tr></tfoot></table>";

        assertThat(sanitizer.sanitize(html)).isEqualTo(html);
    }

    @Test
    void safeLinksKeepTheirUrlAndGetRelWithoutTarget() {
        String clean = sanitizer.sanitize("<a href=\"https://almanara.com/x?a=1&amp;b=2\" title=\"Site\""
                + " target=\"_blank\" rel=\"opener\">site</a> <a href=\"http://example.com\">http</a>"
                + " <a href=\"mailto:sales@almanara.com\">mail</a>");

        assertThat(clean)
                .contains("<a href=\"https://almanara.com/x?a=1&amp;b=2\" title=\"Site\" rel=\"noopener noreferrer\">")
                .contains("<a href=\"http://example.com\" rel=\"noopener noreferrer\">http</a>")
                .contains("<a href=\"mailto:sales@almanara.com\" rel=\"noopener noreferrer\">mail</a>")
                .doesNotContain("target").doesNotContain("opener\"");
    }

    @Test
    void onlyAValidTextAlignSurvivesOnBlockElements() {
        assertThat(sanitizer.sanitize("<p style=\"color:red; TEXT-ALIGN: Center ;\">x</p>"))
                .isEqualTo("<p style=\"text-align:center\">x</p>");
        assertThat(sanitizer.sanitize("<table><tr><td style=\"text-align:justify\">x</td></tr></table>"))
                .contains("<td style=\"text-align:justify\">x</td>");
        assertThat(sanitizer.sanitize("<p style=\"text-align:start\">x</p>")).isEqualTo("<p>x</p>");
        assertThat(sanitizer.sanitize("<p style=\"text-align:/**/center\">x</p>")).isEqualTo("<p>x</p>");
        assertThat(sanitizer.sanitize("<span style=\"text-align:center\">x</span>")).isEqualTo("<span>x</span>");
    }

    // ------------------------------------------------------------ removed

    @Test
    void scriptsStylesAndNoscriptAreRemovedWithTheirContent() {
        String clean = sanitizer.sanitize("<p>a</p><script>alert(1)</script><style>p{color:red}</style>"
                + "<noscript>no js</noscript><template><p>t</p></template><p>b</p>");

        assertThat(clean).isEqualTo("<p>a</p><p>b</p>");
    }

    @Test
    void eventHandlersAreRemoved() {
        assertThat(sanitizer.sanitize("<p onclick=\"steal()\" onmouseover=\"x()\">hi</p>"
                + "<a href=\"https://ok.com\" onfocus=\"x()\">l</a>"))
                .isEqualTo("<p>hi</p><a href=\"https://ok.com\" rel=\"noopener noreferrer\">l</a>");
    }

    @ParameterizedTest
    @ValueSource(strings = { "javascript:alert(1)", "JaVaScRiPt:alert(1)", "java\tscript:alert(1)",
            "&#106;avascript:alert(1)", " javascript:alert(1)", "vbscript:msgbox(1)",
            "data:text/html;base64,PHNjcmlwdD4=", "/relative/path", "relative.html", "//evil.com/x",
            "file:///etc/passwd", "ftp://files.example.com" })
    void unsafeOrRelativeHrefsAreRemovedButTheLinkTextStays(String href) {
        String clean = sanitizer.sanitize("<a href=\"" + href + "\">click</a>");

        assertThat(clean).isEqualTo("<a rel=\"noopener noreferrer\">click</a>");
    }

    @Test
    void dangerousTagsAndCommentsAreRemoved() {
        String clean = sanitizer.sanitize("<p>keep</p><!-- secret --><!--[if mso]>x<![endif]-->"
                + "<iframe src=\"https://evil.com\">f</iframe><object data=\"x\">o</object><embed src=\"x\">"
                + "<svg><script>alert(1)</script></svg><math><mi>x</mi></math><meta http-equiv=\"refresh\">"
                + "<base href=\"https://evil.com\"><link rel=\"stylesheet\" href=\"x\"><video>v</video>"
                + "<form action=\"https://evil.com\"><input value=\"i\"><button>b</button>"
                + "<select><option>s</option></select><textarea>t</textarea></form>");

        assertThat(clean).isEqualTo("<p>keep</p>");
    }

    @Test
    void imagesAreRemoved() {
        assertThat(sanitizer.sanitize("<p>a<img src=\"https://tracker.com/p.gif\" onerror=\"x()\">b</p>"
                + "<img src=\"data:image/png;base64,AAAA\">")).isEqualTo("<p>ab</p>");
    }

    @Test
    void unsafeAttributesAreRemoved() {
        assertThat(sanitizer.sanitize("<p id=\"i\" class=\"c\" title=\"t\" data-x=\"d\" lang=\"en\""
                + " style=\"position:fixed;background:url(https://x)\">x</p>"
                + "<td srcdoc=\"x\" formaction=\"y\" width=\"9\" style=\"width:expression(alert(1))\">t</td>"))
                .isEqualTo("<p>x</p>t");
    }

    // ------------------------------------------------------------ adversarial matrix (structural invariant)

    /**
     * Each payload's output is re-parsed and must contain only the allowlist: approved tags; per tag only the approved
     * attributes; http/https/mailto hrefs; enforced rel; validated text-align; no comments or script data. It must
     * also be stable under re-sanitizing.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            // script execution
            "<ScRiPt>alert(1)</sCrIpT>", "<script src=//evil.com/x.js></script>", "<script/x>alert(1)</script>",
            "<scr<script>ipt>alert(1)</scr</script>ipt>", "<<script>script>alert(1)<</script>/script>",
            "<p>a<script>alert(1)</p>", "<p>&lt;script&gt;alert(1)&lt;/script&gt;</p>",
            // event handlers on allowed and unknown elements
            "<p onload=x() onanimationstart=x() onpointerover=x() onmouseenter=x() onfoo=x() ONCLICK=x()>p</p>",
            "<details open ontoggle=x()>d</details>", "<marquee onstart=x()>m</marquee>",
            "<a href=\"https://ok\"><img src=x onerror=x()>click</a>",
            // dangerous URLs and quoting
            "<a href=\"java\nscript:alert(1)\">l</a>", "<a href=\"java\rscript:alert(1)\">l</a>",
            "<a href=\"\u0000javascript:alert(1)\">l</a>", "<a href=\"\u0001javascript:alert(1)\">l</a>",
            "<a href=\"&#x6A;avascript:alert(1)\">l</a>", "<a href=\"javascript&colon;alert(1)\">l</a>",
            "<a href=\"&#0000106avascript:alert(1)\">l</a>", "<a href=\"jav&#x09;ascript:alert(1)\">l</a>",
            "<a href=\"data:text/javascript,alert(1)\">l</a>", "<a href=javascript:alert(1)>l</a>",
            "<a href=`javascript:alert(1)`>l</a>", "<a href='javascript:alert(1)'>l</a>",
            // dangerous and raw-text elements, mutation-style nesting
            "<frameset><frame src=javascript:x></frameset>", "<applet code=x>a</applet>",
            "<audio src=x onerror=x()>a</audio><source src=x>", "<xmp><img src=x onerror=alert(1)></xmp>",
            "<noembed><img src=x onerror=alert(1)></noembed>", "<noframes><img src=x onerror=alert(1)></noframes>",
            "<plaintext><img src=x onerror=alert(1)>", "<math><mtext><table><mglyph><style><img src=x onerror=alert(1)>",
            "<svg><a xlink:href=javascript:alert(1)><text>t</text></a></svg>", "<table><svg><script>x</script></svg></table>",
            "<isindex action=javascript:x>", "<!--><script>alert(1)</script>-->", "<?xml-stylesheet href=x?><p>p</p>",
            // attribute injection
            "<a href=\"http://x\" xmlns=\"http://www.w3.org/1999/xhtml\" foo=bar data-x=1 id=i class=c>l</a>",
            "<table><tr><td onclick=x() xmlns:xlink=x background=javascript:x bgcolor=red>c</td></tr></table>",
            "<a title=\"&quot; onmouseover=&quot;alert(1)\" href=\"https://ok\">t</a>",
            // CSS
            "<p style=\"behavior:url(x.htc)\">b</p>", "<p style=\"@import 'x'; text-align:center\">i</p>",
            "<p style=\"text-align:\\63 enter\">e</p>", "<p style=\"background:url(javascript:x);text-align:left\">m</p>",
            "<p style='text-align:center\" onclick=\"x()'>q</p>", "<li style=\"x:expression(alert(1))\">e</li>",
            "<div style=\"text-align:center;position:absolute;left:0\">a</div>" })
    void attackPayloadsLeaveOnlyAllowlistedInertMarkup(String payload) {
        String clean = sanitizer.sanitize(payload);

        assertAllowlistedOnly(clean);
        assertThat(sanitizer.sanitize(clean)).isEqualTo(clean);
    }

    @ParameterizedTest
    @ValueSource(strings = { "<p onclick=x()>p</p>", "<a href=\"javascript:x\">a</a>", "<img src=x>",
            "<p style=\"position:fixed\">p</p>", "<p><!-- c --></p>", "<p class=c>p</p>", "<a href=\"https://ok\">a</a>" })
    void theInvariantItselfRejectsUnsanitizedActiveMarkup(String raw) {
        // guards the matrix above against passing vacuously (the last case lacks the enforced rel)
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> assertAllowlistedOnly(raw))
                .isInstanceOf(AssertionError.class);
    }

    @ParameterizedTest
    @ValueSource(strings = { "onclick", "onerror", "onload", "onmouseover", "onfocus", "onanimationstart",
            "onpointerover", "onmouseenter", "ontoggle", "onbegin", "onanything", "OnClIcK" })
    void noEventHandlerSurvivesOnAnyAllowedElement(String handler) {
        String clean = sanitizer.sanitize("<p " + handler + "=\"x()\">p</p><a href=\"https://ok\" " + handler
                + "=\"x()\">a</a><table><tr><td " + handler + "=\"x()\">c</td></tr></table>");

        assertThat(clean.toLowerCase()).doesNotContain(handler.toLowerCase());
        assertAllowlistedOnly(clean);
    }

    @Test
    void escapedTextAndQuotedValuesStayInert() {
        // raw text and attribute values are serialized escaped: they never become elements or attributes
        org.jsoup.nodes.Element body = org.jsoup.Jsoup.parseBodyFragment(
                sanitizer.sanitize("<plaintext><img src=x onerror=alert(1)>")).body();
        assertThat(body.select("img")).isEmpty();
        assertThat(body.text()).isEqualTo("<img src=x onerror=alert(1)>");

        org.jsoup.nodes.Element link = org.jsoup.Jsoup.parseBodyFragment(sanitizer.sanitize(
                "<a title=\"&quot; onmouseover=&quot;alert(1)\" href=\"https://ok\">t</a>")).body().selectFirst("a");
        assertThat(link.attributes().asList()).extracting(org.jsoup.nodes.Attribute::getKey)
                .containsExactly("title", "href", "rel");
        assertThat(link.attr("title")).isEqualTo("\" onmouseover=\"alert(1)");
    }

    @Test
    void controlAndNewlineObfuscatedHrefsLoseTheUrlButKeepTheText() {
        for (String href : new String[] { "java\nscript:alert(1)", "java\rscript:alert(1)", "\u0000javascript:x",
                "\u0001javascript:x", "javascript&colon;x", "&#0000106avascript:x" }) {
            assertThat(sanitizer.sanitize("<a href=\"" + href + "\">keep me</a>"))
                    .isEqualTo("<a rel=\"noopener noreferrer\">keep me</a>");
        }
    }

    @Test
    void cssKeepsOnlyTheValidatedTextAlignOutOfMixedDeclarations() {
        assertThat(sanitizer.sanitize("<p style=\"background:url(javascript:x);text-align:left\">m</p>"))
                .isEqualTo("<p style=\"text-align:left\">m</p>");
        assertThat(sanitizer.sanitize("<p style=\"text-align:center;position:fixed;top:0\">f</p>"))
                .isEqualTo("<p style=\"text-align:center\">f</p>");
        assertThat(sanitizer.sanitize("<p style=\"  TeXt-AlIgN  :  RiGhT  \">w</p>"))
                .isEqualTo("<p style=\"text-align:right\">w</p>");
        assertThat(sanitizer.sanitize("<p style=\"text-align:center !important\">i</p>")).isEqualTo("<p>i</p>");
        assertThat(sanitizer.sanitize("<p style=\"text-align:\\63 enter\">e</p>")).isEqualTo("<p>e</p>");
        assertThat(sanitizer.sanitize("<p style=\"behavior:url(x.htc)\">b</p>")).isEqualTo("<p>b</p>");
        assertThat(sanitizer.sanitize("<a href=\"https://ok\" style=\"text-align:center\">a</a>"))
                .isEqualTo("<a href=\"https://ok\" rel=\"noopener noreferrer\">a</a>");
    }

    private static final java.util.Set<String> ALLOWED_TAGS = java.util.Set.of("p", "br", "div", "span", "b",
            "strong", "i", "em", "u", "s", "strike", "sub", "sup", "blockquote", "pre", "code", "ul", "ol", "li", "h1",
            "h2", "h3", "h4", "h5", "h6", "hr", "a", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "caption");
    private static final java.util.Set<String> ALIGNABLE = java.util.Set.of("p", "div", "h1", "h2", "h3", "h4", "h5",
            "h6", "td", "th", "li");

    /** Fails on any element, attribute, URL, style, comment or script data outside the V1 allowlist. */
    private static void assertAllowlistedOnly(String html) {
        org.jsoup.nodes.Element body = org.jsoup.Jsoup.parseBodyFragment(html).body();
        body.traverse((node, depth) -> {
            assertThat(node).isNotInstanceOfAny(org.jsoup.nodes.Comment.class, org.jsoup.nodes.DataNode.class);
            if (!(node instanceof org.jsoup.nodes.Element element) || element == body) {
                return;
            }
            String tag = element.normalName();
            assertThat(ALLOWED_TAGS).as("tag in %s", html).contains(tag);
            if (tag.equals("a")) {
                assertThat(element.attr("rel")).as("enforced rel in %s", html).isEqualTo("noopener noreferrer");
            }
            for (org.jsoup.nodes.Attribute attribute : element.attributes()) {
                String key = attribute.getKey().toLowerCase();
                String value = attribute.getValue();
                switch (key) {
                    case "href" -> {
                        assertThat(tag).isEqualTo("a");
                        assertThat(value).as("href in %s", html).matches("(?i)^(https?://|mailto:).*");
                    }
                    case "title" -> assertThat(tag).isEqualTo("a");
                    case "rel" -> assertThat(value).isEqualTo("noopener noreferrer");
                    case "colspan", "rowspan" -> assertThat(tag).isIn("td", "th");
                    case "style" -> {
                        assertThat(ALIGNABLE).contains(tag);
                        assertThat(value).matches("^text-align:(left|right|center|justify)$");
                    }
                    default -> throw new AssertionError("Attribute " + key + " survived in " + html);
                }
            }
        });
    }

    // ------------------------------------------------------------ stability

    @ParameterizedTest
    @ValueSource(strings = {
            "<p style=\"text-align:right\"><b>Dear</b> customer,</p><ul><li>a</li></ul>",
            "<a href=\"https://a.com/?q=1&amp;r=2\" target=\"_blank\">x</a> &nbsp;&lt;tag&gt; &amp; ünïcødé",
            "<script>x</script><p onclick=\"y\">z</p><img src=x><table><tr><td colspan=\"2\">c</td></tr></table>",
            "plain text without tags", "" })
    void sanitizingTwiceChangesNothing(String html) {
        String once = sanitizer.sanitize(html);

        assertThat(sanitizer.sanitize(once)).isEqualTo(once);
    }

    @Test
    void nullBecomesEmpty() {
        assertThat(sanitizer.sanitize(null)).isEmpty();
        assertThat(sanitizer.toPlainText(null)).isEmpty();
    }

    // ------------------------------------------------------------ plain text

    @Test
    void plainTextKeepsLinesListsAndLinkUrlsWithoutMarkup() {
        String html = sanitizer.sanitize("<h1>Invoice</h1><p>Dear <b>customer</b>,<br>please find it attached.</p>"
                + "<ul><li>Item one</li><li>Item two</li></ul>"
                + "<p>Visit <a href=\"https://almanara.com\">our site</a> or <a href=\"mailto:a@b.com\">mail us</a>"
                + " &amp; reply &lt;soon&gt;.</p><p>https://x.com is <a href=\"https://x.com\">https://x.com</a></p>");

        assertThat(sanitizer.toPlainText(html)).isEqualTo("""
                Invoice
                Dear customer,
                please find it attached.
                - Item one
                - Item two
                Visit our site (https://almanara.com) or mail us (mailto:a@b.com) & reply <soon>.
                https://x.com is https://x.com""");
    }

    @Test
    void plainTextOfATableSeparatesCellsAndRows() {
        String text = sanitizer.toPlainText("<table><tr><th>Item</th><th>Qty</th></tr>"
                + "<tr><td>Rice</td><td>10</td></tr></table>");

        assertThat(text).isEqualTo("Item\tQty\nRice\t10");
    }
}
