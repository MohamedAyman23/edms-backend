package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.hr.employee.entity.Employee;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaQuery;

/** E1: the configurable maximum selected-row count (duplicates included) enforced by the data fetcher. */
class DocumentRowLimitTest {

    private final UUID a = UUID.randomUUID();

    private DataFetcherService fetcherWithLimit(int limit, EntityManager em) {
        DataFetcherService fetcher = new DataFetcherService();
        ReflectionTestUtils.setField(fetcher, "maxSelectedRows", limit);
        if (em != null) {
            ReflectionTestUtils.setField(fetcher, "entityManager", em);
        }
        return fetcher;
    }

    @Test
    void theDefaultLimitIsFiveThousand() {
        DataFetcherService fetcher = new DataFetcherService();

        assertThatCode(() -> fetcher.requireWithinRowLimit(5000, "employees")).doesNotThrowAnyException();
        assertThatThrownBy(() -> fetcher.requireWithinRowLimit(5001, "employees"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Too many rows selected for employees: 5001 (maximum 5000).");
    }

    @Test
    void theLimitIsConfigurable() {
        DataFetcherService fetcher = fetcherWithLimit(3, null);

        assertThatCode(() -> fetcher.requireWithinRowLimit(3, "t")).doesNotThrowAnyException();
        assertThatThrownBy(() -> fetcher.requireWithinRowLimit(4, "t")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fetchDataRejectsAnOversizedSelectionBeforeAnyQuery() {
        EntityManager em = mock(EntityManager.class);
        DataFetcherService fetcher = fetcherWithLimit(3, em);

        assertThatThrownBy(() -> fetcher.fetchData(Employee.class, List.of(a, a, a, a), List.of("firstName")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maximum 3");

        verify(em, never()).getCriteriaBuilder();
        verify(em, never()).getMetamodel();
    }

    @Test
    @SuppressWarnings("unchecked")
    void duplicatesCountTowardTheLimitAndSelectionsAtTheLimitStillWork() {
        List<UUID> oneIdRepeated = new ArrayList<>(Collections.nCopies(4, a));
        EntityManager deep = mock(EntityManager.class, RETURNS_DEEP_STUBS);
        when(deep.createQuery(any(CriteriaQuery.class)).getResultList())
                .thenReturn(Collections.singletonList(new Object[] { a, "A" }));
        DataFetcherService fetcher = fetcherWithLimit(4, deep);

        // exactly at the limit: still works, H4 behaviour (duplicates repeat the row) unchanged
        var rows = fetcher.fetchData(Employee.class, oneIdRepeated, List.of("firstName"));
        assertThat(rows).hasSize(4);

        // one over: rejected, the id is the same but each occurrence counts
        oneIdRepeated.add(a);
        assertThatThrownBy(() -> fetcher.fetchData(Employee.class, oneIdRepeated, List.of("firstName")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
