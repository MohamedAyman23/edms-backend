package com.almanara.edms.order.dto;

import org.springframework.data.domain.Page;

import java.util.List;

public record OrderPageResponse(

        List<CustomerOrderSummaryResponse> content,

        int page,

        int size,

        long totalElements,

        int totalPages,

        boolean first,

        boolean last

) {

    public static OrderPageResponse from(
            Page<CustomerOrderSummaryResponse> page
    ) {
        return new OrderPageResponse(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }
}