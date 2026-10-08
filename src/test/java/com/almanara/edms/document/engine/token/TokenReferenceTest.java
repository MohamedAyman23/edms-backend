package com.almanara.edms.document.engine.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** M1a: the reference grammar, and that a two-part reference stays exactly what existing templates use. */
class TokenReferenceTest {

    @Test
    void aTwoPartReferenceIsFlat() {
        TokenReference reference = TokenReference.parse("orders.orderNumber").orElseThrow();

        assertThat(reference.root()).isEqualTo("orders");
        assertThat(reference.relationPath()).isEmpty();
        assertThat(reference.field()).isEqualTo("orderNumber");
        assertThat(reference.isFlat()).isTrue();
        assertThat(reference).hasToString("orders.orderNumber");
    }

    @Test
    void aThreePartReferenceHasOneRelationSegment() {
        TokenReference reference = TokenReference.parse("orders.items.productName").orElseThrow();

        assertThat(reference.root()).isEqualTo("orders");
        assertThat(reference.relationPath()).containsExactly("items");
        assertThat(reference.field()).isEqualTo("productName");
        assertThat(reference.isFlat()).isFalse();
        assertThat(reference.relationName()).isEqualTo("items");
        assertThat(reference.relationKey()).isEqualTo("@items");
        assertThat(reference).hasToString("orders.items.productName");
    }

    @Test
    void theParserAcceptsAnyDepthAndLeavesSupportToTheRegistry() {
        TokenReference reference = TokenReference.parse("orders.items.lines.sku").orElseThrow();

        assertThat(reference.relationPath()).containsExactly("items", "lines");
        assertThat(reference.field()).isEqualTo("sku");
    }

    @Test
    void theRootIsLowerCasedLikeEveryTableNameButRelationAndFieldKeepTheirCase() {
        TokenReference reference = TokenReference.parse("ORDERS.Items.productName").orElseThrow();

        assertThat(reference.root()).isEqualTo("orders");
        assertThat(reference.relationPath()).containsExactly("Items");
        assertThat(reference.field()).isEqualTo("productName");
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "orders", "orders.", ".field", "orders..field", "orders.1field", "or-ders.field",
            "orders.items.", "orders. items.field", "orders.items.field x", "{{orders.field}}" })
    void malformedReferencesDoNotParse(String text) {
        assertThat(TokenReference.parse(text)).isEmpty();
    }

    @Test
    void nullDoesNotParse() {
        assertThat(TokenReference.parse(null)).isEmpty();
        assertThat(TokenReference.ofSelectionField(null, "x")).isEmpty();
        assertThat(TokenReference.ofSelectionField("orders", null)).isEmpty();
    }

    @Test
    void aSelectionFieldNameIsAReferenceOnItsTable() {
        assertThat(TokenReference.ofSelectionField("orders", "orderNumber").orElseThrow().isFlat()).isTrue();

        TokenReference related = TokenReference.ofSelectionField("orders", "items.productName").orElseThrow();
        assertThat(related.root()).isEqualTo("orders");
        assertThat(related.relationName()).isEqualTo("items");
        assertThat(related.field()).isEqualTo("productName");
    }

    @Test
    void aFlatReferenceHasNoRelation() {
        TokenReference flat = TokenReference.parse("orders.orderNumber").orElseThrow();

        assertThatThrownBy(flat::relationName).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(flat::relationKey).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theRelationPathIsImmutable() {
        TokenReference reference = TokenReference.parse("orders.items.productName").orElseThrow();

        assertThatThrownBy(() -> reference.relationPath().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }
}
