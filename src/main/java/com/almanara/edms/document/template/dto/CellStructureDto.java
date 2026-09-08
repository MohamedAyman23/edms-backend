package com.almanara.edms.document.template.dto;

public record CellStructureDto(

        int row,
        int column,

        String value,

        String backgroundColor,

        String fontColor,

        boolean bold,

        boolean italic,

        String horizontalAlignment,

        String verticalAlignment,

        boolean borderTop,
        boolean borderBottom,
        boolean borderLeft,
        boolean borderRight

) {
}