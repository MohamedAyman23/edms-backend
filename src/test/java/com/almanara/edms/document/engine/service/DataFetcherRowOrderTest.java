package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.hr.employee.entity.Employee;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaQuery;

/** H4 (mock-level): the fetcher maps rows back by id, in the requested order, and never drops a row. */
class DataFetcherRowOrderTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private DataFetcherService fetcherReturning(List<?> dbRows) {
        EntityManager em = mock(EntityManager.class, RETURNS_DEEP_STUBS);
        when(em.createQuery(any(CriteriaQuery.class)).getResultList()).thenReturn((List) dbRows);
        DataFetcherService fetcher = new DataFetcherService();
        ReflectionTestUtils.setField(fetcher, "entityManager", em);
        return fetcher;
    }

    private List<Object> names(List<Map<String, Object>> rows) {
        return rows.stream().map(r -> r.get("firstName")).toList();
    }

    @Test
    void rowsFollowTheRequestedIdOrderNotTheDatabaseOrder() {
        // the database returns them reversed
        DataFetcherService fetcher = fetcherReturning(List.of(new Object[] { c, "C" }, new Object[] { b, "B" },
                new Object[] { a, "A" }));

        var rows = fetcher.fetchData(Employee.class, List.of(a, b, c), List.of("firstName"));

        assertThat(names(rows)).containsExactly("A", "B", "C");
    }

    @Test
    void duplicateIdsProduceDuplicateRowsInRequestedOrder() {
        DataFetcherService fetcher = fetcherReturning(List.of(new Object[] { b, "B" }, new Object[] { a, "A" }));

        var rows = fetcher.fetchData(Employee.class, List.of(a, b, a, a), List.of("firstName"));

        assertThat(names(rows)).containsExactly("A", "B", "A", "A");
    }

    @Test
    void aMissingOrInactiveIdFailsWithOnlyTheEntityAndCount() {
        // b is absent from the result (missing, or filtered out because it is inactive)
        DataFetcherService fetcher = fetcherReturning(java.util.Collections.singletonList(new Object[] { a, "SECRET-A" }));

        assertThatThrownBy(() -> fetcher.fetchData(Employee.class, List.of(a, b, c), List.of("firstName")))
                .isInstanceOf(com.almanara.edms.document.engine.exception.MissingSelectedRowsException.class)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Selected rows are missing or inactive for Employee: 2");
    }

    @Test
    void returnedRowsDoNotExposeTheId() {
        DataFetcherService fetcher = fetcherReturning(java.util.Collections.singletonList(new Object[] { a, "A", "X" }));

        var rows = fetcher.fetchData(Employee.class, List.of(a), List.of("firstName", "lastName"));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsOnlyKeys("firstName", "lastName")
                .containsEntry("firstName", "A").containsEntry("lastName", "X");
    }

    @Test
    void countMissingRowsCountsDistinctUnknownIds() {
        DataFetcherService fetcher = fetcherReturning(List.of(a)); // only a exists (and is active)

        assertThat(fetcher.countMissingRows(Employee.class, List.of(a, b, b, c))).isEqualTo(2);
        assertThat(fetcher.countMissingRows(Employee.class, List.of(a, a))).isZero();
        assertThat(fetcher.countMissingRows(Employee.class, List.of())).isZero();
    }
}
