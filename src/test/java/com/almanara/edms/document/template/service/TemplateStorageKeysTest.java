package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** H5: only server-generated template keys (templates/<excel|word>/<documentTypeId>/<file>) are accepted. */
class TemplateStorageKeysTest {

    private final UUID typeId = UUID.randomUUID();

    @Test
    void acceptsTheKeysCreateFromMappingGenerates() {
        // workingFolder = "templates/" + type.toLowerCase() + "/" + documentTypeId; file = <name>_<uuid><ext>
        for (String key : new String[] {
                "templates/excel/" + typeId + "/Commercial Invoice_" + UUID.randomUUID() + ".xlsx",
                "templates/excel/" + typeId + "/inv_" + UUID.randomUUID() + ".xlsm",
                "templates/word/" + typeId + "/عقد_" + UUID.randomUUID() + ".docx" }) {
            assertThat(TemplateStorageKeys.isTemplateKey(key)).as(key).isTrue();
            assertThat(TemplateStorageKeys.isTemplateKeyFor(key, typeId)).as(key).isTrue();
            assertThat(TemplateStorageKeys.require(key)).isEqualTo(key);
            assertThat(TemplateStorageKeys.requireFor(key, typeId)).isEqualTo(key);
        }
    }

    @Test
    void aKeyOfAnotherDocumentTypeIsRejectedWhenTheTypeMatters() {
        String key = "templates/excel/" + UUID.randomUUID() + "/t_" + UUID.randomUUID() + ".xlsx";

        assertThat(TemplateStorageKeys.isTemplateKey(key)).isTrue();
        assertThat(TemplateStorageKeys.isTemplateKeyFor(key, typeId)).isFalse();
        assertThat(TemplateStorageKeys.isTemplateKeyFor(key, null)).isFalse();
        assertThatThrownBy(() -> TemplateStorageKeys.requireFor(key, typeId))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", " ", "generated/pdf/Invoice_N1.pdf", "signatures/a.png", "documents/pending/N1.pdf",
            "templates/originals/11111111-1111-1111-1111-111111111111/a_original.xlsx",
            "templates/_tmp-analysis/abc/11111111-1111-1111-1111-111111111111.xlsx",
            "templates/pdf/11111111-1111-1111-1111-111111111111/a.pdf",
            "templates/excel/not-a-uuid/a.xlsx",
            "templates/excel/11111111-1111-1111-1111-111111111111/",
            "templates/excel/11111111-1111-1111-1111-111111111111",
            "templates/excel/11111111-1111-1111-1111-111111111111/../../secret.xlsx",
            "templates/excel/11111111-1111-1111-1111-111111111111/a/b.xlsx",
            "templates/excel/11111111-1111-1111-1111-111111111111/a\b.xlsx",
            "templates/excel//11111111-1111-1111-1111-111111111111/a.xlsx",
            "/templates/excel/11111111-1111-1111-1111-111111111111/a.xlsx",
            "templates/excel/11111111-1111-1111-1111-111111111111/a\u0000.xlsx",
            "templates/excel/11111111-1111-1111-1111-111111111111/a\n.xlsx",
            "TEMPLATES/excel/11111111-1111-1111-1111-111111111111/a.xlsx",
            "templates/EXCEL/11111111-1111-1111-1111-111111111111/a.xlsx" })
    void rejectsArbitraryForeignTraversalAndMalformedKeys(String key) {
        assertThat(TemplateStorageKeys.isTemplateKey(key)).isFalse();
        assertThatThrownBy(() -> TemplateStorageKeys.require(key)).isInstanceOf(IllegalArgumentException.class);
    }
}
