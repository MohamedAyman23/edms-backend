package com.almanara.edms.finance.summary.mapper;

import com.almanara.edms.finance.summary.dto.FinanceSummaryResponse;
import com.almanara.edms.finance.summary.entity.FinanceSummary;

import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface FinanceSummaryMapper {
    FinanceSummaryResponse toResponse(FinanceSummary entity);
}