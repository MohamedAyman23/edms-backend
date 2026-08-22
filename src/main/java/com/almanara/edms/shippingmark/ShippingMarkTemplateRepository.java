package com.almanara.edms.shippingmark;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shippingmark.entity.ShippingMarkTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShippingMarkTemplateRepository extends BaseRepository<ShippingMarkTemplate, UUID> {

    Optional<ShippingMarkTemplate> findByName(String name);

    boolean existsByName(String name);

    List<ShippingMarkTemplate> findByCustomerCode(String customerCode);

    List<ShippingMarkTemplate> findByCustomerCodeIsNull();
}