package com.almanara.edms.common.filter;

public record SearchCriteria(String key, SearchOperation operation, String value) {
}
