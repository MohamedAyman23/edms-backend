package com.almanara.edms.order.service;

import org.springframework.stereotype.Component;

import com.almanara.edms.finance.settings.service.MoneyRecordProbe;
import com.almanara.edms.order.repository.OrderRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OrderMoneyRecordProbe implements MoneyRecordProbe {

    private final OrderRepository orderRepository;

    @Override
    public String source() {
        return "orders";
    }

    @Override
    public boolean hasMoneyRecords() {
        return orderRepository.existsAnyOrder();
    }
}