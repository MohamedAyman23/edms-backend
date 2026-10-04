package com.almanara.edms.document.engine.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.token.TokenResolver.Scope;

/** M1a: the scoping rules for parent, child and aggregate references, independent of Word and Excel. */
class TokenResolverTest {

    private static Map<String, Object> child(String name, Object qty) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("productName", name);
        row.put("quantity", qty);
        return row;
    }

    private static Map<String, Object> parent(String number, Map<String, Object>... children) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("orderNumber", number);
        row.put(ChildRows.keyFor("items"), new ChildRows(List.of(children)));
        return row;
    }

    /** O1: A1(1) A2(2) | O2: B1(3) | O3: no children. Plus a flat customers table. */
    @SuppressWarnings("unchecked")
    private final TokenResolver resolver = new TokenResolver(List.of(
            new TableData("orders", new ArrayList<>(List.of(
                    parent("O1", child("A1", 1), child("A2", 2)),
                    parent("O2", child("B1", 3)),
                    parent("O3")))),
            new TableData("customers", List.of(Map.of("name", "C1", "credit", 10), Map.of("name", "C2", "credit", 20)))),
            RelationRegistry.standard());

    private TokenReference ref(String text) {
        return TokenReference.parse(text).orElseThrow();
    }

    // ------------------------------------------------------------ scalar values

    @Test
    void flatReferencesBehaveAsBefore() {
        assertThat(resolver.value(ref("orders.orderNumber"), Scope.DOCUMENT)).isEqualTo("O1");
        assertThat(resolver.value(ref("orders.orderNumber"), Scope.parent(1))).isEqualTo("O2");
        assertThat(resolver.value(ref("orders.orderNumber"), Scope.parent(99))).isEqualTo("O3"); // past the end: the last row
        assertThat(resolver.value(ref("orders.orderNumber"), Scope.child(1, 5))).isEqualTo("O2"); // a child index never moves a parent
        assertThat(resolver.value(ref("customers.name"), Scope.parent(1))).isEqualTo("C2");
        assertThat(resolver.value(ref("nope.field"), Scope.DOCUMENT)).isNull();
        assertThat(resolver.value(ref("orders.missing"), Scope.DOCUMENT)).isNull();
    }

    @Test
    void atDocumentLevelAChildReferenceIsTheFirstChildOfTheFirstParent() {
        assertThat(resolver.value(ref("orders.items.productName"), Scope.DOCUMENT)).isEqualTo("A1");
    }

    @Test
    void insideAParentRowAChildReferenceIsTheFirstChildOfThatParent() {
        assertThat(resolver.value(ref("orders.items.productName"), Scope.parent(0))).isEqualTo("A1");
        assertThat(resolver.value(ref("orders.items.productName"), Scope.parent(1))).isEqualTo("B1");
    }

    @Test
    void insideAChildRowAChildReferenceIsThatChild() {
        assertThat(resolver.value(ref("orders.items.productName"), Scope.child(0, 0))).isEqualTo("A1");
        assertThat(resolver.value(ref("orders.items.productName"), Scope.child(0, 1))).isEqualTo("A2");
        assertThat(resolver.value(ref("orders.items.productName"), Scope.child(0, 9))).isEqualTo("A2"); // clamped
        assertThat(resolver.value(ref("orders.items.quantity"), Scope.child(1, 0))).isEqualTo(3);
    }

    @Test
    void aChildIndexWithoutAParentIsIgnored() {
        assertThat(resolver.value(ref("orders.items.productName"), new Scope(null, 1))).isEqualTo("A1");
    }

    @Test
    void aParentWithNoChildrenHasNoChildValue() {
        assertThat(resolver.value(ref("orders.items.productName"), Scope.parent(2))).isNull();
        assertThat(resolver.value(ref("orders.items.productName"), Scope.child(2, 0))).isNull();
    }

    @Test
    void aMissingChildColumnIsNull() {
        assertThat(resolver.value(ref("orders.items.missing"), Scope.child(0, 0))).isNull();
    }

    // ------------------------------------------------------------ aggregates

    @Test
    void aFlatSumAndCollectionCoverEveryRowWhateverTheScope() {
        assertThat(resolver.sum(ref("customers.credit"), Scope.DOCUMENT)).isEqualByComparingTo("30");
        assertThat(resolver.sum(ref("customers.credit"), Scope.parent(0))).isEqualByComparingTo("30");
        assertThat(resolver.collection(ref("customers.name"), "; ", Scope.parent(1))).isEqualTo("C1; C2");
    }

    @Test
    void aChildSumAtDocumentLevelCoversTheChildrenOfAllSelectedParents() {
        assertThat(resolver.sum(ref("orders.items.quantity"), Scope.DOCUMENT)).isEqualByComparingTo("6");
        assertThat(resolver.collection(ref("orders.items.productName"), ", ", Scope.DOCUMENT)).isEqualTo("A1, A2, B1");
    }

    @Test
    void aChildSumInsideAParentCoversOnlyThatParentsChildren() {
        assertThat(resolver.sum(ref("orders.items.quantity"), Scope.parent(0))).isEqualByComparingTo("3");
        assertThat(resolver.sum(ref("orders.items.quantity"), Scope.parent(1))).isEqualByComparingTo("3");
        assertThat(resolver.sum(ref("orders.items.quantity"), Scope.child(0, 1))).isEqualByComparingTo("3"); // not just that child
        assertThat(resolver.collection(ref("orders.items.productName"), "|", Scope.parent(0))).isEqualTo("A1|A2");
    }

    @Test
    void aParentWithoutChildrenSumsToZeroAndCollectsNothing() {
        assertThat(resolver.sum(ref("orders.items.quantity"), Scope.parent(2))).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(resolver.collection(ref("orders.items.productName"), ", ", Scope.parent(2))).isEmpty();
    }

    @Test
    void sumsAreExactAndIgnoreWhatIsNotANumber() {
        TokenResolver numbers = new TokenResolver(List.of(new TableData("orders", List.of(
                parent("O1", child("a", new BigDecimal("0.1")), child("b", new BigDecimal("0.2")),
                        child("c", "0.3"), child("d", null), child("e", "n/a"), child("f", Double.NaN))))),
                RelationRegistry.standard());

        assertThat(numbers.sum(ref("orders.items.quantity"), Scope.DOCUMENT)).isEqualByComparingTo("0.6");
    }

    @Test
    void aCollectionSkipsNullValuesAndDefaultsTheDelimiter() {
        TokenResolver names = new TokenResolver(List.of(new TableData("orders", List.of(
                parent("O1", child("A", 1), child(null, 2), child("C", 3))))), RelationRegistry.standard());

        assertThat(names.collection(ref("orders.items.productName"), null, Scope.DOCUMENT)).isEqualTo("A, C");
    }

    // ------------------------------------------------------------ unsupported references

    @Test
    void unregisteredAndTooDeepReferencesAreNotSupported() {
        assertThat(resolver.supports(ref("orders.orderNumber"))).isTrue();
        assertThat(resolver.supports(ref("orders.items.productName"))).isTrue();
        assertThat(resolver.supports(ref("orders.nope.productName"))).isFalse();
        assertThat(resolver.supports(ref("customers.items.productName"))).isFalse();
        assertThat(resolver.supports(ref("orders.items.lines.sku"))).isFalse();
        assertThat(resolver.supports(null)).isFalse();
    }

    @Test
    void resolvingAnUnsupportedReferenceFailsInsteadOfGuessing() {
        TokenReference unknown = ref("orders.nope.productName");

        assertThatThrownBy(() -> resolver.value(unknown, Scope.DOCUMENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.sum(unknown, Scope.DOCUMENT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.collection(unknown, ", ", Scope.DOCUMENT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------ a context without the data

    @Test
    void anEmptyOrNullContextResolvesToNothing() {
        TokenResolver empty = new TokenResolver(null, RelationRegistry.standard());

        assertThat(empty.value(ref("orders.orderNumber"), Scope.DOCUMENT)).isNull();
        assertThat(empty.value(ref("orders.items.productName"), Scope.DOCUMENT)).isNull();
        assertThat(empty.sum(ref("orders.items.quantity"), Scope.DOCUMENT)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(empty.collection(ref("orders.items.productName"), ", ", Scope.DOCUMENT)).isEmpty();
    }

    @Test
    void aFlatTableWithoutChildRowsStillAnswersChildReferencesWithNothing() {
        TokenResolver flat = new TokenResolver(List.of(new TableData("orders",
                List.of(Map.of("orderNumber", "O1")))), RelationRegistry.standard());

        assertThat(flat.value(ref("orders.orderNumber"), Scope.DOCUMENT)).isEqualTo("O1");
        assertThat(flat.value(ref("orders.items.productName"), Scope.DOCUMENT)).isNull();
        assertThat(flat.sum(ref("orders.items.quantity"), Scope.DOCUMENT)).isEqualByComparingTo(BigDecimal.ZERO);
    }
}
