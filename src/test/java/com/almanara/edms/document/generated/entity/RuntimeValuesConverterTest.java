package com.almanara.edms.document.generated.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * BR-046 coverage gap (spec 011 T015): characterizes the existing {@link RuntimeValuesConverter}, which stores a
 * {@code Map<String,String>} as JSON in a TEXT column for {@code generated_documents.runtime_values} and, from spec 011
 * V31, {@code shipments.custom_values}. It pins today's behavior and changes none: the converter uses Jackson 2, so
 * only behavior any JSON library gives is asserted (no numeric coercion, no key order).
 */
class RuntimeValuesConverterTest {

    private final RuntimeValuesConverter converter = new RuntimeValuesConverter();

    @Test
    void aMapRoundTripsThroughTheDatabaseColumn() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("consigneeRef", "ABC-1");
        values.put("notes", "fragile");
        values.put("emptyValue", "");

        String column = converter.convertToDatabaseColumn(values);

        assertThat(column).isNotBlank();
        assertThat(converter.convertToEntityAttribute(column)).isEqualTo(values);
    }

    @Test
    void specialCharactersAndUnicodeSurviveUnchanged() {
        Map<String, String> values = Map.of(
                "quote", "He said \"hi\" and left",
                "backslash", "C:\\path\\to\\file",
                "newlines", "line1\nline2\r\n\ttabbed",
                "unicode", "Ünï \u00e7\u00f8d\u00e9 \u0645\u0631\u062d\u0628\u0627 \u4f60\u597d",
                " padded key ", "  padded value  ");

        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(values))).isEqualTo(values);
    }

    @Test
    void aLongValueSurvivesUnchanged() {
        Map<String, String> values = Map.of("long", "v".repeat(1000), "k".repeat(100), "x");

        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(values))).isEqualTo(values);
    }

    @Test
    void theColumnHoldsAJsonObject() {
        String column = converter.convertToDatabaseColumn(Map.of("a", "1"));

        assertThat(column).isEqualTo("{\"a\":\"1\"}");
    }

    @Test
    void aNullOrEmptyMapIsStoredAsSqlNull() {
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToDatabaseColumn(Map.of())).isNull();
    }

    @Test
    void aNullOrBlankColumnReadsBackAsAnEmptyMap() {
        assertThat(converter.convertToEntityAttribute(null)).isEmpty();
        assertThat(converter.convertToEntityAttribute("")).isEmpty();
        assertThat(converter.convertToEntityAttribute("   \n ")).isEmpty();
    }

    @Test
    void theEmptyMapReadFromANullColumnIsImmutableSoCallersMustCopyBeforeChangingIt() {
        Map<String, String> fromNull = converter.convertToEntityAttribute(null);

        assertThat(fromNull).isNotNull();
        assertThatThrownBy(() -> fromNull.put("a", "b")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void clearingAMapAndReadingItBackGivesAnEmptyMapNotNull() {
        Map<String, String> stored = converter.convertToEntityAttribute(converter.convertToDatabaseColumn(Map.of()));

        assertThat(stored).isNotNull().isEmpty();
    }

    @Test
    void invalidJsonIsAnIllegalStateExceptionThatLeaksNoContent() {
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{not json"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Failed to deserialize runtimeValues");
    }

    @Test
    void jsonThatIsNotAStringMapIsAnIllegalStateException() {
        assertThatThrownBy(() -> converter.convertToEntityAttribute("[\"a\",\"b\"]"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> converter.convertToEntityAttribute("\"just a string\""))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theReadMapIsMutableWhenTheColumnHoldsValues() {
        Map<String, String> read = converter.convertToEntityAttribute("{\"a\":\"1\"}");

        read.put("b", "2");

        assertThat(read).containsEntry("a", "1").containsEntry("b", "2");
    }
}
