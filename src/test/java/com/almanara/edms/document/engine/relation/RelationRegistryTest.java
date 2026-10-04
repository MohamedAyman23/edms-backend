package com.almanara.edms.document.engine.relation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.relation.RelationDefinition.OrderBy;
import com.almanara.edms.document.engine.token.TokenReference;

/** M1a: the relation allowlist: one relation, depth 1, nothing derived from JPA. */
class RelationRegistryTest {

    private final RelationRegistry registry = RelationRegistry.standard();

    @Test
    void theStandardRegistryHoldsOrdersItems() {
        RelationDefinition items = registry.find("orders", "items").orElseThrow();

        assertThat(items.parentTable()).isEqualTo("orders");
        assertThat(items.name()).isEqualTo("items");
        assertThat(items.childTable()).isEqualTo("order_items");
        assertThat(items.childToParentAttribute()).isEqualTo("order");
        assertThat(items.orderBy()).containsExactly(new OrderBy("createdAt", true)); // the id tie-breaker is added by the fetcher
    }

    @Test
    void theParentTableIsMatchedCaseInsensitively() {
        assertThat(registry.find("ORDERS", "items")).isPresent();
    }

    @Test
    void anythingNotRegisteredIsNotFound() {
        assertThat(registry.find("orders", "lines")).isEmpty();
        assertThat(registry.find("customers", "items")).isEmpty();
        assertThat(registry.find("order_items", "order")).isEmpty(); // no reverse relation, no arbitrary association
        assertThat(registry.find(null, "items")).isEmpty();
        assertThat(registry.find("orders", null)).isEmpty();
    }

    @Test
    void pathsAreLimitedToOneRelation() {
        assertThat(RelationRegistry.MAX_DEPTH).isEqualTo(1);
        assertThat(registry.resolvePath("orders", List.of("items"))).isPresent();
        assertThat(registry.resolvePath("orders", List.of("items", "lines"))).isEmpty();
        assertThat(registry.resolvePath("orders", List.of())).isEmpty();
        assertThat(registry.resolvePath("orders", null)).isEmpty();
        assertThat(registry.resolvePath("orders", List.of("nope"))).isEmpty();
    }

    @Test
    void aReferenceResolvesOnlyWhenItIsARegisteredRelationWithinTheDepth() {
        assertThat(registry.resolve(TokenReference.parse("orders.items.productName").orElseThrow())).isPresent();
        assertThat(registry.resolve(TokenReference.parse("orders.orderNumber").orElseThrow())).isEmpty(); // flat
        assertThat(registry.resolve(TokenReference.parse("orders.nope.productName").orElseThrow())).isEmpty();
        assertThat(registry.resolve(TokenReference.parse("customers.items.productName").orElseThrow())).isEmpty();
        assertThat(registry.resolve(TokenReference.parse("orders.items.lines.sku").orElseThrow())).isEmpty();
        assertThat(registry.resolve(null)).isEmpty();
    }

    @Test
    void aRelationDefinedTwiceIsRejected() {
        RelationDefinition definition = new RelationDefinition("orders", "items", "order_items", "order", List.of());

        assertThatThrownBy(() -> new RelationRegistry(List.of(definition, definition)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("orders.items");
    }

    @Test
    void relationFieldsAreRecognisedByTheirDot() {
        assertThat(RelationRegistry.hasRelationFields(List.of("orderNumber", "items.productName"))).isTrue();
        assertThat(RelationRegistry.hasRelationFields(List.of("orderNumber", "status"))).isFalse();
        assertThat(RelationRegistry.hasRelationFields(List.of())).isFalse();
        assertThat(RelationRegistry.hasRelationFields(null)).isFalse();
    }

    // ------------------------------------------------------------ the Word token pattern

    @Test
    void theTokenPatternMatchesFlatTokensAndRegisteredRelationTokens() {
        var pattern = registry.tokenPattern();

        var flat = pattern.matcher("{{orders.orderNumber}}");
        assertThat(flat.matches()).isTrue();
        assertThat(flat.group(1)).isEqualTo("orders");
        assertThat(flat.group(2)).isNull();
        assertThat(flat.group(3)).isEqualTo("orderNumber");

        var related = pattern.matcher("{{orders.items.productName}}");
        assertThat(related.matches()).isTrue();
        assertThat(related.group(1)).isEqualTo("orders");
        assertThat(related.group(2)).isEqualTo("items");
        assertThat(related.group(3)).isEqualTo("productName");
    }

    @Test
    void aFlatTokenWhoseFieldIsNamedLikeARelationIsStillFlat() {
        var matcher = registry.tokenPattern().matcher("{{orders.items}}");

        assertThat(matcher.matches()).isTrue();
        assertThat(matcher.group(2)).isNull();
        assertThat(matcher.group(3)).isEqualTo("items");
    }

    @Test
    void anUnregisteredRelationOrADeeperPathDoesNotMatchAtAll() {
        var pattern = registry.tokenPattern();

        assertThat(pattern.matcher("{{orders.nope.productName}}").find()).isFalse();
        assertThat(pattern.matcher("{{orders.items.lines.sku}}").find()).isFalse();
        assertThat(pattern.matcher("{{a.b.c}}").find()).isFalse();
    }

    @Test
    void aRegistryWithoutRelationsOnlyMatchesFlatTokens() {
        var pattern = new RelationRegistry(List.of()).tokenPattern();

        assertThat(pattern.matcher("{{orders.orderNumber}}").matches()).isTrue();
        assertThat(pattern.matcher("{{orders.items.productName}}").find()).isFalse();
    }
}
