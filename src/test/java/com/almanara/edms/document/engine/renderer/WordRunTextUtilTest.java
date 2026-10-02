package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;

class WordRunTextUtilTest {

    private static final Pattern TOKEN = Pattern.compile("\\{\\{([a-z_]+)\\.([a-z_]+)\\}\\}");

    // D03: a token split across runs used to throw UnsupportedOperationException
    @Test
    void replacesTokenSplitAcrossRuns() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph paragraph = doc.createParagraph();
            paragraph.createRun().setText("Name: {{cust");
            paragraph.createRun().setText("omers.na");
            paragraph.createRun().setText("me}} end");

            WordRunTextUtil.replaceAllTokens(paragraph, TOKEN, matcher -> "ACME");

            assertThat(paragraph.getText()).isEqualTo("Name: ACME end");
            assertThat(paragraph.getRuns()).hasSize(1);
        }
    }
}
