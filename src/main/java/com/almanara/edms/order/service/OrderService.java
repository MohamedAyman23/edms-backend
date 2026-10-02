package com.almanara.edms.order.service;

import com.almanara.edms.common.exception.ResourceNotFoundException;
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
import com.almanara.edms.product.entity.Product;
import com.almanara.edms.product.ProductRepository;
import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.common.repository.BaseRepository;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Year;
import java.time.YearMonth;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService extends AbstractCrudService<Order, UUID, OrderResponse, OrderRequest> {

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final OrderMapper orderMapper;
    private final SequenceNumberService sequenceNumberService;

    public OrderService(
            OrderRepository orderRepository,
            CustomerRepository customerRepository,
            ProductRepository productRepository,
            OrderMapper orderMapper,
            SequenceNumberService sequenceNumberService) {
        this.orderRepository = orderRepository;
        this.customerRepository = customerRepository;
        this.productRepository = productRepository;
        this.orderMapper = orderMapper;
        this.sequenceNumberService = sequenceNumberService;
    }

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
                "orderNumber",
                "orderType",
                "status",
                "currency",
                "subtotal",
                "discountAmount",
                "taxAmount",
                "totalAmount",
                "orderedAt",
                "createdAt",
                "updatedAt");
    }

    /**
     * Create Order for an EXISTING Customer.
     */
    @Override
    @Transactional
    public OrderResponse create(OrderRequest request) {

        Customer customer = customerRepository.findById(request.customerId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Customer not found: " + request.customerId()));

        if (!customer.isActive()) {
            throw new IllegalArgumentException(
                    "Customer is inactive: " + request.customerId());
        }

        Order order = new Order();

        order.setOrderNumber(generateOrderNumber());
        order.setCustomer(customer);
        order.setOrderType(request.orderType());
        order.setStatus(OrderStatus.DRAFT);
        order.setCurrency(request.currency());
        order.setNotes(request.notes());

        buildItems(order, request.items());

        calculateTotals(order);

        Order saved = orderRepository.save(order);

        return orderMapper.toResponse(saved);
    }

    /**
     * Create Customer + Order atomically.
     *
     * If either operation fails, the whole transaction rolls back.
     */
    @Transactional
    public OrderResponse createWithCustomer(
            CreateOrderWithCustomerRequest request) {

        CustomerRequest customerRequest = request.customer();

        Customer customer = new Customer();

        customer.setCustomerCode(generateCustomerCode());
        customer.setCompanyName(customerRequest.companyName());
        customer.setCountry(customerRequest.country());
        customer.setCity(customerRequest.city());
        customer.setAddress(customerRequest.address());
        customer.setContactPerson(customerRequest.contactPerson());
        customer.setEmail(customerRequest.email());
        customer.setPhone(customerRequest.phone());
        customer.setTaxNumber(customerRequest.taxNumber());
        customer.setPreferredCurrency(customerRequest.preferredCurrency());
        customer.setPreferredPaymentTerms(
                customerRequest.preferredPaymentTerms());
        customer.setPreferredIncoterm(
                customerRequest.preferredIncoterm());

        Customer savedCustomer = customerRepository.save(customer);

        OrderRequest orderRequest = request.order();

        Order order = new Order();

        order.setOrderNumber(generateOrderNumber());
        order.setCustomer(savedCustomer);
        order.setOrderType(orderRequest.orderType());
        order.setStatus(OrderStatus.DRAFT);
        order.setCurrency(orderRequest.currency());
        order.setNotes(orderRequest.notes());

        buildItems(order, orderRequest.items());

        calculateTotals(order);

        Order savedOrder = orderRepository.save(order);

        return orderMapper.toResponse(savedOrder);
    }

    /**
     * Full update.
     *
     *  - Terminal orders (COMPLETED / CANCELLED) are immutable.
     *  - orderType and notes are copied by the mapper.
     *  - Customer is swapped when the request names a different (active) one.
     *  - Items: null = leave items alone; empty list = remove all items; otherwise full replace.
     *  - Currency can only change while DRAFT, and only together with re-submitted items:
     *    the stored prices are in the OLD currency and are never converted.
     *  - Totals are always re-derived from the items (same rules as create).
     */
    @Override
    @Transactional
    public OrderResponse update(UUID id, OrderRequest request) {

        Order existing = orderRepository.findByIdWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));

        OrderStatus status = existing.getStatus();
        if (status == OrderStatus.COMPLETED || status == OrderStatus.CANCELLED) {
            throw new IllegalStateException(
                    "Order " + existing.getOrderNumber() + " is " + status + " and cannot be modified");
        }

        boolean currencyChanged = request.currency() != null
                && !request.currency().equalsIgnoreCase(existing.getCurrency());
        if (currencyChanged) {
            if (status != OrderStatus.DRAFT) {
                throw new IllegalStateException(
                        "Currency of order " + existing.getOrderNumber() + " can only be changed while it is DRAFT");
            }
            if (request.items() == null) {
                throw new IllegalArgumentException(
                        "Changing the currency requires re-submitting the items with prices in " + request.currency());
            }
        }

        orderMapper.updateEntityFromRequest(request, existing);

        if (currencyChanged) {
            existing.setCurrency(request.currency());
        }

        if (request.customerId() == null) {
            throw new IllegalArgumentException("customerId is required");
        }
        if (!request.customerId().equals(existing.getCustomer().getId())) {
            Customer customer = customerRepository.findById(request.customerId())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Customer not found: " + request.customerId()));
            if (!customer.isActive()) {
                throw new IllegalArgumentException("Customer is inactive: " + request.customerId());
            }
            existing.setCustomer(customer);
        }

        if (request.items() != null) {
            existing.getItems().clear(); // orphanRemoval = true on Order.items
            buildItems(existing, request.items());
        }

        calculateTotals(existing);

        return orderMapper.toResponse(orderRepository.save(existing));
    }

    /**
     * Full Order details.
     *
     * Uses EntityGraph so mapping the response does not generate
     * Customer / Item / Product N+1 queries.
     */
    @Override
    @Transactional
    public OrderResponse findById(UUID id) {

        Order order = orderRepository.findActiveByIdWithDetails(id)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Order not found: " + id));

        return orderMapper.toResponse(order);
    }

    /**
     * Full Order details by order number.
     */
    @Transactional
    public OrderResponse findByOrderNumber(String orderNumber) {

        Order order = orderRepository.findActiveByOrderNumberWithDetails(orderNumber)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Order not found: " + orderNumber));

        return orderMapper.toResponse(order);
    }

    /**
     * Customer -> Orders.
     *
     * Lightweight projection.
     * Does NOT load OrderItems or Products.
     */
    @Transactional
    public OrderPageResponse findCustomerOrders(
            UUID customerId,
            Pageable pageable) {

        if (!customerRepository.existsById(customerId)) {
            throw new IllegalArgumentException(
                    "Customer not found: " + customerId);
        }

        Page<CustomerOrderSummaryProjection> page = orderRepository.findCustomerOrderSummaries(
                customerId,
                pageable);

        Page<CustomerOrderSummaryResponse> response = page.map(this::toCustomerOrderSummary);

        return OrderPageResponse.from(response);
    }

    private CustomerOrderSummaryResponse toCustomerOrderSummary(
            CustomerOrderSummaryProjection projection) {

        return new CustomerOrderSummaryResponse(
                projection.getId(),
                projection.getOrderNumber(),
                projection.getOrderType(),
                projection.getStatus(),
                projection.getCurrency(),
                projection.getTotalAmount(),
                projection.getOrderedAt());
    }

    /**
     * Builds OrderItems efficiently.
     *
     * IMPORTANT:
     * We collect all Product IDs first and fetch them in ONE query.
     *
     * We NEVER do:
     *
     * for (...) {
     * productRepository.findById(...)
     * }
     *
     * which would create N queries.
     */
    private void buildItems(Order order, List<OrderItemRequest> requests) {

        if (requests == null || requests.isEmpty()) {
            return;
        }

        Set<UUID> productIds = requests.stream()
                .map(orderItemRequest -> orderItemRequest.productId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<UUID, Product> productsById = new HashMap<>();

        if (!productIds.isEmpty()) {

            List<Product> products = productRepository.findAllById(productIds);

            productsById = products.stream()
                    .collect(Collectors.toMap(
                            product -> product.getId(),
                            Function.identity()));

            if (productsById.size() != productIds.size()) {

                Set<UUID> missingIds = new HashSet<>(productIds);
                missingIds.removeAll(productsById.keySet());
                throw new IllegalArgumentException(
                        "Products not found: " + missingIds);
            }

            for (Product product : products) {

                if (!product.isActive()) {
                    throw new IllegalArgumentException("Product is inactive: " + product.getId());
                }
            }
        }

        for (OrderItemRequest request : requests) {

            Product product = request.productId() == null
                    ? null
                    : productsById.get(request.productId());

            OrderItem item = new OrderItem();

            item.setOrder(order);

            if (product != null) {

                item.setProduct(product);

                /*
                 * Transaction snapshots.
                 */
                item.setProductCode(product.getProductCode());
                item.setProductName(product.getProductName());
                item.setUnitOfMeasure(product.getUnitOfMeasure());

            } else {

                /*
                 * Ad-hoc item.
                 */
                if (request.productName() == null
                        || request.productName().isBlank()) {

                    throw new IllegalArgumentException(
                            "productName is required when productId is null");
                }

                if (request.unitOfMeasure() == null
                        || request.unitOfMeasure().isBlank()) {

                    throw new IllegalArgumentException(
                            "unitOfMeasure is required when productId is null");
                }

                item.setProductName(request.productName());
                item.setUnitOfMeasure(request.unitOfMeasure());
            }

            item.setQuantity(request.quantity());
            item.setUnitPrice(request.unitPrice());

            BigDecimal discount = defaultZero(request.discountAmount());

            BigDecimal tax = defaultZero(request.taxAmount());

            item.setDiscountAmount(discount);
            item.setTaxAmount(tax);

            BigDecimal lineSubtotal = request.quantity()
                    .multiply(request.unitPrice());

            BigDecimal lineTotal = lineSubtotal
                    .subtract(discount)
                    .add(tax);

            if (lineTotal.compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException(
                        "Order item total cannot be negative");
            }

            item.setTotalAmount(lineTotal);
            item.setNotes(request.notes());

            order.getItems().add(item);
        }
    }

    private void calculateTotals(Order order) {

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal discount = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;

        for (OrderItem item : order.getItems()) {

            subtotal = subtotal.add(
                    item.getQuantity()
                            .multiply(item.getUnitPrice()));

            discount = discount.add(
                    defaultZero(item.getDiscountAmount()));

            tax = tax.add(
                    defaultZero(item.getTaxAmount()));

            total = total.add(
                    item.getTotalAmount());
        }

        order.setSubtotal(subtotal);
        order.setDiscountAmount(discount);
        order.setTaxAmount(tax);
        order.setTotalAmount(total);
    }

    private BigDecimal defaultZero(BigDecimal value) {
        return value == null
                ? BigDecimal.ZERO
                : value;
    }

    private String generateOrderNumber() {

        /*
         * Use the same method/signature you already use
         * for ProductService / CustomerService.
         */

        int year = Year.now().getValue() % 100; // last two digits, e.g., 26
        int month = YearMonth.now().getMonthValue(); // 1-12
        String yearMonth = String.format("%02d%02d", year, month); // e.g., "2608"
        long seq = sequenceNumberService.getNextSequenceForKey("ORD_" + yearMonth);
        return String.format("ORD-%02d-%02d-%03d", year, month, seq);
    }

    private String generateCustomerCode() {
        int year = Year.now().getValue() % 100; // last two digits, e.g., 26
        int month = YearMonth.now().getMonthValue(); // 1-12
        String yearMonth = String.format("%02d%02d", year, month); // e.g., "2608"
        long seq = sequenceNumberService.getNextSequenceForKey("customer_" + yearMonth);
        return String.format("CUST-%02d-%02d-%03d", year, month, seq);
    }
}