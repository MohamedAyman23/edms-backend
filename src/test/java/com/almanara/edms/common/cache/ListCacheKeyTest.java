package com.almanara.edms.common.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import com.almanara.edms.shipment.service.ShipmentService;
import com.almanara.edms.shippingline.ShippingLineService;
import com.almanara.edms.shippingmark.ShippingMarkTemplateService;
import com.almanara.edms.shippingterm.ShippingTermService;
import com.almanara.edms.standardclause.StandardClauseService;
import com.almanara.edms.supplier.SupplierService;
import com.almanara.edms.unitofmeasure.UnitOfMeasureService;

/** F7: list-cache keys must not collide across different queries the way {@code Objects.hash} did. */
class ListCacheKeyTest {

    private static final Pageable PAGE = PageRequest.of(0, 20);

    @Test
    void searchesWithEqualStringHashCodesGetDifferentKeys() {
        assertThat("Aa".hashCode()).isEqualTo("BB".hashCode());
        assertThat(java.util.Objects.hash(List.of(), "Aa", PAGE))
                .isEqualTo(java.util.Objects.hash(List.of(), "BB", PAGE)); // the old key collided

        assertThat(ListCacheKey.of(List.of(), "Aa", PAGE)).isNotEqualTo(ListCacheKey.of(List.of(), "BB", PAGE));
        assertThat(ListCacheKey.of(List.of("name:Aa"), null, PAGE))
                .isNotEqualTo(ListCacheKey.of(List.of("name:BB"), null, PAGE));
    }

    @Test
    void filterBoundariesAreUnambiguous() {
        assertThat(ListCacheKey.of(List.of("a,b"), null, PAGE))
                .isNotEqualTo(ListCacheKey.of(List.of("a", "b"), null, PAGE));
        assertThat(ListCacheKey.of(List.of("a", "b"), null, PAGE))
                .isNotEqualTo(ListCacheKey.of(List.of("b", "a"), null, PAGE));
        assertThat(ListCacheKey.of(List.of("ab"), "", PAGE))
                .isNotEqualTo(ListCacheKey.of(List.of("a"), "b", PAGE));
    }

    @Test
    void unpairedSurrogatesAreEncodedLosslessly() {
        assertThat(ListCacheKey.of(List.of(), "\uD800", PAGE)).isNotEqualTo(ListCacheKey.of(List.of(), "?", PAGE));
        assertThat(ListCacheKey.of(List.of("\uDC00"), null, PAGE))
                .isNotEqualTo(ListCacheKey.of(List.of("?"), null, PAGE));
    }

    @Test
    void nullAndEmptyInputsAreDistinct() {
        assertThat(ListCacheKey.of(List.of(), null, PAGE)).isNotEqualTo(ListCacheKey.of(List.of(), "", PAGE));
        assertThat(ListCacheKey.of(null, null, PAGE)).isNotEqualTo(ListCacheKey.of(List.of(), null, PAGE));
        assertThat(ListCacheKey.of(null, null, PAGE)).isNotEqualTo(ListCacheKey.of(null, null, Pageable.unpaged()));
    }

    @Test
    void pageSizeAndSortSemanticsAreAllPartOfTheKey() {
        String base = ListCacheKey.of(null, null, PageRequest.of(0, 20, Sort.by("name")));

        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null, PageRequest.of(1, 20, Sort.by("name"))));
        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null, PageRequest.of(0, 10, Sort.by("name"))));
        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null, PageRequest.of(0, 20, Sort.by("code"))));
        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null, PageRequest.of(0, 20, Sort.by("name").descending())));
        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null,
                PageRequest.of(0, 20, Sort.by(Sort.Order.asc("name").ignoreCase()))));
        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null,
                PageRequest.of(0, 20, Sort.by(Sort.Order.asc("name").nullsFirst()))));
        assertThat(ListCacheKey.of(null, null, PageRequest.of(0, 20, Sort.by("name", "code"))))
                .isNotEqualTo(ListCacheKey.of(null, null, PageRequest.of(0, 20, Sort.by("code", "name"))));
        assertThat(base).isNotEqualTo(ListCacheKey.of(null, null, PageRequest.of(0, 20)));
    }

    @Test
    void equalInputsGiveTheSameSha256HexKey() {
        String first = ListCacheKey.of(List.of("status:OPEN"), "abc", PageRequest.of(2, 50, Sort.by("name")));
        String second = ListCacheKey.of(List.of("status:OPEN"), "abc", PageRequest.of(2, 50, Sort.by("name")));

        assertThat(first).isEqualTo(second).hasSize(64).matches("[0-9a-f]{64}");
    }

    static Stream<Class<?>> cachedListServices() {
        return Stream.of(ShipmentService.class, ShippingLineService.class, ShippingMarkTemplateService.class,
                ShippingTermService.class, StandardClauseService.class, SupplierService.class,
                UnitOfMeasureService.class);
    }

    @ParameterizedTest
    @MethodSource("cachedListServices")
    void findAllCacheKeyExpressionResolvesToTheHelper(Class<?> service) throws Exception {
        Method findAll = service.getMethod("findAll", List.class, String.class, Pageable.class);
        String expression = findAll.getAnnotation(Cacheable.class).key();

        StandardEvaluationContext context = new StandardEvaluationContext();
        context.setVariable("filters", List.of("status:OPEN"));
        context.setVariable("search", "Aa");
        context.setVariable("pageable", PAGE);
        Object key = new SpelExpressionParser().parseExpression(expression).getValue(context);

        assertThat(key).isEqualTo(ListCacheKey.of(List.of("status:OPEN"), "Aa", PAGE));
    }
}
