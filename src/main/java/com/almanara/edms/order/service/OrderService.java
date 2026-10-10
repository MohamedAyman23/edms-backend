package com.almanara.edms.order.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Year;
import java.time.YearMonth;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.customer.dto.CustomerRequest;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.order.dto.CreateOrderWithCustomerRequest;
import com.almanara.edms.order.dto.CustomerOrderSummaryResponse;
import com.almanara.edms.order.dto.OrderItemRequest;
import com.almanara.edms.order.dto.OrderPageResponse;
import com.almanara.edms.order.dto.OrderRequest;
import com.almanara.edms.order.dto.OrderResponse;
import com.almanara.edms.order.entity.Order;
import com.almanara.edms.order.entity.OrderItem;
import com.almanara.edms.order.entity.OrderStatus;
import com.almanara.edms.order.mapper.OrderMapper;
import com.almanara.edms.order.repository.CustomerOrderSummaryProjection;
import com.almanara.edms.order.repository.OrderRepository;
import com.almanara.edms.product.ProductRepository;
import com.almanara.edms.product.entity.Product;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService extends AbstractCrudService<Order, UUID, OrderResponse, OrderRequest> {

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final OrderMapper orderMapper;
    private final SequenceNumberService sequenceNumberService;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Order, UUID> repository() {
        return orderRepository;
    }

    @Override
    protected EntityMapper<Order, OrderResponse, OrderRequest> mapper() {
        return orderMapper;
    }

    @Override
    protected String entityName() {
        return "Order";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("orderNumber", "orderType", "status", "currency");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("orderNumber", "currency", "notes");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of(
                "orderNumber", "orderType", "status", "currency",
                "subtotal", "discountAmount", "taxAmount", "totalAmount",
                "orderedAt", "createdAt", "updatedAt");
    }

    // ==================== CREATE ====================

    /** Create an Order for an EXISTING Customer. */
    @Override
    @Transactional
    public OrderResponse create(OrderRequest request) {
        Customer customer = requireActiveCustomer(request.customerId());
        Order saved = orderRepository.save(newOrder(customer, request));
        return orderMapper.toResponse(saved);
    }

    /** Create Customer + Order atomically. Any failure rolls back both. */
    @Transactional
    public OrderResponse createWithCustomer(CreateOrderWithCustomerRequest request) {

        CustomerRequest c = request.customer();

        Customer customer = new Customer();
        customer.setCustomerCode(generateCustomerCode());
        customer.setCompanyName(c.companyName());
        customer.setCountry(c.country());
        customer.setCity(c.city());
        customer.setAddress(c.address());
        customer.setContactPerson(c.contactPerson());
        customer.setEmail(c.email());
        customer.setPhone(c.phone());
        customer.setTaxNumber(c.taxNumber());
        customer.setPreferredCurrency(c.preferredCurrency());
        customer.setPreferredPaymentTerms(c.preferredPaymentTerms());
        customer.setPreferredIncoterm(c.preferredIncoterm());

        Customer savedCustomer = customerRepository.save(customer);
        Order savedOrder = orderRepository.save(newOrder(savedCustomer, request.order()));
        return orderMapper.toResponse(savedOrder);
    }

    // ==================== UPDATE ====================

    /**
     * Full update.
     *
     *  - Terminal orders (COMPLETED / CANCELLED) are immutable.
     *  - orderType and notes are copied by the mapper.
     *  - Customer is swapped when the request names a different (active) one.
     *  - Items: null = leave items alone; empty list = remove all items; otherwise full replace.
     *  - Currency can only change while DRAFT, and only together with re-submitted items:
     *    the stored prices are in the OLD currency and are never converted, so silently relabelling
     *    them would change what the order is worth.
     *  - Totals are always re-derived on the server from the items (same rules as create).
     */
    @Override
    @Transactional
    public OrderResponse update(UUID id, OrderRequest request) {
        Order existing = orderRepository.findByIdWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));

        OrderStatus status = existing.getStatus();
        if (status == OrderStatus.COMPLETED || status == OrderStatus.CANCELLED) {
            throw new ConflictException(
                    "Order " + existing.getOrderNumber() + " is " + status + " and cannot be modified");
        }

        String requestedCurrency = request.currency() == null
                ? null
                : currencyOf(request.currency()).getCurrencyCode();
        boolean currencyChanged = requestedCurrency != null
                && !requestedCurrency.equals(existing.getCurrency());

        if (currencyChanged) {
            if (status != OrderStatus.DRAFT) {
                throw new ConflictException(
                        "Currency of order " + existing.getOrderNumber() + " can only be changed while it is DRAFT");
            }
            if (request.items() == null) {
                throw new BadRequestException(
                        "Changing the currency requires re-submitting the items with prices in " + requestedCurrency);
            }
        }

        orderMapper.updateEntityFromRequest(request, existing);

        if (currencyChanged) {
            existing.setCurrency(requestedCurrency);
        }

        if (!request.customerId().equals(existing.getCustomer().getId())) {
            existing.setCustomer(requireActiveCustomer(request.customerId()));
        }

        if (request.items() != null) {
            existing.getItems().clear();          // requires orphanRemoval = true on Order.items
            applyItems(existing, request.items());
        }

        calculateTotals(existing);

        Order saved = orderRepository.save(existing);
        log.info("Order updated: number={}, items={}, total={} {}",
                saved.getOrderNumber(), saved.getItems().size(), saved.getTotalAmount(), saved.getCurrency());
        return orderMapper.toResponse(saved);
    }

    // ==================== READS ====================

    /** Full order details; the EntityGraph avoids Customer/Item/Product N+1. */
    @Override
    @Transactional(readOnly = true)
    public OrderResponse findById(UUID id) {
        Order order = orderRepository.findActiveByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));
        return orderMapper.toResponse(order);
    }

    @Transactional(readOnly = true)
    public OrderResponse findByOrderNumber(String orderNumber) {
        Order order = orderRepository.findActiveByOrderNumberWithDetails(orderNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderNumber));
        return orderMapper.toResponse(order);
    }

    /** Customer -> Orders. Lightweight projection: no items, no products. */
    @Transactional(readOnly = true)
    public OrderPageResponse findCustomerOrders(UUID customerId, Pageable pageable) {
        if (!customerRepository.existsById(customerId)) {
            throw new ResourceNotFoundException("Customer not found: " + customerId);
        }
        Page<CustomerOrderSummaryProjection> page =
                orderRepository.findCustomerOrderSummaries(customerId, pageable);
        Page<CustomerOrderSummaryResponse> response = page.map(this::toCustomerOrderSummary);
        return OrderPageResponse.from(response);
    }

    private CustomerOrderSummaryResponse toCustomerOrderSummary(CustomerOrderSummaryProjection p) {
        return new CustomerOrderSummaryResponse(
                p.getId(), p.getOrderNumber(), p.getOrderType(), p.getStatus(),
                p.getCurrency(), p.getTotalAmount(), p.getOrderedAt());
    }

    // ==================== SHARED BUILD LOGIC (create + update) ====================

    private Order newOrder(Customer customer, OrderRequest request) {
        Order order = new Order();
        order.setOrderNumber(generateOrderNumber());
        order.setCustomer(customer);
        order.setOrderType(request.orderType());
        order.setStatus(OrderStatus.DRAFT);
        order.setCurrency(currencyOf(request.currency()).getCurrencyCode());
        order.setNotes(request.notes());

        applyItems(order, request.items());
        calculateTotals(order);
        return order;
    }

    private Customer requireActiveCustomer(UUID customerId) {
        if (customerId == null) {
            throw new BadRequestException("customerId is required");
        }
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new BadRequestException("Customer not found: " + customerId));
        if (!customer.isActive()) {
            throw new BadRequestException("Customer is inactive: " + customerId);
        }
        return customer;
    }

    /**
     * Builds OrderItems for BOTH create and update, so the two paths cannot drift apart.
     * All products are fetched in ONE query. Every amount is validated and rounded to the
     * order currency's minor units; line totals are derived here, never taken from the client.
     */
    private void applyItems(Order order, List<OrderItemRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }
        int scale = fractionDigits(order.getCurrency());

        Set<UUID> productIds = requests.stream()
                .map(orderItemRequest -> orderItemRequest.productId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, Product> productsById = loadActiveProducts(productIds);

        for (OrderItemRequest r : requests) {

            Product product = r.productId() == null ? null : productsById.get(r.productId());

            OrderItem item = new OrderItem();
            item.setOrder(order);

            if (product != null) {
                item.setProduct(product);
                // Snapshots: an order must keep showing what was sold, even if the product changes later.
                item.setProductCode(product.getProductCode());
                item.setProductName(product.getProductName());
                item.setUnitOfMeasure(product.getUnitOfMeasure());
            } else {
                if (r.productName() == null || r.productName().isBlank()) {
                    throw new BadRequestException("productName is required when productId is null");
                }
                if (r.unitOfMeasure() == null || r.unitOfMeasure().isBlank()) {
                    throw new BadRequestException("unitOfMeasure is required when productId is null");
                }
                item.setProductName(r.productName());
                item.setUnitOfMeasure(r.unitOfMeasure());
            }

            BigDecimal quantity = r.quantity();
            BigDecimal unitPrice = r.unitPrice();
            if (quantity.signum() <= 0) {
                throw new BadRequestException("quantity must be greater than zero");
            }
            if (unitPrice.signum() < 0) {
                throw new BadRequestException("unitPrice is required and cannot be negative");
            }

            BigDecimal discount = money(defaultZero(r.discountAmount()), scale);
            BigDecimal tax = money(defaultZero(r.taxAmount()), scale);
            if (discount.signum() < 0 || tax.signum() < 0) {
                throw new BadRequestException("discountAmount and taxAmount cannot be negative");
            }

            BigDecimal gross = money(quantity.multiply(unitPrice), scale);
            if (discount.compareTo(gross) > 0) {
                throw new BadRequestException("discountAmount cannot exceed the line amount");
            }

            item.setQuantity(quantity);
            item.setUnitPrice(unitPrice);               // unit prices keep their own precision
            item.setDiscountAmount(discount);
            item.setTaxAmount(tax);
            item.setTotalAmount(gross.subtract(discount).add(tax));
            item.setNotes(r.notes());

            order.getItems().add(item);
        }
    }

    private Map<UUID, Product> loadActiveProducts(Set<UUID> productIds) {
        if (productIds.isEmpty()) {
            return new HashMap<>();
        }
        Map<UUID, Product> byId = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(product -> product.getId(), Function.identity()));

        if (byId.size() != productIds.size()) {
            Set<UUID> missing = new HashSet<>(productIds);
            missing.removeAll(byId.keySet());
            throw new BadRequestException("Products not found: " + missing);
        }
        for (Product product : byId.values()) {
            if (!product.isActive()) {
                throw new BadRequestException("Product is inactive: " + product.getId());
            }
        }
        return byId;
    }

    /** subtotal - discount + tax == total, exactly, because every line is rounded before summing. */
    private void calculateTotals(Order order) {
        int scale = fractionDigits(order.getCurrency());

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal discount = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;

        for (OrderItem item : order.getItems()) {
            subtotal = subtotal.add(money(item.getQuantity().multiply(item.getUnitPrice()), scale));
            discount = discount.add(defaultZero(item.getDiscountAmount()));
            tax = tax.add(defaultZero(item.getTaxAmount()));
            total = total.add(item.getTotalAmount());
        }

        order.setSubtotal(money(subtotal, scale));
        order.setDiscountAmount(money(discount, scale));
        order.setTaxAmount(money(tax, scale));
        order.setTotalAmount(money(total, scale));
    }

    // ==================== MONEY HELPERS ====================

    private static Currency currencyOf(String code) {
        if (code == null || code.isBlank()) {
            throw new BadRequestException("currency is required");
        }
        try {
            return Currency.getInstance(code.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid ISO 4217 currency code: " + code);
        }
    }

    /** Minor-unit digits of the currency (USD 2, JPY 0, KWD 3). */
    private static int fractionDigits(String currencyCode) {
        return Math.max(0, currencyOf(currencyCode).getDefaultFractionDigits());
    }

    private static BigDecimal money(BigDecimal value, int scale) {
        return value.setScale(scale, RoundingMode.HALF_UP);
    }

    private static BigDecimal defaultZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    // ==================== NUMBER GENERATION ====================

    private String generateOrderNumber() {
        int year = Year.now().getValue() % 100;
        int month = YearMonth.now().getMonthValue();
        String yearMonth = String.format("%02d%02d", year, month);
        long seq = sequenceNumberService.getNextSequenceForKey("ORD_" + yearMonth);
        return String.format("ORD-%02d-%02d-%03d", year, month, seq);
    }

    private String generateCustomerCode() {
        int year = Year.now().getValue() % 100;
        int month = YearMonth.now().getMonthValue();
        String yearMonth = String.format("%02d%02d", year, month);
        long seq = sequenceNumberService.getNextSequenceForKey("customer_" + yearMonth);
        return String.format("CUST-%02d-%02d-%03d", year, month, seq);
    }
}