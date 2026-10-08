package com.almanara.edms.document.engine.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** M1a: how a parent row holds its child rows without them ever being confused with a scalar column. */
class ChildRowsTest {

    private Map<String, Object> parentWith(ChildRows children) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("orderNumber", "O1");
        row.put(ChildRows.keyFor("items"), children);
        return row;
    }

    @Test
    void childRowsLiveUnderAnAtPrefixedKeyThatNoColumnCanHave() {
        assertThat(ChildRows.keyFor("items")).isEqualTo("@items");
        assertThat(ChildRows.KEY_PREFIX).isEqualTo("@");
    }

    @Test
    void theChildrenOfAParentAreFoundByRelationName() {
        ChildRows children = new ChildRows(List.of(Map.of("productName", "A"), Map.of("productName", "B")));
        Map<String, Object> parent = parentWith(children);

        assertThat(ChildRows.of(parent, "items")).isSameAs(children);
        assertThat(ChildRows.of(parent, "items").size()).isEqualTo(2);
        assertThat(RowValues.children(parent, "items").rows()).extracting(r -> r.get("productName"))
                .containsExactly("A", "B");
    }

    @Test
    void aParentWithoutThatRelationHasEmptyChildRows() {
        Map<String, Object> flat = Map.of("orderNumber", "O1");

        assertThat(ChildRows.of(flat, "items").isEmpty()).isTrue();
        assertThat(ChildRows.of(null, "items").isEmpty()).isTrue();
        assertThat(ChildRows.of(parentWith(new ChildRows(List.of())), "lines").isEmpty()).isTrue();
    }

    @Test
    void aScalarThatHappensToBeAListIsNotTakenForChildRows() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("@items", List.of(Map.of("productName", "A"))); // not a ChildRows instance

        assertThat(ChildRows.of(row, "items").isEmpty()).isTrue();
    }

    @Test
    void theRowsAreAnImmutableCopyAndNullMeansNone() {
        List<Map<String, Object>> source = new ArrayList<>(List.of(Map.of("productName", "A")));
        ChildRows children = new ChildRows(source);
        source.add(Map.of("productName", "B"));

        assertThat(children.size()).isEqualTo(1);
        assertThatThrownBy(() -> children.rows().add(Map.of())).isInstanceOf(UnsupportedOperationException.class);
        assertThat(new ChildRows(null).isEmpty()).isTrue();
    }

    // ------------------------------------------------------------ RowValues

    @Test
    void scalarReadsAColumnAndNeverAChildRowsKey() {
        Map<String, Object> parent = parentWith(new ChildRows(List.of(Map.of("productName", "A"))));

        assertThat(RowValues.scalar(parent, "orderNumber")).isEqualTo("O1");
        assertThat(RowValues.scalar(parent, "missing")).isNull();
        assertThat(RowValues.scalar(parent, "@items")).isNull();
        assertThat(RowValues.scalar(null, "orderNumber")).isNull();
        assertThat(RowValues.scalar(parent, null)).isNull();
    }

    @Test
    void aFlatRowHasNoChildRowsAndARelationalRowDoes() {
        assertThat(RowValues.hasChildRows(Map.of("orderNumber", "O1"))).isFalse();
        assertThat(RowValues.hasChildRows(null)).isFalse();
        assertThat(RowValues.hasChildRows(parentWith(new ChildRows(List.of())))).isTrue();
    }
}
