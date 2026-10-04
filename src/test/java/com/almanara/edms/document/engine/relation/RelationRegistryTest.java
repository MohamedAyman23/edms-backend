package com.almanara.edms.document.engine.relation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.relation.RelationDefinition.OrderBy;
import com.almanara.edms.document.engine.token.TokenReference;

/** The relation allowlist: explicit relations, chains of up to MAX_DEPTH, nothing derived from JPA. */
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
    void theStandardRegistryHoldsCustomersOrdersNewestFirstMakingCustomersOrdersItemsAChain() {
        RelationDefinition orders = registry.find("customers", "orders").orElseThrow();
        assertThat(orders.childTable()).isEqualTo("orders");
        assertThat(orders.childToParentAttribute()).isEqualTo("customer");
        assertThat(orders.orderBy()).containsExactly(new OrderBy("createdAt", false)); // id tie-breaker added later

        List<RelationDefinition> chain = registry.resolvePath("customers", List.of("orders", "items")).orElseThrow();
        assertThat(chain).extracting(RelationDefinition::childTable).containsExactly("orders", "order_items");
        assertThat(registry.resolveChain(TokenReference.parse("customers.orders.items.productName").orElseThrow()))
                .hasValue(chain);
    }

    @Test
    void theStandardRegistryStillRejectsEveryOtherPath() {
        assertThat(registry.resolvePath("customers", List.of("items"))).isEmpty();
        assertThat(registry.resolvePath("customers", List.of("orders", "lines"))).isEmpty();
        assertThat(registry.resolvePath("customers", List.of("orders", "items", "lines"))).isEmpty();
        assertThat(registry.resolvePath("customers", List.of("shipments"))).isEmpty();
        assertThat(registry.resolvePath("orders", List.of("customer"))).isEmpty(); // no reverse relation
        assertThat(registry.resolvePath("order_items", List.of("order"))).isEmpty();
        assertThat(registry.resolvePath("customers", List.of("orders", "orders"))).isEmpty();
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
    void theStandardRegistryHasNoPathBeyondOrdersItems() {
        assertThat(registry.resolvePath("orders", List.of("items"))).isPresent();
        assertThat(registry.resolvePath("orders", List.of("items", "lines"))).isEmpty();
        assertThat(registry.resolvePath("orders", List.of())).isEmpty();
        assertThat(registry.resolvePath("orders", null)).isEmpty();
        assertThat(registry.resolvePath("orders", List.of("nope"))).isEmpty();
    }

    // ------------------------------------------------------------ M1d: relation chains

    /** customers.orders (orders.customer) then orders.items (order_items.order): the real depth-2 chain. */
    private static final RelationRegistry CHAIN = new RelationRegistry(List.of(
            new RelationDefinition("customers", "orders", "orders", "customer", List.of(new OrderBy("createdAt", true))),
            new RelationDefinition("orders", "items", "order_items", "order", List.of(new OrderBy("createdAt", true)))));

    @Test
    void aPathResolvesToTheChainOfItsRelations() {
        List<RelationDefinition> chain = CHAIN.resolvePath("customers", List.of("orders", "items")).orElseThrow();

        assertThat(chain).extracting(RelationDefinition::name).containsExactly("orders", "items");
        assertThat(chain).extracting(RelationDefinition::childTable).containsExactly("orders", "order_items");
        assertThat(CHAIN.resolvePath("CUSTOMERS", List.of("orders", "items"))).isPresent();
        assertThat(CHAIN.resolveChain(TokenReference.parse("customers.orders.items.productName").orElseThrow()))
                .hasValue(chain);
        assertThat(CHAIN.resolve(TokenReference.parse("customers.orders.items.productName").orElseThrow()))
                .hasValue(chain.get(0));
    }

    @Test
    void aBrokenChainDoesNotResolve() {
        // items is a relation of orders, not of customers; orders is not a relation of order_items
        assertThat(CHAIN.resolvePath("customers", List.of("items"))).isEmpty();
        assertThat(CHAIN.resolvePath("customers", List.of("items", "orders"))).isEmpty();
        assertThat(CHAIN.resolvePath("customers", List.of("orders", "orders"))).isEmpty();
        assertThat(CHAIN.resolvePath("customers", List.of("orders", "items", "items"))).isEmpty();
        assertThat(CHAIN.resolveChain(TokenReference.parse("customers.orders.nope.field").orElseThrow())).isEmpty();
        assertThat(CHAIN.resolveChain(TokenReference.parse("customers.name").orElseThrow())).isEmpty(); // flat
        assertThat(CHAIN.resolveChain(null)).isEmpty();
    }

    @Test
    void pathsAreLimitedToThreeRelationsEvenWithACyclicAllowlist() {
        RelationRegistry cyclic = new RelationRegistry(
                List.of(new RelationDefinition("employees", "reports", "employees", "manager", List.of())));

        assertThat(RelationRegistry.MAX_DEPTH).isEqualTo(3);
        assertThat(cyclic.resolvePath("employees", List.of("reports", "reports", "reports"))).isPresent();
        assertThat(cyclic.resolvePath("employees", List.of("reports", "reports", "reports", "reports"))).isEmpty();
        var pattern = cyclic.tokenPattern();
        assertThat(pattern.matcher("{{employees.reports.reports.reports.name}}").matches()).isTrue();
        assertThat(pattern.matcher("{{employees.reports.reports.reports.reports.name}}").find()).isFalse();
    }

    @Test
    void theTokenPatternCapturesTheWholeRelationPath() {
        var pattern = CHAIN.tokenPattern();

        var deep = pattern.matcher("{{customers.orders.items.productName}}");
        assertThat(deep.matches()).isTrue();
        assertThat(deep.group(1)).isEqualTo("customers");
        assertThat(deep.group(2)).isEqualTo("orders.items");
        assertThat(deep.group(3)).isEqualTo("productName");

        var oneLevel = pattern.matcher("{{customers.orders.orderNumber}}");
        assertThat(oneLevel.matches()).isTrue();
        assertThat(oneLevel.group(2)).isEqualTo("orders");

        var fieldNamedLikeARelation = pattern.matcher("{{customers.orders.items}}");
        assertThat(fieldNamedLikeARelation.matches()).isTrue();
        assertThat(fieldNamedLikeARelation.group(2)).isEqualTo("orders");
        assertThat(fieldNamedLikeARelation.group(3)).isEqualTo("items");

        assertThat(pattern.matcher("{{customers.orders.nope.field}}").find()).isFalse();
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
