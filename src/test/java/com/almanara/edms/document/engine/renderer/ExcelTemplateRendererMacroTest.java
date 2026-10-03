package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbookType;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E6: macro-enabled templates render, but the generated workbook never carries VBA, XLM macros or controls. */
class ExcelTemplateRendererMacroTest {

    private static final String XLSX_MAIN = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
    private static final String XLSM_MAIN = "application/vnd.ms-excel.sheet.macroEnabled.main+xml";
    private static final String XLTM_MAIN = "application/vnd.ms-excel.template.macroEnabled.main+xml";

    private static final String VBA_TYPE = "application/vnd.ms-office.vbaProject";
    private static final String SIG_TYPE = "application/vnd.ms-office.vbaProjectSignature";
    private static final String MACROSHEET_TYPE = "application/vnd.ms-excel.macrosheet+xml";
    private static final String DIALOGSHEET_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.dialogsheet+xml";
    private static final String ACTIVEX_XML_TYPE = "application/vnd.ms-office.activeX+xml";
    private static final String ACTIVEX_BIN_TYPE = "application/vnd.ms-office.activeX";
    private static final String CTRLPROP_TYPE = "application/vnd.ms-excel.controlproperties+xml";

    private static final String OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private static final String MS_REL = "http://schemas.microsoft.com/office/2006/relationships/";

