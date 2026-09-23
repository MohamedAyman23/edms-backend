package com.almanara.edms.finance.paymentmethod.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.finance.paymentmethod.entity.PaymentMethod;

public interface PaymentMethodRepository extends BaseRepository<PaymentMethod, UUID> {

    Optional<PaymentMethod> findByCode(String code);

    boolean existsByCode(String code);
}