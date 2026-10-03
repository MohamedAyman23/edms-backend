package com.almanara.edms.finance.settings.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

/** B7: the probes report records straight from the table, soft-deleted rows included. */
class TableMoneyRecordProbeTest {

    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query query = mock(Query.class);

    private TableMoneyRecordProbe probe() {
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        return new TableMoneyRecordProbe("payments", "payments", entityManager);
    }

    @Test
    void reportsRecordsWhenTheTableHasRows() {
        when(query.getSingleResult()).thenReturn(Boolean.TRUE);

        assertThat(probe().hasMoneyRecords()).isTrue();
    }

    @Test
    void reportsNoRecordsWhenTheTableIsEmpty() {
        when(query.getSingleResult()).thenReturn(Boolean.FALSE);

        assertThat(probe().hasMoneyRecords()).isFalse();
    }

    @Test
    void queriesTheNamedTableWithoutAnActiveFilter() {
        when(query.getSingleResult()).thenReturn(Boolean.FALSE);

        TableMoneyRecordProbe probe = probe();
        probe.hasMoneyRecords();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(entityManager).createNativeQuery(sql.capture());
        assertThat(sql.getValue()).isEqualTo("SELECT EXISTS (SELECT 1 FROM edms.payments)");
        assertThat(probe.source()).isEqualTo("payments");
    }
}
