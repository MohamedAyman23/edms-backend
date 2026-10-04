package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

/**
 * DE-03: generating a document ({@code render(storageKey, ...)}) refuses a token of a selected table that reads a
 * field or relation the selection does not include; a NULL value, zero children and a table without a selection
 * still render blank, and {@code renderBytes} (previews) stays lenient.
 */
class ExcelSelectedDataTest {

    private static final String S = "S";
    private static final String KEY = "templates/t.xlsx";

    private final FileStorageService storage = mock(FileStorageService.class);
    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(storage, new ExcelWorkbookService(),
            metadataService);

    // ------------------------------------------------------------ refused

    @Test
    void aScalarFieldTheSelectionDoesNotIncludeFails() throws Exception {
        assertThatThrownBy(() -> generate(sheet(s -> text(s, 0, 0, "{{orders.notes}}")),
                orders(order("O1", 1))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessage("Template token {{orders.notes}} at S!A1 reads field 'notes' of orders, which the document's"
                        + " selection does not include; add it to the selection.");
    }

    @Test
    void aSumOrCollectionOfAFieldTheSelectionDoesNotIncludeFails() throws Exception {
        assertThatThrownBy(() -> generate(sheet(s -> text(s, 0, 0, "Total {{sum:orders.discount}}")),
                orders(order("O1", 1))))
                .isInstanceOf(MissingTemplateDataException.class).hasMessageContaining("field 'discount' of orders");
        assertThatThrownBy(() -> generate(sheet(s -> text(s, 0, 0, "{{collection:orders.notes|; }}")),
                orders(order("O1", 1))))
                .isInstanceOf(MissingTemplateDataException.class).hasMessageContaining("field 'notes' of orders");
    }

    @Test
    void aMissingFieldInsideARepeatingBlockFails() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 1, "orders"));

