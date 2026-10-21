package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

/**
 * Spec 011 S-06: the update mapping replaces the runtime values instead of mutating the loaded map. A NULL column
 * loads as the converter's immutable {@code Map.of()}, which the generated {@code clear()} used to reject.
 */
class GeneratedDocumentMapperRuntimeValuesTest {

    private final GeneratedDocumentMapper mapper = Mappers.getMapper(GeneratedDocumentMapper.class);

    private static GeneratedDocumentRequest request(Map<String, String> runtimeValues) {
        return new GeneratedDocumentRequest(null, UUID.randomUUID(), null, null, null, null, null, null, runtimeValues,
                null);
    }

    @Test
    void anImmutableLoadedMapIsReplacedNotMutated() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setRuntimeValues(Map.of());

        mapper.updateEntityFromRequest(request(Map.of("k", "v")), doc);

        assertThat(doc.getRuntimeValues()).containsExactly(Map.entry("k", "v"));
    }

    @Test
    void aMutableLoadedMapIsReplacedAndTheOriginalLeftUntouched() {
        Map<String, String> loaded = new HashMap<>(Map.of("a", "1"));
        GeneratedDocument doc = new GeneratedDocument();
        doc.setRuntimeValues(loaded);

        mapper.updateEntityFromRequest(request(Map.of("k", "v")), doc);

        assertThat(doc.getRuntimeValues()).isNotSameAs(loaded).containsExactly(Map.entry("k", "v"));
        assertThat(loaded).as("the loaded map is not changed in place").containsExactly(Map.entry("a", "1"));
    }

    @Test
    void theReplacementIsACopyOfTheRequestMap() {
        Map<String, String> requested = new HashMap<>(Map.of("k", "v"));
        GeneratedDocument doc = new GeneratedDocument();

        mapper.updateEntityFromRequest(request(requested), doc);
        requested.put("later", "x");

        assertThat(doc.getRuntimeValues()).containsExactly(Map.entry("k", "v"));
    }

    @Test
    void anOmittedMapStillClearsTheStoredValues() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setRuntimeValues(new HashMap<>(Map.of("a", "1")));

        mapper.updateEntityFromRequest(request(null), doc);

        assertThat(doc.getRuntimeValues()).isNull();
    }

    @Test
    void anEmptyMapIsAssignedEmpty() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setRuntimeValues(Map.of());

        mapper.updateEntityFromRequest(request(Map.of()), doc);

        assertThat(doc.getRuntimeValues()).isEmpty();
    }
}
