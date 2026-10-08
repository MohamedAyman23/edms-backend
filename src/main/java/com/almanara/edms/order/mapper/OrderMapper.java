package com.almanara.edms.order.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.order.dto.OrderItemResponse;
import com.almanara.edms.order.dto.OrderRequest;
import com.almanara.edms.order.dto.OrderResponse;
import com.almanara.edms.order.entity.Order;
import com.almanara.edms.order.entity.OrderItem;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

@Component
public class OrderMapper
                implements EntityMapper<Order, OrderResponse, OrderRequest> {

        @Override
        public OrderResponse toResponse(Order order) {

                List<OrderItemResponse> items = order.getItems() == null
                                ? Collections.emptyList()
                                : order.getItems()
                                                .stream()
                                                .map(this::toItemResponse)
                                                .toList();

                return new OrderResponse(
                                order.getId(),
                                order.getOrderNumber(),

                                order.getCustomer().getId(),
                                order.getCustomer().getCompanyName(),

                                order.getOrderType(),
                                order.getStatus(),
                                order.getCurrency(),

                                order.getSubtotal(),
                                order.getDiscountAmount(),
                                order.getTaxAmount(),
                                order.getTotalAmount(),

                                order.getNotes(),

                                order.getOrderedAt(),
                                order.getCompletedAt(),
                                order.getCancelledAt(),

                                items,

                                order.isActive(),
                                order.getCreatedAt(),
                                order.getUpdatedAt(),
                                order.getCreatedBy(),
                                order.getUpdatedBy());
        }

        private OrderItemResponse toItemResponse(OrderItem item) {

                return new OrderItemResponse(
                                item.getId(),

                                item.getProduct() != null
                                                ? item.getProduct().getId()
                                                : null,

                                item.getProductCode(),
                                item.getProductName(),
                                item.getUnitOfMeasure(),

                                item.getQuantity(),
                                item.getUnitPrice(),
                                item.getDiscountAmount(),
                                item.getTaxAmount(),
                                item.getTotalAmount(),

                                item.getNotes());
        }

        @Override
        public Order toEntity(OrderRequest request) {

                Order order = new Order();

                /*
                 * Order number, customer, currency, items and totals are set by
                 * OrderService: they need lookups, validation and money rules.
                 */
                order.setOrderType(request.orderType());
                order.setNotes(request.notes());

                return order;
        }

        /**
         * Copies ONLY the plain descriptive fields.
         *
         * This is deliberately narrow, and OrderService.update is what applies the
         * rest:
         * - customer swap, items replace and totals (need lookups + validation)
         * - currency (changing it relabels amounts, so it has its own rules)
         * - status and order number (owned by the workflow, never by a PUT)
         */
        @Override
        public void updateEntityFromRequest(
                        OrderRequest request,
                        Order order) {

                order.setOrderType(request.orderType());
                order.setNotes(request.notes());
        }
}