        assertThatThrownBy(() -> generate(sheet(s -> {
            text(s, 0, 0, "Orders");
            text(s, 1, 0, "{{orders.orderNumber}}");
            text(s, 1, 1, "{{orders.notes}}");
        }), orders(order("O1", 1), order("O2", 2))))
                .isInstanceOf(MissingTemplateDataException.class).hasMessageContaining("at S!B2 reads field 'notes'");
    }

    @Test
    void aRelationTheSelectionDoesNotIncludeFails() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));
        Map<String, Object> withoutItems = new LinkedHashMap<>(Map.of("orderNumber", "O1", "total", 1));

        assertThatThrownBy(() -> generate(masterDetail("{{orders.items.productName}}"), orders(withoutItems)))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessageContaining("reads relation 'items' of orders");
    }

    @Test
    void aChildFieldTheSelectionDoesNotIncludeFails() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThatThrownBy(() -> generate(masterDetail("{{orders.items.color}}"),
                orders(order("O1", 1, item("A1", 1)))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessageContaining("reads field 'color' of orders.items");
    }

    @Test
    void aNestedRelationFieldTheSelectionDoesNotIncludeFails() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "customers"));
        Map<String, Object> order = order("O1", 1, item("A1", 1));
        Map<String, Object> customer = new LinkedHashMap<>(Map.of("companyName", "K1"));
        customer.put(ChildRows.keyFor("orders"), new ChildRows(List.of(order)));

        assertThatThrownBy(() -> generate(sheet(s -> {
            text(s, 0, 0, "{{customers.companyName}}");
            text(s, 1, 0, "{{customers.orders.items.color}}"); // items selected without color
        }), context(new TableData("customers", List.of(customer)))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessageContaining("reads field 'color' of customers.orders.items");

        Map<String, Object> bare = new LinkedHashMap<>(Map.of("orderNumber", "O1"));
        customer.put(ChildRows.keyFor("orders"), new ChildRows(List.of(bare)));
        assertThatThrownBy(() -> generate(sheet(s -> {
            text(s, 0, 0, "{{customers.companyName}}");
            text(s, 1, 0, "{{customers.orders.items.productName}}");
        }), context(new TableData("customers", List.of(customer)))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessageContaining("reads relation 'items' of customers.orders");
    }

    // ------------------------------------------------------------ still blank

    @Test
    void aSelectedFieldWhoseValueIsNullRendersBlank() throws Exception {
        Map<String, Object> order = order("O1", 1);
        order.put("notes", null);

        assertThat(generate(sheet(s -> text(s, 0, 0, "[{{orders.notes}}]")), orders(order)))
                .containsExactly("[]");
    }

    @Test
    void aTableWithoutASelectionStillRendersBlank() throws Exception {
        assertThat(generate(sheet(s -> {
            text(s, 0, 0, "[{{customers.companyName}}]");
            text(s, 1, 0, "{{orders.orderNumber}} {{sum:customers.credit}}");
        }), orders(order("O1", 1)))).containsExactly("[]", "O1 0");
    }

    @Test
    void aSelectedRelationWithoutChildrenKeepsOneBlankDetailRow() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThat(generate(masterDetail("{{orders.items.color}}"), orders(order("O1", 1))))
                .containsExactly("O1", ""); // no child to read a field of: nothing is missing
    }

    @Test
    void runtimeDocumentAndUnregisteredPathTokensAreNotChecked() throws Exception {
        assertThat(generate(sheet(s -> text(s, 0, 0, "{{document.number}} {{runtime:x|d}} {{orders.foo.bar}}")),
                orders(order("O1", 1)))).containsExactly("DOC-1 d {{orders.foo.bar}}");
    }

    @Test
    void renderBytesStaysLenientForPreviews() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));
        Map<String, Object> withoutItems = new LinkedHashMap<>(Map.of("orderNumber", "O1", "total", 1));

        try (Workbook out = new XSSFWorkbook(new ByteArrayInputStream(renderer.renderBytes(
                masterDetail("{{orders.items.productName}} {{orders.notes}}"), orders(withoutItems))))) {
            assertThat(grid(out.getSheet(S))).containsExactly("O1", " ");
        }
    }

    // ------------------------------------------------------------ helpers

    /** Master row "{{orders.orderNumber}}", detail row {@code detailCell}. */
    private static byte[] masterDetail(String detailCell) throws Exception {
        return sheet(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, detailCell);
        });
    }

    @SafeVarargs
    private static Map<String, Object> order(String number, int total, Map<String, Object>... items) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("orderNumber", number);
        order.put("total", total);
        order.put(ChildRows.keyFor("items"), new ChildRows(List.of(items)));
        return order;
    }

    private static Map<String, Object> item(String product, int qty) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productName", product);
        item.put("qty", qty);
        return item;
    }

    @SafeVarargs
    private static DocumentContext orders(Map<String, Object>... orders) {
        return context(new TableData("orders", List.of(orders)));
    }

    private static DocumentContext context(TableData... tables) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(), List.of(tables),
                Map.of());
    }

    private void blocks(ExcelTemplateBlock... blocks) {
        when(metadataService.readMetadata(any())).thenReturn(new ExcelTemplateMetadata(1, List.of(blocks)));
    }

    /** Generation: the template comes from storage, as {@code DocumentEngineService} renders it. */
    private List<String> generate(byte[] template, DocumentContext context) throws Exception {
        if (org.mockito.Mockito.mockingDetails(metadataService).getStubbings().isEmpty()) {
            blocks();
        }
        when(storage.downloadFile(KEY)).thenReturn(new FileDownloadResponse(template, "t.xlsx", "x", template.length));
        try (Workbook out = new XSSFWorkbook(new ByteArrayInputStream(renderer.render(KEY, context)))) {
            return grid(out.getSheet(S));
        }
    }

    private static byte[] sheet(Consumer<Sheet> builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            builder.accept(wb.createSheet(S));
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void text(Sheet sheet, int row, int col, String value) {
        Row r = sheet.getRow(row) != null ? sheet.getRow(row) : sheet.createRow(row);
        r.createCell(col).setCellValue(value);
    }

    private static List<String> grid(Sheet sheet) {
        List<String> rows = new ArrayList<>();
        for (int r = 0; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            List<String> cells = new ArrayList<>();
            for (int c = 0; row != null && c < row.getLastCellNum(); c++) {
                Cell cell = row.getCell(c);
                cells.add(cell == null ? "" : switch (cell.getCellType()) {
                    case STRING -> cell.getStringCellValue();
                    case NUMERIC -> String.valueOf(cell.getNumericCellValue());
                    default -> "";
                });
            }
            rows.add(String.join("|", cells));
        }
        return rows;
    }
}
