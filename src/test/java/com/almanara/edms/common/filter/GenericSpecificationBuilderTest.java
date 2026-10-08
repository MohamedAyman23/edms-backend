package com.almanara.edms.common.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

import com.almanara.edms.common.exception.InvalidFilterException;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;

/** B5: dotted relation filters (customer.id, documentType.code, ...) and UUID values must work. */
class GenericSpecificationBuilderTest {

    private static final Set<String> ALLOWED = Set.of("status", "customer.id", "documentType.code", "departmentId");

    private final UUID uuid = UUID.randomUUID();
    private GenericSpecificationBuilder<Object> builder;

    @BeforeEach
    void setUp() {
        builder = new GenericSpecificationBuilder<>(ALLOWED, Set.of());
    }

    @Test
    void dottedWhitelistedFilterIsAccepted() {
        assertThatCode(() -> builder.withFilters(List.of("customer.id:eq:" + uuid, "documentType.code:eq:INV")))
                .doesNotThrowAnyException();
        assertThat(builder.build(null)).isNotNull();
    }

    @Test
    void dottedFieldThatIsNotWhitelistedIsStillRejected() {
        assertThatThrownBy(() -> builder.withFilters(List.of("customer.companyName:eq:x")))
                .isInstanceOf(InvalidFilterException.class)
                .hasMessageContaining("not filterable");
    }

    @Test
    void simpleFilterStillWorksAndBadSyntaxIsStillRejected() {
        assertThatCode(() -> builder.withFilters(List.of("status:eq:PLANNED"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> builder.withFilters(List.of("status eq PLANNED")))
                .isInstanceOf(InvalidFilterException.class)
                .hasMessageContaining("Invalid filter syntax");
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void dottedPathIsNavigatedAndTheValueIsConvertedToUuid() {
        Root<Object> root = mock(Root.class);
        Path customer = mock(Path.class);
        Path id = mock(Path.class);
        when(root.get("customer")).thenReturn(customer);
        when(customer.get("id")).thenReturn(id);
        when(id.getJavaType()).thenReturn((Class) UUID.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);

        Specification<Object> spec = builder.withFilters(List.of("customer.id:eq:" + uuid)).build(null);
        spec.toPredicate(root, mock(CriteriaQuery.class), cb);

        verify(cb).equal(id, uuid);
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void inFilterConvertsEveryValueToUuid() {
        UUID other = UUID.randomUUID();
        Root<Object> root = mock(Root.class);
        Path path = mock(Path.class);
        when(root.get("departmentId")).thenReturn(path);
        when(path.getJavaType()).thenReturn((Class) UUID.class);

        Specification<Object> spec = builder.withFilters(List.of("departmentId:in:" + uuid + "," + other)).build(null);
        spec.toPredicate(root, mock(CriteriaQuery.class), mock(CriteriaBuilder.class));

        verify(path).in(List.of(uuid, other));
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void invalidUuidIsAnInvalidFilterNotAServerError() {
        Root<Object> root = mock(Root.class);
        Path path = mock(Path.class);
        when(root.get(any(String.class))).thenReturn(path);
        when(path.getJavaType()).thenReturn((Class) UUID.class);

        Specification<Object> spec = builder.withFilters(List.of("departmentId:eq:not-a-uuid")).build(null);

        assertThatThrownBy(() -> spec.toPredicate(root, mock(CriteriaQuery.class), mock(CriteriaBuilder.class)))
                .isInstanceOf(InvalidFilterException.class)
                .hasMessageContaining("Cannot convert value 'not-a-uuid'");
    }
}