    private final ExcelTemplateMetadataService metadata = new ExcelTemplateMetadataService();
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), metadata);

    /** A plain xlsx template: a one-row block {{items.name}} / {{items.qty}}, a scalar token and a formula. */
    private byte[] plainTemplate() throws Exception {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("{{items.name}}");
            sheet.getRow(0).createCell(1).setCellValue("{{items.qty}}");
            sheet.createRow(2).createCell(0).setCellValue("Doc {{document.number}}");
            sheet.getRow(2).createCell(1).setCellFormula("1+1");
            workbook.createSheet("Other").createRow(0).createCell(0).setCellValue(5);
            metadata.writeMetadata(workbook,
                    new ExcelTemplateMetadata(1, List.of(new ExcelTemplateBlock("S", 0, 0, "items"))));
            workbook.write(out);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------ package fixture helpers

    private Map<String, byte[]> zipEntries(byte[] bytes) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                entries.put(e.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private byte[] zip(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private String text(Map<String, byte[]> entries, String name) {
        return new String(entries.get(name), StandardCharsets.UTF_8);
    }

    private void put(Map<String, byte[]> entries, String name, String content) {
        entries.put(name, content.getBytes(StandardCharsets.UTF_8));
    }

    private void replaceIn(Map<String, byte[]> entries, String name, String target, String replacement) {
        String content = text(entries, name);
        assertThat(content).contains(target);
        put(entries, name, content.replace(target, replacement));
    }

    /** Adds a part with its content-type override. {@code partName} has no leading slash. */
    private void addPart(Map<String, byte[]> entries, String partName, String contentType, String content) {
        put(entries, partName, content);
        replaceIn(entries, "[Content_Types].xml", "</Types>",
                "<Override PartName=\"/" + partName + "\" ContentType=\"" + contentType + "\"/></Types>");
    }

    /** Adds a relationship to the rels part of {@code source} (no leading slash), creating that part if needed. */
    private void addRelationship(Map<String, byte[]> entries, String source, String id, String type, String target) {
        int slash = source.lastIndexOf('/');
        String relsName = source.substring(0, slash + 1) + "_rels/" + source.substring(slash + 1) + ".rels";
        String rel = "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target + "\"/>";
        if (entries.containsKey(relsName)) {
            replaceIn(entries, relsName, "</Relationships>", rel + "</Relationships>");
        } else {
            put(entries, relsName, "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + rel
                    + "</Relationships>");
        }
    }

    private Map<String, byte[]> macroEnabledEntries() throws Exception {
        return zipEntries(macroEnabled(plainTemplate(), XLSM_MAIN));
    }

    private byte[] macroEnabled(byte[] xlsx, String mainContentType) throws Exception {
        Map<String, byte[]> entries = zipEntries(xlsx);
        replaceIn(entries, "[Content_Types].xml", XLSX_MAIN, mainContentType);
        addPart(entries, "xl/vbaProject.bin", VBA_TYPE, "VBA-PAYLOAD");
        addRelationship(entries, "xl/workbook.xml", "rIdVba", MS_REL + "vbaProject", "vbaProject.bin");
        addPart(entries, "xl/vbaProjectSignature.bin", SIG_TYPE, "SIG");
        addRelationship(entries, "xl/vbaProject.bin", "rId1", MS_REL + "vbaProjectSignature",
                "vbaProjectSignature.bin");
        return zip(entries);
    }

    // ------------------------------------------------------------ context / assertions

    private DocumentContext context() {
        List<Map<String, Object>> rows = List.of(Map.of("name", "item-1", "qty", 1), Map.of("name", "item-2", "qty", 2));
        return new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("items", rows)), Map.of());
    }

    private static final List<String> CARRIER_WORDS = List.of("vba", "macro", "dialogsheet", "activex", "ctrlprop",
            "controlproperties", "payload", "evil", "xlm");

    /** The package holds no macro/control part, content type or relationship, and still opens as plain XLSX. */
    private void assertNoMacros(byte[] rendered) throws Exception {
        Map<String, byte[]> entries = zipEntries(rendered);
        assertThat(entries.keySet()).noneMatch(n -> CARRIER_WORDS.stream().anyMatch(n.toLowerCase()::contains));
        for (var e : entries.entrySet()) {
            if (e.getKey().equals("[Content_Types].xml") || e.getKey().endsWith(".rels")) {
                String content = new String(e.getValue(), StandardCharsets.UTF_8).toLowerCase();
                assertThat(content).as(e.getKey()).doesNotContain("vbaproject").doesNotContain("macro")
                        .doesNotContain("dialogsheet").doesNotContain("activex").doesNotContain("ctrlprop")
                        .doesNotContain("controlproperties").doesNotContain("payload");
            }
        }
        assertThat(text(entries, "[Content_Types].xml")).contains(XLSX_MAIN);
        assertThat(text(entries, "xl/worksheets/sheet1.xml")).doesNotContain("<controls").doesNotContain("<control ")
                .doesNotContain("AlternateContent").doesNotContain("rIdC");
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            assertThat(workbook.getWorkbookType()).isEqualTo(XSSFWorkbookType.XLSX);
        }
    }

    /** Values, repeating blocks, formulas and the sheet structure are exactly as for a plain template. */
    private void assertContentIntact(byte[] rendered) throws Exception {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(2);
            assertThat(workbook.getSheetName(0)).isEqualTo("S");
            assertThat(workbook.getSheetName(1)).isEqualTo("Other");
            assertThat(workbook.getSheet("Other").getRow(0).getCell(0).getNumericCellValue()).isEqualTo(5.0);
            Sheet sheet = workbook.getSheet("S");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("item-1");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("item-2");
            assertThat(sheet.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(2.0);
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).isEqualTo("Doc N1");
            assertThat(sheet.getRow(3).getCell(1).getCellFormula()).isEqualTo("1+1");
        }
    }

    // ------------------------------------------------------------ existing XLSM / XLTM / XLSX cases

    @Test
    void anXlsmTemplateRendersWithoutVbaPartsRelationshipsOrMacroContentTypes() throws Exception {
        byte[] template = macroEnabled(plainTemplate(), XLSM_MAIN);
        assertThat(zipEntries(template)).containsKeys("xl/vbaProject.bin", "xl/vbaProjectSignature.bin");

        byte[] rendered = renderer.renderBytes(template, context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void anXltmTemplateRendersAsAPlainXlsxWorkbook() throws Exception {
        byte[] rendered = renderer.renderBytes(macroEnabled(plainTemplate(), XLTM_MAIN), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void aNormalXlsxTemplateStillRendersAndStaysXlsx() throws Exception {
        byte[] rendered = renderer.renderBytes(plainTemplate(), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void theStoredMacroTemplateIsNotModified() throws Exception {
        byte[] template = macroEnabled(plainTemplate(), XLSM_MAIN);
        byte[] copy = template.clone();

        renderer.renderBytes(template, context());

        assertThat(template).isEqualTo(copy);
    }

    // ------------------------------------------------------------ renamed VBA part

    @Test
    void aVbaProjectUnderAnotherNameIsFoundByItsContentTypeAndRelationship() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/custom/payload.dat", VBA_TYPE, "VBA-PAYLOAD");
        addRelationship(entries, "xl/workbook.xml", "rIdVba", MS_REL + "vbaProject", "custom/payload.dat");
        addPart(entries, "xl/custom/evil-sig.dat", SIG_TYPE, "SIG");
        addRelationship(entries, "xl/custom/payload.dat", "rId1", MS_REL + "vbaProjectSignature", "evil-sig.dat");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void aVbaProjectWithABenignContentTypeIsFoundByItsRelationshipType() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/custom/payload.dat", "application/octet-stream", "VBA-PAYLOAD");
        addRelationship(entries, "xl/workbook.xml", "rIdVba", MS_REL + "vbaProject", "custom/payload.dat");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void aVbaProjectWithABenignRelationshipTypeIsFoundByItsContentType() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/custom/payload.dat", VBA_TYPE, "VBA-PAYLOAD");
        addRelationship(entries, "xl/workbook.xml", "rIdVba", OFFICE_REL + "customXml", "custom/payload.dat");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    // ------------------------------------------------------------ Excel 4.0 macro sheet / dialog sheet

    @Test
    void anExcel4MacroSheetAndItsAutoOpenNameAreRemovedAndTheOtherSheetsKeepWorking() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/macrosheets/sheet1.xml", MACROSHEET_TYPE,
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><xm:macrosheet xmlns:xm=\""
                        + "http://schemas.microsoft.com/office/excel/2006/main\"><sheetData/></xm:macrosheet>");
        addRelationship(entries, "xl/workbook.xml", "rIdM1", OFFICE_REL + "xlMacrosheet", "macrosheets/sheet1.xml");
        replaceIn(entries, "xl/workbook.xml", "</sheets>",
                "<sheet name=\"Macro1\" sheetId=\"9\" r:id=\"rIdM1\"/></sheets>"
                        + "<definedNames><definedName name=\"_xlnm.Auto_Open\">Macro1!$A$1</definedName>"
                        + "<definedName name=\"Keep\" localSheetId=\"1\">Other!$A$1</definedName></definedNames>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
        Map<String, byte[]> out = zipEntries(rendered);
        assertThat(text(out, "xl/workbook.xml")).doesNotContain("Macro1").doesNotContain("Auto_Open")
                .contains("name=\"Keep\"");
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            assertThat(workbook.getName("Keep").getSheetIndex()).isEqualTo(1);
        }
    }

    @Test
    void aDialogSheetIsRemoved() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/dialogsheets/sheet1.xml", DIALOGSHEET_TYPE,
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><dialogsheet xmlns=\""
                        + "http://schemas.openxmlformats.org/spreadsheetml/2006/main\"/>");
        addRelationship(entries, "xl/workbook.xml", "rIdD1", OFFICE_REL + "dialogsheet", "dialogsheets/sheet1.xml");
        replaceIn(entries, "xl/workbook.xml", "</sheets>", "<sheet name=\"Dlg\" sheetId=\"8\" r:id=\"rIdD1\"/></sheets>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
        assertThat(text(zipEntries(rendered), "xl/workbook.xml")).doesNotContain("Dlg");
    }

    // ------------------------------------------------------------ ActiveX / form controls

    @Test
    void activeXAndFormControlPartsRelationshipsAndTheControlsElementAreRemoved() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/activeX/activeX1.xml", ACTIVEX_XML_TYPE, "<ocx/>");
        addPart(entries, "xl/activeX/activeX1.bin", ACTIVEX_BIN_TYPE, "ACTIVEX-BINARY");
        addPart(entries, "xl/ctrlProps/ctrlProp1.xml", CTRLPROP_TYPE, "<formControlPr/>");
        addRelationship(entries, "xl/worksheets/sheet1.xml", "rIdC1", OFFICE_REL + "control",
                "../activeX/activeX1.xml");
        addRelationship(entries, "xl/worksheets/sheet1.xml", "rIdC2", OFFICE_REL + "ctrlProp",
                "../ctrlProps/ctrlProp1.xml");
        addRelationship(entries, "xl/activeX/activeX1.xml", "rId1", MS_REL + "activeXControlBinary", "activeX1.bin");
        replaceIn(entries, "xl/worksheets/sheet1.xml", "</worksheet>",
                "<controls xmlns:r=\"" + OFFICE_REL.substring(0, OFFICE_REL.length() - 1) + "\"><control shapeId=\"1025\" r:id=\"rIdC1\" name=\"Btn\"/>"
                        + "<control shapeId=\"1026\" r:id=\"rIdC2\" name=\"Chk\"/></controls></worksheet>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void anActiveXPartUnderAnotherNameIsFoundByItsRelationshipType() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/custom/evil.dat", "application/octet-stream", "ACTIVEX-BINARY");
        addRelationship(entries, "xl/worksheets/sheet1.xml", "rIdC1", OFFICE_REL + "control", "../custom/evil.dat");
        replaceIn(entries, "xl/worksheets/sheet1.xml", "</worksheet>",
                "<controls xmlns:r=\"" + OFFICE_REL.substring(0, OFFICE_REL.length() - 1) + "\"><control shapeId=\"1025\" r:id=\"rIdC1\" name=\"Btn\"/></controls></worksheet>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    // ------------------------------------------------------------ real worksheet controls (mc:AlternateContent)

    private static final String MC_NS = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** The structure Excel really writes: controls wrapped in AlternateContent, each control again wrapped. */
    private static final String WRAPPED_CONTROLS = "<mc:AlternateContent xmlns:mc=\"" + MC_NS + "\">"
            + "<mc:Choice Requires=\"x14\"><controls>"
            + "<mc:AlternateContent xmlns:mc=\"" + MC_NS + "\"><mc:Choice Requires=\"x14\">"
            + "<control shapeId=\"1025\" r:id=\"rIdC1\" name=\"Btn\"><controlPr defaultSize=\"0\"/></control>"
            + "</mc:Choice><mc:Fallback><control shapeId=\"1025\" r:id=\"rIdC1\" name=\"Btn\"/></mc:Fallback>"
            + "</mc:AlternateContent></controls></mc:Choice>"
            + "<mc:Fallback><controls><control shapeId=\"1025\" r:id=\"rIdC1\" name=\"Btn\"/></controls></mc:Fallback>"
            + "</mc:AlternateContent>";

    private Map<String, byte[]> withWrappedActiveX() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/activeX/activeX1.xml", ACTIVEX_XML_TYPE, "<ocx/>");
        addRelationship(entries, "xl/worksheets/sheet1.xml", "rIdC1", OFFICE_REL + "control",
                "../activeX/activeX1.xml");
        replaceIn(entries, "xl/worksheets/sheet1.xml", "<worksheet ", "<worksheet xmlns:r=\"" + R_NS + "\" ");
        replaceIn(entries, "xl/worksheets/sheet1.xml", "</worksheet>", WRAPPED_CONTROLS + "</worksheet>");
        return entries;
    }

    @Test
    void theWrappedControlsFixtureSurvivesPoiUntouchedSoTheRegressionIsMeaningful() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(zip(withWrappedActiveX())));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.write(out);
            assertThat(text(zipEntries(out.toByteArray()), "xl/worksheets/sheet1.xml")).contains("AlternateContent")
                    .contains("rIdC1");
        }
    }

    @Test
    void controlsWrappedInAlternateContentAreRemovedWholeWithNoDanglingRelationshipId() throws Exception {
        byte[] rendered = renderer.renderBytes(zip(withWrappedActiveX()), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }

    @Test
    void anAlternateContentWrapperWithoutControlsIsKept() throws Exception {
        Map<String, byte[]> entries = withWrappedActiveX();
        replaceIn(entries, "xl/worksheets/sheet1.xml", "</worksheet>",
                "<mc:AlternateContent xmlns:mc=\"" + MC_NS + "\"><mc:Choice Requires=\"x14\"><extLst/></mc:Choice>"
                        + "</mc:AlternateContent></worksheet>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertThat(text(zipEntries(rendered), "xl/worksheets/sheet1.xml")).contains("AlternateContent")
                .contains("<extLst").doesNotContain("<control");
    }

    // ------------------------------------------------------------ defined names / scoped names

    private Map<String, byte[]> withLeadingMacroSheet() throws Exception {
        Map<String, byte[]> entries = zipEntries(plainTemplate());
        addPart(entries, "xl/macrosheets/sheet1.xml", MACROSHEET_TYPE,
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><xm:macrosheet xmlns:xm=\""
                        + "http://schemas.microsoft.com/office/excel/2006/main\"><sheetData/></xm:macrosheet>");
        addRelationship(entries, "xl/workbook.xml", "rIdM1", OFFICE_REL + "xlMacrosheet", "macrosheets/sheet1.xml");
        // positions in workbook.xml: Macro1=0, S=1, Other=2, _EDMS_META=3
        replaceIn(entries, "xl/workbook.xml", "<sheets>",
                "<sheets><sheet name=\"Macro1\" sheetId=\"9\" r:id=\"rIdM1\"/>");
        replaceIn(entries, "xl/workbook.xml", "</sheets>", "</sheets><definedNames>"
                + "<definedName name=\"_xlnm.Auto_Open\">Macro1!$A$1</definedName>"
                + "<definedName name=\"QuotedAuto\">'Macro1'!$A$2</definedName>"
                + "<definedName name=\"LowerAuto\">macro1!$A$3</definedName>"
                + "<definedName name=\"LowerQuotedAuto\">'MACRO1'!$A$4</definedName>"
                + "<definedName name=\"ScopedToMacro\" localSheetId=\"0\">S!$A$1</definedName>"
                + "<definedName name=\"ScopedToOther\" localSheetId=\"2\">Other!$A$1</definedName>"
                + "<definedName name=\"LookalikeA\">Other_Macro1!$A$1</definedName>"
                + "<definedName name=\"LookalikeB\">MyMacro1!$A$1</definedName>"
                + "<definedName name=\"LookalikeC\">'My Macro1'!$A$1</definedName>"
                + "</definedNames>");
        return entries;
    }

    @Test
    void namesOfTheMacroSheetAreRemovedButNamesOfSimilarlyNamedSheetsAreKept() throws Exception {
        byte[] rendered = renderer.renderBytes(zip(withLeadingMacroSheet()), context());

        assertNoMacros(rendered);
        assertContentIntact(rendered);
        String workbookXml = text(zipEntries(rendered), "xl/workbook.xml");
        assertThat(workbookXml).doesNotContain("Auto_Open").doesNotContain("QuotedAuto")
                .doesNotContain("LowerAuto").doesNotContain("LowerQuotedAuto")
                .doesNotContain("ScopedToMacro").doesNotContain("name=\"Macro1\"");
        assertThat(workbookXml).contains("LookalikeA").contains("LookalikeB").contains("LookalikeC");
    }

    @Test
    void aScopedNameAfterTheRemovedMacroSheetIsRenumberedToItsSheet() throws Exception {
        byte[] rendered = renderer.renderBytes(zip(withLeadingMacroSheet()), context());

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            assertThat(workbook.getSheetName(1)).isEqualTo("Other");
            var name = workbook.getName("ScopedToOther");
            assertThat(name.getSheetIndex()).isEqualTo(1); // was 2 before the macro sheet at position 0 went
            assertThat(workbook.getSheetName(name.getSheetIndex())).isEqualTo("Other");
            assertThat(name.getRefersToFormula()).isEqualTo("Other!$A$1");
        }
    }

    // ------------------------------------------------------------ orphaned carrier data / root relationships

    @Test
    void aPartReachableOnlyThroughTheVbaProjectIsRemovedButSharedAndUnrelatedPartsAreKept() throws Exception {
        Map<String, byte[]> entries = macroEnabledEntries();
        addPart(entries, "xl/custom/only-via-vba.xml", "application/xml", "<only/>");
        addRelationship(entries, "xl/vbaProject.bin", "rId9", OFFICE_REL + "customXml", "custom/only-via-vba.xml");
        addPart(entries, "xl/custom/shared.xml", "application/xml", "<shared/>");
        addRelationship(entries, "xl/vbaProject.bin", "rId8", OFFICE_REL + "customXml", "custom/shared.xml");
        addRelationship(entries, "xl/worksheets/sheet1.xml", "rIdS1", OFFICE_REL + "customXml", "../custom/shared.xml");
        addPart(entries, "xl/custom/keep.xml", "application/xml", "<keep/>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        Map<String, byte[]> out = zipEntries(rendered);
        assertThat(out).doesNotContainKey("xl/custom/only-via-vba.xml").containsKeys("xl/custom/shared.xml",
                "xl/custom/keep.xml");
        assertThat(text(out, "[Content_Types].xml")).doesNotContain("only-via-vba").contains("/xl/custom/shared.xml");
        assertContentIntact(rendered);
    }

    @Test
    void aVbaDataPartIsRemoved() throws Exception {
        Map<String, byte[]> entries = macroEnabledEntries();
        addPart(entries, "xl/vbaData.xml", "application/vnd.ms-office.vbaData", "<vbaData/>");
        addRelationship(entries, "xl/workbook.xml", "rIdVd", MS_REL + "vbaData", "vbaData.xml");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertThat(zipEntries(rendered)).doesNotContainKey("xl/vbaData.xml");
        assertNoMacros(rendered);
    }

    @Test
    void aPackageRootRelationshipToACarrierIsRemoved() throws Exception {
        Map<String, byte[]> entries = macroEnabledEntries();
        replaceIn(entries, "_rels/.rels", "</Relationships>",
                "<Relationship Id=\"rIdRootVba\" Type=\"" + MS_REL + "vbaProject\" Target=\"xl/vbaProject.bin\"/>"
                        + "</Relationships>");

        byte[] rendered = renderer.renderBytes(zip(entries), context());

        assertThat(text(zipEntries(rendered), "_rels/.rels")).doesNotContain("rIdRootVba").doesNotContain("vba");
        assertNoMacros(rendered);
        assertContentIntact(rendered);
    }
}
