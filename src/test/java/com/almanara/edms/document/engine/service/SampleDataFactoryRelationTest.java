package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.parser.TemplateCellToken;
import com.almanara.edms.document.template.dto.TemplateValidationResult;

/** DE-16B Phase 1: preview data for relation fields is a few child rows per parent, so detail rows repeat. */
class SampleDataFactoryRelationTest {

    private final SampleDataFactory factory = new SampleDataFactory();

    @Test
    void aRelationFieldGivesEveryParentTwoSampleChildren() {
        AnalyzedTemplate analyzed = new AnalyzedTemplate(List.of(
                token("orders", "orderNumber"), token("orders", "items.productName"), token("orders", "items.qty")),
                List.of(), new TemplateValidationResult(true, 3, List.of(), List.of()));

        DocumentContext context = factory.buildSampleContext(analyzed, null);

        TableData orders = context.tables().get(0);
        assertThat(orders.tableName()).isEqualTo("orders");
        assertThat(orders.rows()).hasSize(2);
        Map<String, Object> first = orders.rows().get(0);
        assertThat(first).containsEntry("orderNumber", "Sample orderNumber 1").doesNotContainKey("items.productName");
        List<Map<String, Object>> items = ChildRows.of(first, "items").rows();
        assertThat(items).hasSize(2);
        assertThat(items.get(1)).containsEntry("productName", "Sample productName 2").containsEntry("qty", 20.0);
    }

    @Test
    void flatFieldsAreSampledAsBefore() {
        AnalyzedTemplate analyzed = new AnalyzedTemplate(List.of(token("orders", "orderNumber")), List.of(),
                new TemplateValidationResult(true, 1, List.of(), List.of()));

        Map<String, Object> row = factory.buildSampleContext(analyzed, null).tables().get(0).rows().get(1);

        assertThat(row).containsExactly(Map.entry("orderNumber", "Sample orderNumber 2"));
    }

    private static TemplateCellToken token(String table, String field) {
        return new TemplateCellToken("S", 0, 0, "{{" + table + "." + field + "}}", table, field, true);
    }
}
