package com.almanara.edms.document.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/** Upload an Excel file, map cells to data fields, check it, publish it, and generate from it. */
class TemplateUploadIT extends EdmsApiIntegrationTest {

    /** A tiny packing-list-like sheet: labels, one cell that already holds a token, and some blanks. */
    private static byte[] workbook() throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Packing List");
            sheet.createRow(0).createCell(0).setCellValue("PACKING LIST");
            var r1 = sheet.createRow(1);
            r1.createCell(0).setCellValue("VESSEL");
            r1.createCell(2).setCellValue("{{shipments.blNumber}}"); // already a token in the uploaded file
            sheet.createRow(2).createCell(0).setCellValue("CONTAINERS");
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void uploadMapCheckPublishAndPreview() throws Exception {
        String code = "TPL" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        String typeId = post("/document-types", Map.of("code", code, "name", code, "numberingPrefix", code))
                .expect(201).body().get("id").asString();

        // 1. upload + analyse
        JsonNode analysis = postMultipartOk("/template-mapper/upload-and-analyze",
                Map.of("documentTypeId", typeId, "name", code + " sheet", "format", "EXCEL"), "sheet.xlsx", workbook());
        assertThat(analysis.get("type").asString()).isEqualTo("EXCEL");
        assertThat(analysis.get("sheets").get(0).get("sheetName").asString()).isEqualTo("Packing List");
        List<String> detected = analysis.get("detectedTexts").valueStream().map(t -> t.get("location").asString()).toList();
        assertThat(detected).contains("Packing List!A2");                                   // labels are offered for mapping
        assertThat(detected).doesNotContain("Packing List!C2");                             // the token cell isn't
        assertThat(analysis.get("availableTables").valueStream().map(t -> t.get("name").asString()).toList())
                .contains("shipments", "containers");

        // 2. map B2 (a blank cell) to a value and A3's neighbour to a collection
        Map<String, Object> mapping = Map.of(
                "fileId", analysis.get("fileId").asString(), "type", "EXCEL", "name", code + " sheet",
                "documentTypeId", typeId, "format", "EXCEL",
                "mappings", Map.of("cell:B2", "shipments.vessel"),
                "collectionMappings", Map.of("cell:B3", Map.of("tableName", "containers", "fieldName", "containerNumber", "delimiter", "\\n")),
                "locationMap", Map.of("cell:B2", "Packing List!B2", "cell:B3", "Packing List!B3"));
        JsonNode created = post("/template-mapper/create-from-mapping", mapping).expect(200).body();
        String versionId = created.get("version").get("id").asString();
        assertThat(created.get("version").get("status").asString()).isEqualTo("DRAFT");
        // the collection token is reported separately from plain tokens, so only the 2 plain ones count here
        assertThat(created.get("validation").get("tokensFound").asInt()).isEqualTo(2);
        assertThat(created.get("validation").get("valid").asBoolean()).isTrue();

        // 3. open it again from storage: tokens are there where we put them
        JsonNode opened = get("/template-versions/" + versionId + "/analysis").expect(200).body();
        Map<String, String> byLocation = new java.util.HashMap<>();
        opened.get("cells").forEach(c -> byLocation.put(c.get("location").asString(), c.get("text").asString()));
        assertThat(byLocation.get("Packing List!B2")).isEqualTo("{{shipments.vessel}}");
        assertThat(byLocation.get("Packing List!C2")).isEqualTo("{{shipments.blNumber}}");
        assertThat(byLocation.get("Packing List!B3")).startsWith("{{collection:containers.containerNumber|");
        assertThat(byLocation.get("Packing List!A1")).isEqualTo("PACKING LIST");

        // 4. the stored file and a rendered preview both download as real workbooks
        for (String suffix : List.of("file", "preview")) {
            var res = getBytes("/template-versions/" + versionId + "/" + suffix);
            assertThat(res.statusCode()).isEqualTo(200);
            try (Workbook wb = new XSSFWorkbook(new java.io.ByteArrayInputStream(res.body()))) {
                assertThat(wb.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()).isEqualTo("PACKING LIST");
            }
        }

        // 5. publish: now documents of the type can be created from it
        patch("/template-versions/" + versionId + "/publish").expect(200);
        post("/documents", Map.of("documentTypeId", typeId, "format", "EXCEL")).expect(201);
    }

    private JsonNode postMultipartOk(String path, Map<String, String> fields, String fileName, byte[] file) throws Exception {
        return postMultipart(path, fields, fileName, file).expect(200).body();
    }
}
