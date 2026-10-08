package com.almanara.edms.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.order.dto.OrderItemRequest;
import com.almanara.edms.order.dto.OrderRequest;
import com.almanara.edms.order.entity.Order;
import com.almanara.edms.order.entity.OrderItem;
import com.almanara.edms.order.entity.OrderStatus;
import com.almanara.edms.order.entity.OrderType;
import com.almanara.edms.order.mapper.OrderMapper;
import com.almanara.edms.order.repository.OrderRepository;
import com.almanara.edms.product.ProductRepository;

/** B2: PUT must apply customer, item and total changes instead of silently ignoring them. */
class OrderServiceUpdateTest {

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private final OrderMapper orderMapper = mock(OrderMapper.class);

    private OrderService service;
    private final UUID orderId = UUID.randomUUID();
    private Customer oldCustomer;
    private Order order;

    @BeforeEach
    void setUp() {
        service = new OrderService(orderRepository, customerRepository, mock(ProductRepository.class), orderMapper,
                mock(SequenceNumberService.class));

        oldCustomer = customer(true);
        order = new Order();
        order.setCustomer(oldCustomer);
        order.setStatus(OrderStatus.DRAFT);
        order.setCurrency("USD");
        OrderItem old = new OrderItem();
        old.setOrder(order);
        old.setProductName("old");
        old.setUnitOfMeasure("PCS");
        old.setQuantity(BigDecimal.ONE);
        old.setUnitPrice(new BigDecimal("10.00"));
        old.setTotalAmount(new BigDecimal("10.00"));
        order.getItems().add(old);

        when(orderRepository.findByIdWithItems(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void updateSwapsCustomerReplacesItemsAndRecalculatesTotals() {
        Customer newCustomer = customer(true);
        when(customerRepository.findById(newCustomer.getId())).thenReturn(Optional.of(newCustomer));

        service.update(orderId, request(newCustomer.getId(), "USD",
                List.of(item("widget", "2", "5.00", "1.00", "0.50"))));

        assertThat(order.getCustomer()).isSameAs(newCustomer);
        assertThat(order.getItems()).hasSize(1);
        assertThat(order.getItems().get(0).getProductName()).isEqualTo("widget");
        assertThat(order.getSubtotal()).isEqualByComparingTo("10.00");
        assertThat(order.getDiscountAmount()).isEqualByComparingTo("1.00");
        assertThat(order.getTaxAmount()).isEqualByComparingTo("0.50");
        assertThat(order.getTotalAmount()).isEqualByComparingTo("9.50");
    }

    @Test
    void nullItemsLeavesExistingItemsAndKeepsTotalsConsistent() {
        service.update(orderId, request(oldCustomer.getId(), "USD", null));

        assertThat(order.getItems()).hasSize(1);
        assertThat(order.getTotalAmount()).isEqualByComparingTo("10.00");
    }

    @Test
    void inactiveReplacementCustomerIsRejected() {
        Customer inactive = customer(false);
        when(customerRepository.findById(inactive.getId())).thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.update(orderId, request(inactive.getId(), "USD", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(order.getCustomer()).isSameAs(oldCustomer);
    }

    @Test
    void terminalOrdersCannotBeModified() {
        order.setStatus(OrderStatus.COMPLETED);

        assertThatThrownBy(() -> service.update(orderId, request(oldCustomer.getId(), "USD", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void currencyChangeNeedsDraftAndResubmittedItems() {
        assertThatThrownBy(() -> service.update(orderId, request(oldCustomer.getId(), "EUR", null)))
                .isInstanceOf(IllegalArgumentException.class);

        order.setStatus(OrderStatus.CONFIRMED);
        assertThatThrownBy(() -> service.update(orderId,
                request(oldCustomer.getId(), "EUR", List.of(item("widget", "1", "5.00", null, null)))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(order.getCurrency()).isEqualTo("USD");
    }

    @Test
    void currencyChangeWithItemsOnDraftIsApplied() {
        service.update(orderId, request(oldCustomer.getId(), "EUR", List.of(item("widget", "1", "5.00", null, null))));

        assertThat(order.getCurrency()).isEqualTo("EUR");
        assertThat(order.getTotalAmount()).isEqualByComparingTo("5.00");
    }

    private static Customer customer(boolean active) {
        Customer c = new Customer();
        c.setId(UUID.randomUUID());
        c.setActive(active);
        return c;
    }

    private static OrderItemRequest item(String name, String qty, String price, String discount, String tax) {
        return new OrderItemRequest(null, name, "PCS", new BigDecimal(qty), new BigDecimal(price),
                discount == null ? null : new BigDecimal(discount), tax == null ? null : new BigDecimal(tax), null);
    }

    private static OrderRequest request(UUID customerId, String currency, List<OrderItemRequest> items) {
        return new OrderRequest(null, customerId, OrderType.PURCHASE, currency, "notes", items);
    }
}
