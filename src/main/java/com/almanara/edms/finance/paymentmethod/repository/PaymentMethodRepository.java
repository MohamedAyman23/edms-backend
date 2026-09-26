package com.almanara.edms.finance.paymentmethod.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.paymentmethod.entity.PaymentMethod;

import org.springframework.data.jpa.repository.Query;

public interface PaymentMethodRepository extends BaseRepository<PaymentMethod, UUID> {

    Optional<PaymentMethod> findByCode(String code);

    boolean existsByCode(String code);

    /**
     * Highest sortOrder across ACTIVE rows only.
     *
     * Soft-deleted rows are excluded: they don't appear in any list,
     * so they don't need to occupy a priority slot. Deleting the item
     * at position 3 frees 3, and the next creation can reuse it
     * rather than always marching forward.
     *
     * If a soft-deleted row is later restored and its sortOrder
     * collides with a newer row's, that's a legal tie — the list
     * query's secondary sort on createdAt decides the order. No
     * unique constraint exists on sortOrder, so the DB accepts ties
     * without complaint.
     *
     * Returns null when no active rows exist; the service treats
     * that as "start at 0".
     */
    @Query("SELECT MAX(pm.sortOrder) FROM PaymentMethod pm WHERE pm.active = TRUE")
    Integer findMaxSortOrder();
}