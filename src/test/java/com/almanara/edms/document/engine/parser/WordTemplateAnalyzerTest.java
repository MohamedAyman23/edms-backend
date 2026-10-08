package com.almanara.edms.document.engine.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.renderer.WordDocxFixtures;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.template.dto.DetectedText;
import com.almanara.edms.document.template.dto.TemplateTokenIssue;
import com.almanara.edms.document.template.dto.TemplateValidationResult;

/** M1b: the analyzer recognises registered three-part relation tokens and validates them like any other token. */
class WordTemplateAnalyzerTest {

    private final DataFetcherService fetcher = mock(DataFetcherService.class);
    private final WordTemplateAnalyzer analyzer = new WordTemplateAnalyzer(fetcher);

    private byte[] docx(String... paragraphs) throws Exception {
        XWPFDocument doc = new XWPFDocument();
        for (String text : paragraphs) {
            doc.createParagraph().createRun().setText(text);
        }
        return WordDocxFixtures.write(doc);
    }

    @Test
    void aRelationTokenIsDetectedAsAPlaceholder() throws Exception {
        List<DetectedText> detected = analyzer.extractPlaceholders(docx("Order {{orders.orderNumber}}",
                "Item {{orders.items.productName}}", "Not a token {{orders.nope.productName}}"));

        assertThat(detected).extracting(DetectedText::text)
                .containsExactly("{{orders.orderNumber}}", "{{orders.items.productName}}");
    }

    @Test
    void aRelationTokenIsValidatedAsAFieldOfTheRelatedTableOnItsRootTable() throws Exception {
        when(fetcher.isTableRegistered("orders")).thenReturn(true);

        TemplateValidationResult result = analyzer.validate(docx("{{orders.orderNumber}}",
                "{{orders.items.productName}}"));

        assertThat(result.valid()).isTrue();
        assertThat(result.tokensFound()).isEqualTo(2);
        verify(fetcher).validateFieldNames("orders", List.of("orderNumber"));
        verify(fetcher).validateFieldNames("orders", List.of("items.productName"));
        assertThat(result.issues()).extracting(TemplateTokenIssue::fieldName)
                .containsExactly("orderNumber", "items.productName");
    }

    @Test
    void anInvalidRelationFieldIsReportedWithTheValidationMessage() throws Exception {
        when(fetcher.isTableRegistered("orders")).thenReturn(true);
        doThrow(new IllegalArgumentException("Unknown field 'nope' on OrderItem")).when(fetcher)
                .validateFieldNames(eq("orders"), eq(List.of("items.nope")));

        TemplateValidationResult result = analyzer.validate(docx("{{orders.items.nope}}"));

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.valid()).isFalse();
            assertThat(issue.fieldName()).isEqualTo("items.nope");
            assertThat(issue.message()).contains("Unknown field 'nope'");
        });
    }

    @Test
    void aTwoPartTokenNamingARelationAsATableIsStillAFlatReference() throws Exception {
        when(fetcher.isTableRegistered("items")).thenReturn(false);

        TemplateValidationResult result = analyzer.validate(docx("{{items.productName}}"));

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.tableName()).isEqualTo("items");
            assertThat(issue.fieldName()).isEqualTo("productName");
            assertThat(issue.message()).contains("not registered");
        });
        verify(fetcher, org.mockito.Mockito.never()).validateFieldNames(any(), any());
    }

    @Test
    void anUnregisteredRelationTokenIsNotATokenAtAll() throws Exception {
        TemplateValidationResult result = analyzer.validate(docx("{{orders.nope.productName}}"));

        assertThat(result.tokensFound()).isZero();
        assertThat(result.valid()).isTrue();
    }
}
