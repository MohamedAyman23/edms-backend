package com.almanara.edms.document.engine.dto;

import java.util.List;
import java.util.Map;

/**
 * Represents selected data for one table.
 * Contains a list of rows, each row is a map of field → value.
 */
public record TableData(
    String tableName,
    List<Map<String, Object>> rows
) {}