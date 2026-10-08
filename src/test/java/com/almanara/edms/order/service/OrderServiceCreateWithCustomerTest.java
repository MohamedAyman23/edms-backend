package com.almanara.edms.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.customer.dto.CustomerRequest;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.order.dto.CreateOrderWithCustomerRequest;
import com.almanara.edms.order.dto.OrderRequest;
import com.almanara.edms.order.entity.Order;
import com.almanara.edms.order.entity.OrderType;
import com.almanara.edms.order.mapper.OrderMapper;
import com.almanara.edms.order.repository.OrderRepository;
import com.almanara.edms.product.ProductRepository;

/** B8: the order created with a new customer belongs to that new customer, whatever order.customerId says. */
class OrderServiceCreateWithCustomerTest {

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private final OrderService service = new OrderService(orderRepository, customerRepository,
            mock(ProductRepository.class), mock(OrderMapper.class), mock(SequenceNumberService.class));

    @Test
    void anUnrelatedOrderCustomerIdDoesNotChooseTheCustomer() {
        when(customerRepository.save(any())).thenAnswer(inv -> {
            Customer saved = inv.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });
        when(orderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UUID unrelatedCustomerId = UUID.randomUUID();

        service.createWithCustomer(new CreateOrderWithCustomerRequest(
                new CustomerRequest(null, "Acme Ltd", null, null, null, null, null, null, null, null, null, null),
                new OrderRequest(null, unrelatedCustomerId, OrderType.PURCHASE, "USD", "notes", null)));

        ArgumentCaptor<Customer> newCustomer = ArgumentCaptor.forClass(Customer.class);
        verify(customerRepository).save(newCustomer.capture());
        ArgumentCaptor<Order> savedOrder = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(savedOrder.capture());

        assertThat(savedOrder.getValue().getCustomer()).isSameAs(newCustomer.getValue());
        assertThat(savedOrder.getValue().getCustomer().getId()).isNotEqualTo(unrelatedCustomerId);
        verify(customerRepository, never()).findById(any());
    }

    @Test
    void anOrderWithoutAnyCustomerIdIsCreatedForTheNewCustomer() {
        when(customerRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.createWithCustomer(new CreateOrderWithCustomerRequest(
                new CustomerRequest(null, "Acme Ltd", null, null, null, null, null, null, null, null, null, null),
                new OrderRequest(null, null, OrderType.PURCHASE, "USD", null, null)));

        ArgumentCaptor<Order> savedOrder = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(savedOrder.capture());
        assertThat(savedOrder.getValue().getCustomer()).isNotNull();
        assertThat(savedOrder.getValue().getCustomer().getCompanyName()).isEqualTo("Acme Ltd");
        verify(customerRepository, never()).findById(any());
    }
}
