package com.almanara.edms.document.engine.messaging;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.file.service.FileStorageService;

class DocumentGenerationConsumerTest {

    private final DocumentEngineService engine = mock(DocumentEngineService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentGenerationConsumer consumer =
            new DocumentGenerationConsumer(engine, documents, mock(FileStorageService.class));

    private final UUID docId = UUID.randomUUID();
    private final UUID signatureId = UUID.randomUUID();

    // D01 + D02: wantsPdf turns the request into a PDF export; the signature override is forwarded
    @Test
    void appliesPdfFlagAndSignatureOverride() {
        givenProcessingDocument();

        consumer.process(message("EXCEL", true, signatureId));

        verify(engine).validateBeforeGeneration(docId, "PDF");
        verify(engine).generateDocument(docId, "PDF", signatureId);
    }

    @Test
    void keepsTemplateFormatWhenPdfNotRequested() {
        givenProcessingDocument();

        consumer.process(message("WORD", false, null));

        verify(engine).generateDocument(docId, "WORD", null);
    }

    private void givenProcessingDocument() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setStatus(GeneratedDocument.DocumentStatus.PROCESSING);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
    }

    private DocumentGenerationMessage message(String format, boolean wantsPdf, UUID signature) {
        return new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, format,
                "user", wantsPdf, signature);
    }
}
