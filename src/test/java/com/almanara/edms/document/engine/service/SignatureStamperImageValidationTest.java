package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;


import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.signature.service.SignatureImageTestSupport;

/** E8c: a stored signature is revalidated right before it is embedded, in both the Excel and the Word path. */
class SignatureStamperImageValidationTest {

    private final SignatureStamper stamper = new SignatureStamper();

    private byte[] realPng(int width, int height) throws Exception {
        return SignatureImageTestSupport.png(width, height);
    }

    private byte[] declaredPng(int width, int height) {
        return SignatureImageTestSupport.declaredPng(width, height);
    }

    private byte[] excelWithToken() throws Exception {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue(SignatureStamper.SIGNATURE_TOKEN);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private byte[] wordWithToken() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(SignatureStamper.SIGNATURE_TOKEN);
            doc.write(out);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------ valid signatures still stamp

    @Test
    void aValidSignatureIsStampedIntoExcel() throws Exception {
        byte[] stamped = stamper.stampExcel(excelWithToken(), realPng(120, 40));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(stamped))) {
            assertThat(workbook.getAllPictures()).hasSize(1);
        }
    }

    @Test
    void aValidSignatureIsStampedIntoWord() throws Exception {
        byte[] stamped = stamper.stampWord(wordWithToken(), realPng(120, 40));

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(stamped))) {
            assertThat(doc.getAllPictures()).hasSize(1);
        }
    }

    // ------------------------------------------------------------ stored signatures that predate the check

    @Test
    void anOversizedStoredSignatureIsRejectedBeforeItReachesExcel() throws Exception {
        byte[] template = excelWithToken();

        assertThatThrownBy(() -> stamper.stampExcel(template, declaredPng(60000, 60000)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("60000x60000");
    }

    @Test
    void anOversizedStoredSignatureIsRejectedBeforeItReachesWord() throws Exception {
        byte[] template = wordWithToken();

        assertThatThrownBy(() -> stamper.stampWord(template, declaredPng(5000, 100)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("5000x100");
    }

    @Test
    void aStoredNonImageIsRejectedInBothPaths() throws Exception {
        byte[] html = "<html><body>not an image</body></html>".getBytes(StandardCharsets.UTF_8);
        byte[] excel = excelWithToken();
        byte[] word = wordWithToken();

        assertThatThrownBy(() -> stamper.stampExcel(excel, html)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> stamper.stampWord(word, html)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRejectedSignatureLeavesTheDocumentBytesUntouched() throws Exception {
        byte[] template = excelWithToken();
        byte[] copy = template.clone();

        assertThatThrownBy(() -> stamper.stampExcel(template, declaredPng(60000, 60000)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(template).isEqualTo(copy);
    }
}
