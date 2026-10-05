package com.almanara.edms.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.order.dto.OrderItemRequest;
import com.almanara.edms.order.dto.OrderRequest;
import com.almanara.edms.order.entity.Order;
import com.almanara.edms.order.entity.OrderItem;
import com.almanara.edms.order.entity.OrderType;
import com.almanara.edms.order.mapper.OrderMapper;
import com.almanara.edms.order.repository.OrderRepository;
import com.almanara.edms.product.ProductRepository;

/** Order money rules: ISO 4217 currency, minor-unit rounding per line (HALF_UP), discount bounds, 404 lookups. */
class OrderServiceMoneyTest {

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final CustomerRepository customerRepository = mock(CustomerRepository.class);
    private OrderService service;
    private Customer customer;

    @BeforeEach
    void setUp() {
        service = new OrderService(orderRepository, customerRepository, mock(ProductRepository.class),
                mock(OrderMapper.class), mock(SequenceNumberService.class));
        customer = new Customer();
        customer.setId(UUID.randomUUID());
        customer.setActive(true);
        when(customerRepository.findById(customer.getId())).thenReturn(Optional.of(customer));
        when(orderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ------------------------------------------------------------ currency

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "   " })
    void aMissingCurrencyIsRejectedOnCreate(String currency) {
        assertThatThrownBy(() -> service.create(request(currency, List.of(item("1", "10.00", null, null)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("currency is required");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void aLowercaseCurrencyIsStoredUppercase() {
        assertThat(create("usd", item("1", "10.00", null, null)).getCurrency()).isEqualTo("USD");
    }

    @ParameterizedTest
    @ValueSource(strings = { "XYZ", "US", "DOLLAR" })
    void aNonIsoCurrencyIsRejected(String currency) {
        assertThatThrownBy(() -> service.create(request(currency, List.of(item("1", "10.00", null, null)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid ISO 4217 currency code");
        verify(orderRepository, never()).save(any());
    }

    // ------------------------------------------------------------ rounding

    @Test
    void yenLinesAreRoundedToWholeUnitsBeforeTheyAreSummed() {
        // each line is 100.4 -> 100; summing unrounded lines first would give 200.8 -> 201
        Order order = create("JPY", item("1", "100.4", null, null), item("1", "100.4", null, null));

        assertThat(order.getItems()).extracting(OrderItem::getTotalAmount)
                .containsExactly(new BigDecimal("100"), new BigDecimal("100"));
        assertThat(order.getSubtotal()).isEqualTo(new BigDecimal("200"));
        assertThat(order.getTotalAmount()).isEqualTo(new BigDecimal("200"));
    }

    @Test
    void yenRoundsHalfUp() {
        // 3 x 33.335 = 100.005 -> 100; 1 x 0.5 = 0.5 -> 1 (HALF_UP)
        Order order = create("JPY", item("3", "33.335", null, null), item("1", "0.5", null, null));

        assertThat(order.getItems()).extracting(OrderItem::getTotalAmount)
                .containsExactly(new BigDecimal("100"), new BigDecimal("1"));
        assertThat(order.getTotalAmount()).isEqualTo(new BigDecimal("101"));
    }

    @Test
    void kuwaitiDinarKeepsThreeMinorDigits() {
        // gross 1.23456 -> 1.235; discount 0.0004 -> 0.000; tax 0.1235 -> 0.124; line = 1.235 - 0.000 + 0.124
        Order order = create("KWD", item("1", "1.23456", "0.0004", "0.1235"));

        OrderItem line = order.getItems().get(0);
        assertThat(line.getTotalAmount()).isEqualTo(new BigDecimal("1.359"));
        assertThat(line.getUnitPrice()).isEqualByComparingTo("1.23456"); // unit prices keep their precision
        assertThat(order.getSubtotal()).isEqualTo(new BigDecimal("1.235"));
        assertThat(order.getDiscountAmount()).isEqualTo(new BigDecimal("0.000"));
        assertThat(order.getTaxAmount()).isEqualTo(new BigDecimal("0.124"));
        assertThat(order.getTotalAmount()).isEqualTo(new BigDecimal("1.359"));
    }

    @Test
    void theOrderTotalIsTheSumOfTheRoundedLineTotals() {
        // USD: 3 x 0.333 = 0.999 -> 1.00; 1 x 2.005 -> 2.01; 2 x 1.115 = 2.23 with 0.104 discount -> 0.10, tax 0.005 -> 0.01
        Order order = create("USD", item("3", "0.333", null, null), item("1", "2.005", null, null),
                item("2", "1.115", "0.104", "0.005"));

        assertThat(order.getItems()).extracting(OrderItem::getTotalAmount)
                .containsExactly(new BigDecimal("1.00"), new BigDecimal("2.01"), new BigDecimal("2.14"));
        assertThat(order.getSubtotal()).isEqualTo(new BigDecimal("5.24"));
        assertThat(order.getDiscountAmount()).isEqualTo(new BigDecimal("0.10"));
        assertThat(order.getTaxAmount()).isEqualTo(new BigDecimal("0.01"));
        assertThat(order.getTotalAmount()).isEqualTo(new BigDecimal("5.15"));
        assertThat(order.getTotalAmount()).isEqualTo(order.getItems().stream()
                .map(OrderItem::getTotalAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    // ------------------------------------------------------------ discount

    @Test
    void aDiscountGreaterThanTheLineAmountIsRejectedEvenWhenTaxWouldOffsetIt() {
        assertThatThrownBy(() -> service.create(request("USD", List.of(item("1", "10.00", "10.01", "5.00")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("discountAmount cannot exceed the line amount");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void aDiscountEqualToTheLineAmountIsAllowed() {
        assertThat(create("USD", item("1", "10.00", "10.00", null)).getTotalAmount())
                .isEqualTo(new BigDecimal("0.00"));
    }

    // ------------------------------------------------------------ 404

    @Test
    void unknownOrdersAreNotFound() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.findById(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.findByOrderNumber("ORD-26-10-999"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.update(id, request("USD", null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------ helpers

    private Order create(String currency, OrderItemRequest... items) {
        service.create(request(currency, List.of(items)));
        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(saved.capture());
        return saved.getValue();
    }

    private OrderRequest request(String currency, List<OrderItemRequest> items) {
        return new OrderRequest(null, customer.getId(), OrderType.PURCHASE, currency, null, items);
    }

    private static OrderItemRequest item(String qty, String price, String discount, String tax) {
        return new OrderItemRequest(null, "widget", "PCS", new BigDecimal(qty), new BigDecimal(price),
                discount == null ? null : new BigDecimal(discount), tax == null ? null : new BigDecimal(tax), null);
    }
}
