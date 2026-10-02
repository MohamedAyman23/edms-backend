package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.almanara.edms.order.entity.Order;

class DataFetcherServiceTest {

    private final DataFetcherService service = new DataFetcherService();

    // D13: invoice finance extraction reads selections from the "orders" table
    @Test
    void ordersTableIsRegistered() {
        assertThat(service.isTableRegistered("orders")).isTrue();
        assertThat(service.resolveEntityClass("ORDERS")).isEqualTo(Order.class);
    }
}
