package com.almanara.edms.document.engine.service;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** H1: signature ownership in the generation engine (override, _signatureId, template pin). */
class DocumentEngineSignatureTest {

    private final SignatureStamper stamper = mock(SignatureStamper.class);
    private final SignatureService signatures = mock(SignatureService.class);
    private final DocumentGenerationTransactionService tx = mock(DocumentGenerationTransactionService.class);
    private final ExcelTemplateRenderer excelRenderer = mock(ExcelTemplateRenderer.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentEngineService engine = new DocumentEngineService(mock(DocumentConversionService.class),
            stamper, signatures, tx, excelRenderer, storage, documents, mock(DocumentSelectionRepository.class),
            mock(WordFileTemplateRenderer.class), mock(DataFetcherService.class), mock(DocumentDataResolver.class));

    private final UUID docId = UUID.randomUUID();
    private final UUID requestedId = UUID.randomUUID();
    private final UUID pinnedId = UUID.randomUUID();
    private GeneratedDocument doc;
    private TemplateVersion template;

    @BeforeEach
    void setUp() throws Exception {
        template = new TemplateVersion();
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222.xlsx");
        doc = new GeneratedDocument();
        doc.setTemplateVersion(template);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);

        RenderedDocument rendered = mock(RenderedDocument.class, RETURNS_DEEP_STUBS);
        when(rendered.context().documentTypeName()).thenReturn("Invoice");
        when(rendered.context().documentNumber()).thenReturn("N1");
        when(tx.loadAndRender(any(), any(DocumentFormat.class))).thenReturn(rendered);
        when(excelRenderer.render(anyString(), any())).thenReturn(new byte[] { 1 });
        when(storage.downloadFile(anyString()))
                .thenReturn(new FileDownloadResponse(new byte[] { 9 }, "s.png", "image/png", 1L));
        when(stamper.stampExcel(any(), any())).thenReturn(new byte[] { 2 });
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString()))
                .thenReturn(mock(FileUploadResponse.class));
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenReturn(mock(GeneratedDocumentResponse.class));
    }

    private Signature sig(UUID id) {
        Signature s = new Signature();
        s.setId(id);
        s.setStorageKey("signatures/" + id + ".png");
        return s;
    }

    private void pinTemplate() {
        template.setSignature(sig(pinnedId));
        when(signatures.resolveForStamping(pinnedId)).thenReturn(sig(pinnedId));
    }

    private void assertNothingRenderedOrStamped() {
        verifyNoInteractions(tx, stamper, excelRenderer);
        verify(storage, never()).downloadFile(anyString());
    }

    // H5: a stored template key outside the server-generated shape is never read
    @Test
    void invalidStoredTemplateKeyFailsBeforeRenderingOrStorageAccess() {
        template.setStorageKey("generated/pdf/Invoice_N1.pdf");

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(IllegalArgumentException.class);

        assertNothingRenderedOrStamped();
    }

    // ------------------------------------------------------------ request override

    @Test
    void ownOverrideIsStamped() throws Exception {
        when(signatures.resolveForStamping(requestedId, "alice")).thenReturn(sig(requestedId));

        engine.generateDocument(docId, "EXCEL", requestedId, "alice");

        verify(storage).downloadFile("signatures/" + requestedId + ".png");
        verify(stamper).stampExcel(any(), any());
    }

    @Test
    void foreignOverrideIsRejectedBeforeRenderingOrStamping() {
        when(signatures.resolveForStamping(requestedId, "mallory")).thenReturn(null);

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", requestedId, "mallory"))
                .isInstanceOf(IllegalArgumentException.class);

        assertNothingRenderedOrStamped();
    }

    @Test
    void foreignOverrideIsNotFallenBackToTheTemplatePin() {
        pinTemplate();
        when(signatures.resolveForStamping(requestedId, "mallory")).thenReturn(null);

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", requestedId, "mallory"))
                .isInstanceOf(IllegalArgumentException.class);

        assertNothingRenderedOrStamped();
    }

    // ------------------------------------------------------------ _signatureId

    @Test
    void ownRuntimeSignatureIdIsStamped() throws Exception {
        doc.setRuntimeValues(Map.of("_signatureId", requestedId.toString()));
        when(signatures.resolveForStamping(requestedId, "alice")).thenReturn(sig(requestedId));

        engine.generateDocument(docId, "EXCEL", null, "alice");

        verify(storage).downloadFile("signatures/" + requestedId + ".png");
        verify(stamper).stampExcel(any(), any());
    }

    @Test
    void foreignRuntimeSignatureIdIsRejectedBeforeRenderingOrStamping() {
        doc.setRuntimeValues(Map.of("_signatureId", requestedId.toString()));
        when(signatures.resolveForStamping(requestedId, "mallory")).thenReturn(null);

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "mallory"))
                .isInstanceOf(IllegalArgumentException.class);

        assertNothingRenderedOrStamped();
    }

    @Test
    @SuppressWarnings("unchecked")
    void runtimeSignatureIdIsIgnoredForTheValidatorWhenAbsentBlankOrMalformed() throws Exception {
        pinTemplate();
        for (Map<String, String> rv : new Map[] { null, Map.of(), Map.of("_signatureId", " "),
                Map.of("_signatureId", "not-a-uuid") }) {
            doc.setRuntimeValues(rv);

            engine.generateDocument(docId, "EXCEL", null, "alice");
        }

        verify(storage, org.mockito.Mockito.times(4)).downloadFile("signatures/" + pinnedId + ".png");
        verify(signatures, never()).resolveForStamping(any(), anyString());
    }

    // ------------------------------------------------------------ template pin

    @Test
    void pinnedSignatureStampsForADifferentGenerator() throws Exception {
        pinTemplate();

        engine.generateDocument(docId, "EXCEL", null, "someone-else");

        verify(storage).downloadFile("signatures/" + pinnedId + ".png");
        verify(stamper).stampExcel(any(), any());
        verify(signatures, never()).resolveForStamping(any(), anyString());
    }

    @Test
    void noSignatureMeansNothingIsStamped() throws Exception {
        engine.generateDocument(docId, "EXCEL", null, "alice");

        verify(stamper, never()).stampExcel(any(), any());
    }

    // ------------------------------------------------------------ public overloads

    @Test
    void twoArgOverloadStillStampsThePinnedSignature() throws Exception {
        pinTemplate();

        engine.generateDocument(docId, "EXCEL");

        verify(stamper).stampExcel(any(), any());
    }

    @Test
    void threeArgOverloadHasNoRequesterSoAnOverrideIsRejected() {
        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", requestedId))
                .isInstanceOf(IllegalArgumentException.class);

        assertNothingRenderedOrStamped();
    }

    // ------------------------------------------------------------ worker validation

    @Test
    void validateSignatureAccessRejectsForeignAndAcceptsOwnOrNone() {
        when(signatures.resolveForStamping(requestedId, "alice")).thenReturn(sig(requestedId));
        when(signatures.resolveForStamping(requestedId, "mallory")).thenReturn(null);

        assertThatCode(() -> engine.validateSignatureAccess(docId, requestedId, "alice")).doesNotThrowAnyException();
        assertThatCode(() -> engine.validateSignatureAccess(docId, null, "alice")).doesNotThrowAnyException();
        assertThatThrownBy(() -> engine.validateSignatureAccess(docId, requestedId, "mallory"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(tx, stamper);
    }
}
