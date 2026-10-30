package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;

import com.almanara.edms.document.generated.entity.GeneratedDocument;

/** Spec 015 FR-F02-F05: the derived file name and content type of a generated document. */
class GeneratedDocumentFileNamesTest {

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "CI-202610-00001, generated/excel/Invoice_CI-202610-00001_0f3c.xlsx, null, CI-202610-00001.xlsx",
            "CI-202610-00001, generated/word/CI-202610-00001_0f3c.DOCX,          null, CI-202610-00001.docx",
            "PX1-000002,      generated/pdf/E2E_Phase1_PX1-000002_0f3c.pdf,      null, PX1-000002.pdf",
            "N1,              generated/excel/inv/N1_0f3c.xlsm,                  null, N1.xlsm",
            "N1,              generated/excel/inv/N1_0f3c.xls,                   null, N1.xls",
            "N1,              generated/pdf/N1_0f3c.bin,  application/pdf,           N1.pdf",
            "N1,              generated/pdf/N1_0f3c,      'application/pdf; q=1',    N1.pdf",
            "N1,              generated/pdf/N1_0f3c.bin,  not a type,                N1",
            "N1,              null,                       application/*,             N1",
            "A.B/C D,         generated/pdf/x.pdf,        null,                      A_B_C_D.pdf",
            "'   ',           generated/pdf/x.pdf,        null,                      document.pdf" })
    void nameIsTheSanitizedDocumentNumberAndTheRealExtension(String number, String key, String mime, String name) {
        assertThat(GeneratedDocumentFileNames.of(number, key, mime)).isEqualTo(name);
    }

    @Test
    void theNameIsBoundedLikeTheStoredOne() {
        assertThat(GeneratedDocumentFileNames.of("N".repeat(120), "pdf")).isEqualTo("N".repeat(100) + ".pdf");
    }

    // FR-F02: a regenerated document's derived name equals the name regenerate stores
    @Test
    void aRegeneratedDocumentsDerivedNameEqualsItsStoredName() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setDocumentNumber("INV/2026.7");
        doc.setStorageKey("generated/excel/inv/INV_2026_7_0f3c.xlsm");
        String stored = GeneratedDocumentFileNames.of(doc.getDocumentNumber(), "xlsm");

        assertThat(GeneratedDocumentFileNames.of(doc)).isEqualTo(stored).isEqualTo("INV_2026_7.xlsm");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "generated/pdf/a.PDF,  null,             null,         application/pdf",
            "generated/pdf/a.bin,  application/pdf,  null,         application/pdf",
            "generated/pdf/a.bin,  text/csv,         null,         text/csv",
            "generated/pdf/a.bin,  application/*,    image/png,    image/png",
            "generated/pdf/a.bin,  not a type,       not a type,   application/octet-stream",
            "null,                 null,             null,         application/octet-stream" })
    void contentTypeNeverFails(String key, String mime, String objectType, String expected) {
        assertThat(GeneratedDocumentFileNames.contentType(key, mime, objectType))
                .isEqualTo(MediaType.parseMediaType(expected));
    }
}
