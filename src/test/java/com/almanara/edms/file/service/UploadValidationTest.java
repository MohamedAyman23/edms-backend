package com.almanara.edms.file.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

/** Uploads are typed by their magic bytes; the client's declared type and the extension must agree with them. */
class UploadValidationTest {

    private static final DataSize MAX = DataSize.ofMegabytes(1);
    private static final String PDF = "application/pdf";
    private static final String PNG = "image/png";
    private static final String JPEG = "image/jpeg";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String XLS = "application/vnd.ms-excel";
    private static final String MISMATCH = "Unsupported or mismatched file content";

    private static final byte[] PDF_BYTES = "%PDF-1.7\nrest".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_BYTES = { (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3 };
    private static final byte[] JPEG_BYTES = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10 };
    private static final byte[] ZIP_BYTES = { 0x50, 0x4B, 0x03, 0x04, 0x14, 0, 0, 0 };
    private static final byte[] OLE_BYTES = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1,
            0x1A, (byte) 0xE1, 0 };

    private static MultipartFile file(String name, String declared, byte[] content) {
        return new MockMultipartFile("file", name, declared, content);
    }

    @Test
    void realPngJpegAndPdfHeadersAreAcceptedAndTheDetectedTypeIsReturned() {
        assertThat(UploadValidation.validate(file("a.png", PNG, PNG_BYTES), MAX)).isEqualTo(PNG);
        assertThat(UploadValidation.validate(file("a.jpg", JPEG, JPEG_BYTES), MAX)).isEqualTo(JPEG);
        assertThat(UploadValidation.validate(file("a.pdf", PDF, PDF_BYTES), MAX)).isEqualTo(PDF);
        assertThat(UploadValidation.validate(PDF_BYTES, "a.pdf", PDF, MAX)).isEqualTo(PDF);
    }

    @Test
    void aMissingOrOctetStreamDeclaredTypeIsReplacedByTheDetectedOne() {
        assertThat(UploadValidation.validate(file("a.pdf", null, PDF_BYTES), MAX)).isEqualTo(PDF);
        assertThat(UploadValidation.validate(file("a.png", "application/octet-stream", PNG_BYTES), MAX))
                .isEqualTo(PNG);
    }

    @Test
    void htmlRenamedPdfIsRejected() {
        byte[] html = "<html><script>1</script></html>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> UploadValidation.validate(file("a.pdf", PDF, html), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
        assertThatThrownBy(() -> UploadValidation.validate(file("a.pdf", null, html), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
    }

    @Test
    void declaredPngWithPdfBytesIsRejected() {
        assertThatThrownBy(() -> UploadValidation.validate(file("a.png", PNG, PDF_BYTES), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
    }

    @Test
    void zipContainersAreAcceptedOnlyForOfficeExtensions() {
        assertThat(UploadValidation.validate(file("a.docx", DOCX, ZIP_BYTES), MAX)).isEqualTo(DOCX);
        assertThat(UploadValidation.validate(file("a.xlsx", null, ZIP_BYTES), MAX)).isEqualTo(XLSX);
        assertThat(UploadValidation.validate(file("a.xlsm", null, ZIP_BYTES), MAX))
                .isEqualTo("application/vnd.ms-excel.sheet.macroEnabled.12");
        assertThatThrownBy(() -> UploadValidation.validate(file("a.pdf", PDF, ZIP_BYTES), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
        assertThatThrownBy(() -> UploadValidation.validate(file("a.zip", null, ZIP_BYTES), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
        // a docx extension declared as a spreadsheet disagrees with the detected type
        assertThatThrownBy(() -> UploadValidation.validate(file("a.docx", XLSX, ZIP_BYTES), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
    }

    @Test
    void oleIsAcceptedOnlyAsXlsOrDoc() {
        assertThat(UploadValidation.validate(file("a.xls", XLS, OLE_BYTES), MAX)).isEqualTo(XLS);
        assertThat(UploadValidation.validate(file("a.doc", null, OLE_BYTES), MAX)).isEqualTo("application/msword");
        assertThatThrownBy(() -> UploadValidation.validate(file("a.pdf", null, OLE_BYTES), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
    }

    @Test
    void aPdfHeaderAfterLeadingBytesIsAccepted() {
        byte[] content = "\r\n\r\n%PDF-1.7".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(UploadValidation.validate(file("a.pdf", "application/pdf", content), MAX)).isEqualTo("application/pdf");
    }

    @Test
    void anXlsxDeclaredAsLegacyExcelIsAcceptedAsXlsx() {
        byte[] zip = { 0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0 };
        assertThat(UploadValidation.validate(file("a.xlsx", XLS, zip), MAX))
                .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThatThrownBy(() -> UploadValidation.validate(file("a.docx", XLS, zip), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
    }

    @Test
    void uploadRuleViolationsAreClientFacingBadRequests() {
        assertThatThrownBy(() -> UploadValidation.validate(file("a.bin", null, new byte[] { 1, 2, 3, 4 }), MAX))
                .isInstanceOf(com.almanara.edms.common.exception.BadRequestException.class);
    }

    @Test
    void tooShortOrUnknownContentIsRejected() {
        assertThatThrownBy(() -> UploadValidation.validate(file("a.png", PNG, new byte[] { (byte) 0x89, 0x50 }), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
        assertThatThrownBy(() -> UploadValidation.validate(file("a.bin", null, new byte[] { 1, 2, 3, 4 }), MAX))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(MISMATCH);
    }
}
