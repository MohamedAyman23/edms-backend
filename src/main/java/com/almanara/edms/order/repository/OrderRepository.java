package com.almanara.edms.order.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.order.entity.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends BaseRepository<Order, UUID> {

    long countByActiveTrue();

    Optional<Order> findByOrderNumber(String orderNumber);

    boolean existsByOrderNumber(String orderNumber);

    boolean existsByCustomerIdAndActiveTrue(UUID customerId);

    /**
     * True if ANY order row exists, including soft-deleted ones (deleted orders
     * still carry money history). Used to guard base-currency changes.
     */
    @Query("SELECT CASE WHEN COUNT(o) > 0 THEN true ELSE false END FROM Order o")
    boolean existsAnyOrder();

    /**
     * Full order read.
     *
     * Loads:
     * Order -> Customer
     * Order -> Items -> Product
     *
     * in one controlled fetch plan.
     */
    @EntityGraph(attributePaths = {
            "customer",
            "items",
            "items.product"
    })
    @Query("""
            SELECT DISTINCT o
            FROM Order o
            WHERE o.id = :id
              AND o.active = true
            """)
    Optional<Order> findActiveByIdWithDetails(
            @Param("id") UUID id
    );

    @EntityGraph(attributePaths = {
            "customer",
            "items",
            "items.product"
    })
    @Query("""
            SELECT DISTINCT o
            FROM Order o
            WHERE o.orderNumber = :orderNumber
              AND o.active = true
            """)
    Optional<Order> findActiveByOrderNumberWithDetails(
            @Param("orderNumber") String orderNumber
    );

    /**
     * Used for Customer -> Orders page.
     *
     * IMPORTANT:
     * This intentionally returns lightweight projections rather than
     * full Order entities.
     */
    @Query("""
            SELECT
                o.id AS id,
                o.orderNumber AS orderNumber,
                o.orderType AS orderType,
                o.status AS status,
                o.currency AS currency,
                o.totalAmount AS totalAmount,
                o.orderedAt AS orderedAt
            FROM Order o
            WHERE o.customer.id = :customerId
              AND o.active = true
            ORDER BY o.createdAt DESC
            """)
    Page<CustomerOrderSummaryProjection> findCustomerOrderSummaries(
            @Param("customerId") UUID customerId,
            Pageable pageable
    );

    /**
     * Order + items + products + customer, for UPDATE.
     * Excludes soft-deleted orders: a deleted order must not be editable.
     */
    @Query("SELECT o FROM Order o " +
            "LEFT JOIN FETCH o.items i " +
            "LEFT JOIN FETCH i.product " +
            "JOIN FETCH o.customer " +
            "WHERE o.id = :id AND o.active = true")
    Optional<Order> findByIdWithItems(@Param("id") UUID id);
}