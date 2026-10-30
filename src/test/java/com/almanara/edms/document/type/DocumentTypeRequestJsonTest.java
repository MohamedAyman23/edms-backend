package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.type.dto.DocumentTypeRequest;

import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 015 FR-N13: the request keeps a pre-spec-015 constructor for Java callers; JSON must still bind through the
 * canonical record constructor, with {@code numberingFormat} optional.
 */
class DocumentTypeRequestJsonTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void numberingFormatIsBoundWhenSent() {
        DocumentTypeRequest request = json.readValue(
                "{\"name\":\"Invoice\",\"numberingPrefix\":\"CI\",\"resetPolicy\":\"MONTHLY\","
                        + "\"numberingPadding\":5,\"numberingFormat\":\"DASHED\"}",
                DocumentTypeRequest.class);

        assertThat(request.numberingFormat()).isEqualTo("DASHED");
        assertThat(request.numberingPrefix()).isEqualTo("CI");
        assertThat(request.numberingPadding()).isEqualTo(5);
    }

    @Test
    void anOldClientWithoutTheFieldStillBinds() {
        DocumentTypeRequest request = json.readValue("{\"name\":\"Invoice\",\"numberingPrefix\":\"INV\"}",
                DocumentTypeRequest.class);

        assertThat(request.name()).isEqualTo("Invoice");
        assertThat(request.numberingFormat()).isNull();
    }
}
